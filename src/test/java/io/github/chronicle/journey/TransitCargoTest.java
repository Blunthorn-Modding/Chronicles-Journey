package io.github.chronicle.journey;

import io.github.chronicle.core.areas.*;
import io.github.chronicle.core.authoring.BlockPosition;
import net.minecraft.util.math.Vec3d;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.io.IOException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class TransitCargoTest {
    @TempDir Path directory;
    private final UUID cargoId = new UUID(0, 3);
    private DeckCargo cargo(String nbt) { return new DeckCargo(cargoId, "minecraft:cushion", 1, 1, 1, nbt); }
    private static AreaSnapshot footprint(String dimension, int y) {
        var bounds = new AreaBounds("hull", dimension, 1, new BlockPosition(0,y,0), new BlockPosition(2,y+2,2));
        return new AreaSnapshot(bounds,List.of("{\"Name\":\"minecraft:air\"}"),new int[bounds.cells()],Map.of());
    }
    private TransferJournal transit() throws IOException {
        var source=footprint("minecraft:overworld",80);var destination=footprint("journey:probe",100);var stop=footprint(JourneyTransit.WORLD,120);
        var manifest=new PassengerManifest(List.of(new PassengerManifest.Traveler(new UUID(0,1),new Vec3d(.5,1,.5))),List.of());
        var evidence=new VesselInspection.Result(source,destination,destination,0,0,List.of(cargo("{color:blue}")));
        var journal=TransferJournal.open(directory.resolve("transfer.bin"));var draft=journal.prepare("out","a".repeat(64),evidence,-1,manifest);
        journal.commit(draft.id(),evidence,new RouteDanger(RouteDanger.Level.LOW,100,true),new VesselInspection.Result(source,stop,stop,0,0,evidence.cargo()));
        journal.advance(draft.id(),TransferJournal.Stage.PLACING,TransferJournal.Stage.ARRIVING);
        journal.advance(draft.id(),TransferJournal.Stage.ARRIVING,TransferJournal.Stage.STOWING);
        journal.advance(draft.id(),TransferJournal.Stage.STOWING,TransferJournal.Stage.RETIRING);
        journal.enterTransit(draft.id(),800,List.of(new StormLightning.Strike(600,new UUID(0,1))),List.of(),null);
        return journal;
    }
    @Test void transitAndIncidentRewritesRetainCargoAcrossRestart() throws IOException {
        var journal=transit();var id=journal.current().id();
        assertEquals(List.of(cargo("{color:blue}")),TransferJournal.open(directory.resolve("transfer.bin")).current().cargo());
        journal.claimStrike(id,new StormLightning.Strike(600,new UUID(0,1)),600);
        assertEquals(List.of(cargo("{color:blue}")),TransferJournal.open(directory.resolve("transfer.bin")).current().cargo());
    }
    @Test void missingSubstitutedAndAddedCargoAreRefusedButFreshNativeDataIsAllowed() throws IOException {
        var journal=transit();var draft=journal.current();var destination=footprint("journey:probe",100);
        for(var bad:List.of(List.<DeckCargo>of(),List.of(new DeckCargo(new UUID(0,4),"minecraft:cushion",1,1,1,"{}")),List.of(cargo("{}"),new DeckCargo(new UUID(0,4),"minecraft:cushion",1,1,1,"{}")))) {
            assertThrows(IllegalStateException.class,()->journal.departTransit(draft.id(),800,new VesselInspection.Result(draft.landingAfter(),destination,destination,0,0,bad),draft.passengers()));
            assertEquals(draft,TransferJournal.open(directory.resolve("transfer.bin")).current());
        }
        var updated=cargo("{color:red,Changed:1}");
        assertEquals(List.of(updated),journal.departTransit(draft.id(),800,new VesselInspection.Result(draft.landingAfter(),destination,destination,0,0,List.of(updated)),draft.passengers()).cargo());
    }
    @Test void observedRetirementIsTypedDurableAndIdempotent() throws IOException {
        var journal=transit();var id=journal.current().id();
        assertThrows(IllegalStateException.class,()->journal.retireTransitCargo(id,cargoId,"immersive_aircraft:biplane"));
        journal.retireTransitCargo(id,cargoId,"minecraft:cushion");journal.retireTransitCargo(id,cargoId,"minecraft:cushion");
        assertTrue(TransferJournal.open(directory.resolve("transfer.bin")).current().cargo().isEmpty());
    }
    @Test void externalJournalChangesCannotSilentlyRetireCargo() throws IOException {
        var journal=transit();var id=journal.current().id();var path=directory.resolve("transfer.bin");var original=Files.readAllBytes(path);
        Files.write(path,new byte[]{1,2,3});assertThrows(IOException.class,()->journal.retireTransitCargo(id,cargoId,"minecraft:cushion"));
        assertArrayEquals(new byte[]{1,2,3},Files.readAllBytes(path));Files.write(path,original);
        assertEquals(List.of(cargo("{color:blue}")),TransferJournal.open(path).current().cargo());
    }
}
