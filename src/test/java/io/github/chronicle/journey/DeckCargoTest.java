package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.areas.AreaSnapshot;
import io.github.chronicle.core.authoring.BlockPosition;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class DeckCargoTest {
    @TempDir Path directory;

    private static AreaSnapshot footprint(String dimension, int y) {
        var bounds = new AreaBounds("hull", dimension, 1, new BlockPosition(0, y, 0), new BlockPosition(2, y + 2, 2));
        return new AreaSnapshot(bounds, List.of("{\"Name\":\"minecraft:air\"}"), new int[bounds.cells()], Map.of());
    }

    @Test
    void cargoHasItsOwnDurableStowingCheckpointAndCannotBeReplacedAfterReview() throws IOException {
        var source = footprint("minecraft:overworld", 80);
        var target = footprint("journey:isles", 100);
        var aircraft = new DeckCargo(UUID.randomUUID(), "immersive_aircraft:gyrodyne", 1.5, 1, 1.5, "{Fuel0:42}");
        var evidence = new VesselInspection.Result(source, target, target, 1, 0, List.of(aircraft));
        var file = directory.resolve("journey-transfer.bin");
        var journal = TransferJournal.open(file);
        var draft = journal.prepare("out", "a".repeat(64), evidence);
        var changed = new VesselInspection.Result(source, target, target, 1, 0, List.of());
        assertThrows(IllegalStateException.class, () -> journal.commit(draft.id(), changed));
        journal.commit(draft.id(), evidence);
        assertThrows(IllegalStateException.class, () -> journal.advance(draft.id(), TransferJournal.Stage.PLACING, TransferJournal.Stage.RETIRING));
        journal.advance(draft.id(), TransferJournal.Stage.PLACING, TransferJournal.Stage.STOWING);
        var restored = TransferJournal.open(file);
        assertEquals(List.of(aircraft), restored.current().cargo());
        restored.advance(draft.id(), TransferJournal.Stage.STOWING, TransferJournal.Stage.RETIRING);
        assertEquals(List.of(aircraft), TransferJournal.open(file).current().cargo());
        restored.advance(draft.id(), TransferJournal.Stage.RETIRING, TransferJournal.Stage.COMPLETE);
        assertTrue(TransferJournal.open(file).current().cargo().isEmpty());
    }

    @Test
    void onlyKnownDeckEntitiesCanTravelAndIdsMustBeUnique() {
        var bounds = footprint("minecraft:overworld", 80).bounds();
        var id = UUID.randomUUID();
        var seat = new DeckCargo(id, "cushionbackport:cushion", 1, 1, 1, "{color:\"blue\"}");
        assertThrows(IllegalArgumentException.class, () -> DeckCargo.validate(List.of(seat, seat), bounds));
        assertThrows(IllegalArgumentException.class, () -> new DeckCargo(id, "immersive_aircraft:bullet", 1, 1, 1, "{}"));
        assertThrows(IllegalArgumentException.class, () -> new DeckCargo(id, "minecraft:player", 1, 1, 1, "{}"));
        assertThrows(IllegalArgumentException.class, () -> DeckCargo.validate(List.of(
                new DeckCargo(id, "minecraft:cushion", 3, 1, 1, "{}")), bounds));
    }
}
