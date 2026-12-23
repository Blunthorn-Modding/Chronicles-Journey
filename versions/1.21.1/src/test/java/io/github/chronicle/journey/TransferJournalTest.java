package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.areas.AreaSnapshot;
import io.github.chronicle.core.authoring.BlockPosition;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class TransferJournalTest {
    @TempDir Path directory;
    private static final String CONFIG_HASH = TransferJournal.fingerprint(new byte[] {1});

    @Test
    void reopeningRecoversExactArrivalAndDiscardIsDurable() throws IOException {
        Path path = directory.resolve("journey-transfer.bin");
        var journal = TransferJournal.open(path);
        assertNull(journal.current());
        assertFalse(Files.exists(path));
        var evidence = evidence();
        var draft = journal.prepare("voyage", CONFIG_HASH, evidence);

        var restarted = TransferJournal.open(path);
        assertEquals(draft, restarted.requirePrepared(draft.id()));
        assertEquals(evidence.landingAfter().cell(0), restarted.current().landingAfter().cell(0));
        assertThrows(IllegalStateException.class, () -> restarted.prepare("voyage", CONFIG_HASH, evidence));
        restarted.discard(draft.id());
        assertNull(TransferJournal.open(path).current());
    }

    @Test
    void changedOrDamagedJournalCannotBeDiscardedOrSilentlyReopened() throws IOException {
        Path path = directory.resolve("journey-transfer.bin");
        var journal = TransferJournal.open(path);
        var draft = journal.prepare("voyage", CONFIG_HASH, evidence());
        byte[] corrupt = Files.readAllBytes(path);
        corrupt[10] ^= 0x10;
        Files.write(path, corrupt);

        assertThrows(IOException.class, () -> journal.discard(draft.id()));
        assertThrows(IOException.class, () -> TransferJournal.open(path));
        assertArrayEquals(corrupt, Files.readAllBytes(path));
    }

    @Test
    void passengerManifestSurvivesRestartAndSourceRetirementRequiresAnArrivalCheckpoint() throws IOException {
        var sailor = new UUID(0, 1);
        var ashore = new UUID(0, 2);
        var manifest = new PassengerManifest(List.of(new PassengerManifest.Traveler(sailor, new Vec3d(0.5, 1, 0.5))),
                List.of(ashore));
        Path path = directory.resolve("journey-transfer.bin");
        var journal = TransferJournal.open(path);
        var draft = journal.prepare("voyage", CONFIG_HASH, evidence(3), -1, manifest);
        journal.advance(draft.id(), TransferJournal.Stage.PREPARED, TransferJournal.Stage.PLACING);
        assertThrows(IllegalStateException.class, () -> journal.advance(draft.id(), TransferJournal.Stage.PLACING,
                TransferJournal.Stage.RETIRING));
        journal.advance(draft.id(), TransferJournal.Stage.PLACING, TransferJournal.Stage.ARRIVING);

        var restarted = TransferJournal.open(path);
        assertTrue(restarted.pendingCommit());
        var arriving = restarted.requirePrepared(draft.id());
        assertEquals(TransferJournal.Stage.ARRIVING, arriving.stage());
        assertEquals(manifest, arriving.passengers());
        assertEquals(new Vec3d(2.5, 121, 1.5), manifest.travelers().getFirst().feet(arriving.landingAfter().bounds()));
        assertThrows(IllegalStateException.class, () -> restarted.discard(draft.id()));
        restarted.advance(draft.id(), TransferJournal.Stage.ARRIVING, TransferJournal.Stage.RETIRING);
        restarted.advance(draft.id(), TransferJournal.Stage.RETIRING, TransferJournal.Stage.COMPLETE);
        assertFalse(TransferJournal.open(path).pendingCommit());
    }

    @Test
    void invalidPassengerEvidenceCannotBePrepared() throws IOException {
        var sailor = new PassengerManifest.Traveler(new UUID(0, 1), new Vec3d(0.5, 1, 0.5));
        assertThrows(IllegalArgumentException.class, () -> new PassengerManifest(List.of(sailor), List.of(sailor.id())));
        assertThrows(IllegalArgumentException.class, () -> new PassengerManifest(List.of(sailor,
                new PassengerManifest.Traveler(new UUID(0, 2), new Vec3d(0.6, 1, 0.5))), List.of()));
        var journal = TransferJournal.open(directory.resolve("journey-transfer.bin"));
        assertThrows(IllegalArgumentException.class, () -> journal.prepare("voyage", CONFIG_HASH, evidence(), -1,
                new PassengerManifest(List.of(sailor), List.of())));
        assertNull(journal.current());
    }

    @Test
    void opensACommittedUnoccupiedTransferWrittenBeforePassengerEvidence() throws IOException {
        Path path = directory.resolve("journey-transfer.bin");
        var journal = TransferJournal.open(path);
        var draft = journal.prepare("voyage", CONFIG_HASH, evidence(), 0);
        journal.advance(draft.id(), TransferJournal.Stage.PREPARED, TransferJournal.Stage.PLACING);
        byte[] current = Files.readAllBytes(path);
        // Strip counted stores, flags, visits, the empty UTF outcome and absent transit. Schema 3 ended with one int.
        int snapshotsEnd = current.length - 32 - 11;
        int bodyLength = snapshotsEnd + Integer.BYTES;
        byte[] body = ByteBuffer.allocate(bodyLength).put(Arrays.copyOf(current, snapshotsEnd)).putInt(0).array();
        ByteBuffer.wrap(body).putInt(Integer.BYTES, 3);
        byte[] legacy = ByteBuffer.allocate(bodyLength + 32).put(body)
                .put(HexFormat.of().parseHex(TransferJournal.fingerprint(body))).array();
        Files.write(path, legacy);

        var restarted = TransferJournal.open(path);
        assertTrue(restarted.pendingCommit());
        assertEquals(List.of(0), restarted.current().stores());
        assertNull(restarted.current().passengers());
        restarted.advance(draft.id(), TransferJournal.Stage.PLACING, TransferJournal.Stage.RETIRING);
    }

    @Test
    void keepsOrderedStoresAndTheDockAcrossAnotherDraftAndDiscard() throws IOException {
        Path path = directory.resolve("journey-transfer.bin");
        var journal = TransferJournal.open(path);
        var snapshots = evidence(3);
        var leg = new TransferJournal.Leg("sky_dock", "isles");
        var destinations = Set.of("sky_dock", "isles", "ruins");
        var draft = journal.prepare("voyage", CONFIG_HASH, snapshots, List.of(2, 0), null, leg, destinations);
        assertEquals("sky_dock", draft.dockedDestination());
        assertEquals(List.of("sky_dock"), draft.visited());
        journal.advance(draft.id(), TransferJournal.Stage.PREPARED, TransferJournal.Stage.PLACING);
        journal.advance(draft.id(), TransferJournal.Stage.PLACING, TransferJournal.Stage.RETIRING);
        var retiring = TransferJournal.open(path);
        assertEquals(List.of("sky_dock"), retiring.current().visited());
        retiring.advance(draft.id(), TransferJournal.Stage.RETIRING, TransferJournal.Stage.COMPLETE);

        var reopened = TransferJournal.open(path);
        assertEquals(List.of(2, 0), reopened.current().stores());
        assertEquals("isles", reopened.current().dockedDestination());
        assertEquals(List.of("sky_dock", "isles"), reopened.current().visited());
        assertEquals(snapshots.landingAfter().bounds(), reopened.current().dockedBounds());
        var backBefore = new AreaSnapshot(snapshots.source().bounds(), List.of("{\"Name\":\"minecraft:air\"}"), new int[3], Map.of());
        var returnTrip = new VesselInspection.Result(snapshots.landingAfter(), backBefore, snapshots.source(), 1, 1);
        assertThrows(IllegalStateException.class, () -> reopened.prepare("return", CONFIG_HASH, returnTrip, List.of(0), null, leg, destinations));
        var uncommitted = reopened.prepare("optional", CONFIG_HASH, returnTrip, List.of(0), null,
                new TransferJournal.Leg("isles", "ruins"), destinations);
        reopened.discard(uncommitted.id());
        var afterDiscard = TransferJournal.open(path);
        assertEquals("isles", afterDiscard.current().dockedDestination());
        assertEquals(List.of("sky_dock", "isles"), afterDiscard.current().visited());
        var returning = afterDiscard.prepare("return", CONFIG_HASH, returnTrip, List.of(0), null,
                new TransferJournal.Leg("isles", "sky_dock"), destinations);
        afterDiscard.advance(returning.id(), TransferJournal.Stage.PREPARED, TransferJournal.Stage.PLACING);
        afterDiscard.advance(returning.id(), TransferJournal.Stage.PLACING, TransferJournal.Stage.RETIRING);
        afterDiscard.advance(returning.id(), TransferJournal.Stage.RETIRING, TransferJournal.Stage.COMPLETE);
        assertEquals(List.of("sky_dock", "isles"), TransferJournal.open(path).current().visited());
    }

    @Test
    void migratesOnlyTheDockHistoryProvenByAnOlderJournal() throws IOException {
        Path path = directory.resolve("journey-transfer.bin");
        var journal = TransferJournal.open(path);
        var draft = journal.prepare("voyage", CONFIG_HASH, evidence(), List.of(), null,
                new TransferJournal.Leg("sky_dock", "isles"), Set.of("sky_dock", "isles"));
        journal.advance(draft.id(), TransferJournal.Stage.PREPARED, TransferJournal.Stage.PLACING);
        journal.advance(draft.id(), TransferJournal.Stage.PLACING, TransferJournal.Stage.RETIRING);
        journal.advance(draft.id(), TransferJournal.Stage.RETIRING, TransferJournal.Stage.COMPLETE);
        byte[] current = Files.readAllBytes(path);
        // Schema 5 ends after the leg. Remove the visit count and its two length-prefixed ASCII IDs.
        byte[] oldBody = Arrays.copyOf(current, current.length - 32 - 3 - 1 - (2 + "sky_dock".length()) - (2 + "isles".length()));
        ByteBuffer.wrap(oldBody).putInt(Integer.BYTES, 5);
        Files.write(path, ByteBuffer.allocate(oldBody.length + 32).put(oldBody)
                .put(HexFormat.of().parseHex(TransferJournal.fingerprint(oldBody))).array());
        assertEquals(List.of("sky_dock", "isles"), TransferJournal.open(path).current().visited());
    }

    @Test
    void returnVoyageIsCompleteOnlyAfterADurableReturnAndSurvivesLaterDepartures() throws IOException {
        Path path = directory.resolve("return-voyage.bin");
        var journal = TransferJournal.open(path);
        var outward = evidence(3);
        var emptyHome = new AreaSnapshot(outward.source().bounds(), List.of("{\"Name\":\"minecraft:air\"}"), new int[3], Map.of());
        var back = new VesselInspection.Result(outward.landingAfter(), emptyHome, outward.source(), 1, 1);
        var traveler = new PassengerManifest(List.of(new PassengerManifest.Traveler(new UUID(0, 1), new Vec3d(0.5, 1, 0.5))), List.of());
        var home = "sky_dock";
        var finalIsland = "isles";
        var sites = Set.of(home, finalIsland);
        var goal = new TransferJournal.ReturnVoyage(home, finalIsland, false);

        var outbound = journal.prepare("outbound", CONFIG_HASH, outward, List.of(), traveler, new TransferJournal.Leg(home, finalIsland), sites, goal);
        journal.advance(outbound.id(), TransferJournal.Stage.PREPARED, TransferJournal.Stage.PLACING);
        journal.advance(outbound.id(), TransferJournal.Stage.PLACING, TransferJournal.Stage.ARRIVING);
        journal.advance(outbound.id(), TransferJournal.Stage.ARRIVING, TransferJournal.Stage.RETIRING);
        assertFalse(goal.wasCompletedBy(journal.advance(outbound.id(), TransferJournal.Stage.RETIRING, TransferJournal.Stage.COMPLETE)));

        var inbound = journal.prepare("inbound", CONFIG_HASH, back, List.of(), traveler, new TransferJournal.Leg(finalIsland, home), sites, goal);
        journal.advance(inbound.id(), TransferJournal.Stage.PREPARED, TransferJournal.Stage.PLACING);
        journal.advance(inbound.id(), TransferJournal.Stage.PLACING, TransferJournal.Stage.ARRIVING);
        journal.advance(inbound.id(), TransferJournal.Stage.ARRIVING, TransferJournal.Stage.RETIRING);
        var reopened = TransferJournal.open(path);
        assertFalse(goal.wasCompletedBy(reopened.current()));
        assertTrue(goal.wasCompletedBy(reopened.advance(inbound.id(), TransferJournal.Stage.RETIRING, TransferJournal.Stage.COMPLETE)));
        var next = TransferJournal.open(path).prepare("outbound", CONFIG_HASH, outward, List.of(), traveler,
                new TransferJournal.Leg(home, finalIsland), sites, goal);
        assertTrue(goal.wasCompletedBy(next));
        assertFalse(new TransferJournal.ReturnVoyage(home, "ruins", false).wasCompletedBy(next));
    }

    @Test
    void routeIncidentIsChosenOnlyAtCommitAndSurvivesEveryCheckpoint() throws IOException {
        Path path = directory.resolve("journey-transfer.bin");
        var journal = TransferJournal.open(path);
        var voyage = evidence(3);
        var manifest = new PassengerManifest(List.of(new PassengerManifest.Traveler(new UUID(0, 1), new Vec3d(0.5, 1, 0.5))), List.of());
        var draft = journal.prepare("voyage", CONFIG_HASH, voyage, -1, manifest);
        var danger = new RouteDanger(RouteDanger.Level.LOW, 100, true);
        assertNull(draft.incident());
        assertThrows(IllegalStateException.class, () -> journal.commit(draft.id(), evidence(), danger));
        assertNull(TransferJournal.open(path).current().incident());

        var committed = journal.commit(draft.id(), voyage, danger);
        assertEquals(RouteDanger.Incident.THUNDERSTORM, committed.incident());
        var stage = TransferJournal.Stage.PLACING;
        for (var next : List.of(TransferJournal.Stage.ARRIVING, TransferJournal.Stage.RETIRING, TransferJournal.Stage.COMPLETE)) {
            var reopened = TransferJournal.open(path);
            assertEquals(committed.incident(), reopened.current().incident());
            reopened.advance(draft.id(), stage, next);
            stage = next;
        }
        assertEquals(committed.incident(), TransferJournal.open(path).current().incident());
    }

    @Test
    void stormPassageUsesOneIdAndReopensWithItsLiveTransitDeadline() throws IOException {
        Path path = directory.resolve("journey-transfer.bin");
        var journal = TransferJournal.open(path);
        var voyage = evidence(3);
        var sailor = new UUID(0, 1);
        var ashore = new UUID(0, 2);
        var manifest = new PassengerManifest(List.of(new PassengerManifest.Traveler(sailor, new Vec3d(0.5, 1, 0.5))), List.of(ashore));
        var leg = new TransferJournal.Leg("dock", "island");
        var draft = journal.prepare("voyage", CONFIG_HASH, voyage, List.of(0), manifest, leg, Set.of("dock", "island"));
        var transitBounds = JourneyTransit.placedAt(voyage.source().bounds(), JourneyTransit.WORLD, new BlockPosition(0, 120, 0));
        var air = List.of("{\"Name\":\"minecraft:air\"}");
        var transitBefore = new AreaSnapshot(transitBounds, air, new int[3], Map.of());
        var transitAfter = new AreaSnapshot(transitBounds, voyage.landingAfter().palette(), new int[] {1, 0, 0}, Map.of(0, "{id:\"minecraft:chest\"}"));
        var firstLeg = new VesselInspection.Result(voyage.source(), transitBefore, transitAfter, 1, 1);
        var storm = journal.commit(draft.id(), voyage, new RouteDanger(RouteDanger.Level.LOW, 100, true), firstLeg);
        assertEquals(transitBounds, storm.landingAfter().bounds());
        assertEquals(voyage.landingAfter().bounds(), storm.transit().destination());
        journal.advance(draft.id(), TransferJournal.Stage.PLACING, TransferJournal.Stage.ARRIVING);
        journal.advance(draft.id(), TransferJournal.Stage.ARRIVING, TransferJournal.Stage.RETIRING);
        assertThrows(IllegalStateException.class, () -> journal.advance(draft.id(), TransferJournal.Stage.RETIRING, TransferJournal.Stage.COMPLETE));
        var targetedStrike = new StormLightning.Strike(600, sailor);
        var legacyStrike = new StormLightning.Strike(700, null);
        var underway = journal.enterTransit(draft.id(), 800, List.of(targetedStrike, legacyStrike), List.of(), null);
        byte[] current = Files.readAllBytes(path);
        // Schema 9 stored only due times and the consumed count. Model a save after the first bolt.
        int strikeDataLength = 1 + (Long.BYTES + 1 + 2 * Long.BYTES) + (Long.BYTES + 1) + 1;
        int strikesOffset = current.length - 32 - 2 - strikeDataLength;
        byte[] oldBody = ByteBuffer.allocate(strikesOffset + 2 + 2 * Long.BYTES)
                .put(current, 0, strikesOffset).put((byte) 2).putLong(600).putLong(700).put((byte) 1).array();
        ByteBuffer.wrap(oldBody).putInt(Integer.BYTES, 9);
        Path legacy = directory.resolve("schema-9-transit.bin");
        Files.write(legacy, ByteBuffer.allocate(oldBody.length + 32).put(oldBody)
                .put(HexFormat.of().parseHex(TransferJournal.fingerprint(oldBody))).array());
        var oldSave = TransferJournal.open(legacy).current();
        assertEquals(800, oldSave.transit().readyAt());
        assertEquals(legacyStrike, oldSave.transit().nextStrike());
        verifyDebrisRecovery(current, draft.id());
        verifyPirateRecovery(current, draft.id());
        var reopened = TransferJournal.open(path);
        assertEquals(underway, reopened.current());
        assertFalse(reopened.pendingCommit());
        assertTrue(reopened.inTransit());
        assertTrue(reopened.transitStormAt(799));
        assertFalse(reopened.transitStormAt(800));
        assertEquals(List.of("dock"), reopened.current().visited());
        assertThrows(IllegalStateException.class, reopened::requireEmpty);
        assertThrows(IllegalStateException.class, () -> reopened.claimStrike(draft.id(), targetedStrike, 599));
        assertThrows(IllegalStateException.class, () -> reopened.claimStrike(draft.id(), new StormLightning.Strike(600, ashore), 600));
        reopened.claimStrike(draft.id(), targetedStrike, 600);
        assertThrows(IllegalStateException.class, () -> reopened.claimStrike(draft.id(), targetedStrike, 601));
        assertEquals(legacyStrike, TransferJournal.open(path).current().transit().nextStrike());
        assertThrows(IllegalStateException.class, () -> reopened.claimStrike(draft.id(), legacyStrike, 800));
        var finalLeg = new VesselInspection.Result(transitAfter, voyage.landingBefore(), voyage.landingAfter(), 1, 1);
        assertThrows(IllegalStateException.class, () -> reopened.departTransit(draft.id(), 799, finalLeg, manifest));
        var last = reopened.departTransit(draft.id(), 800, finalLeg, manifest);
        assertEquals(draft.id(), last.id());
        assertEquals(storm.incident(), last.incident());
        assertTrue(last.stores().isEmpty());
        assertFalse(reopened.transitStormAt(799));
        reopened.advance(draft.id(), TransferJournal.Stage.PLACING, TransferJournal.Stage.ARRIVING);
        reopened.advance(draft.id(), TransferJournal.Stage.ARRIVING, TransferJournal.Stage.RETIRING);
        assertEquals(List.of("dock", "island"), reopened.advance(draft.id(), TransferJournal.Stage.RETIRING, TransferJournal.Stage.COMPLETE).visited());
    }

    private void verifyDebrisRecovery(byte[] current, UUID id) throws IOException {
        var first = new StormDebris.Impact(640, new BlockPos(0, 120, 0), Direction.WEST, false);
        var second = new StormDebris.Impact(740, new BlockPos(0, 121, 0), Direction.NORTH, false);
        byte[] prefix = Arrays.copyOf(current, current.length - 32 - 2);
        int incident = new String(prefix, StandardCharsets.ISO_8859_1).indexOf("THUNDERSTORM");
        byte[] severe = "SEVERE_STORM".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(severe, 0, prefix, incident, severe.length);
        Path legacy = directory.resolve("schema-11-debris.bin");
        Path multiple = directory.resolve("multiple-debris.bin");
        writeDebrisFixture(legacy, prefix, 11, List.of(first.claim()));
        writeDebrisFixture(multiple, prefix, 12, List.of(first, second));
        assertEquals(List.of(first.claim()), TransferJournal.open(legacy).current().transit().debris());
        var plan = TransferJournal.open(multiple);
        assertThrows(IllegalStateException.class, () -> plan.claimDebris(id, 0, first.launchAt() - 1));
        plan.claimDebris(id, 0, first.impactAt());
        var reopened = TransferJournal.open(multiple);
        assertEquals(List.of(first.claim(), second), reopened.current().transit().debris());
        assertThrows(IllegalStateException.class, () -> reopened.claimDebris(id, 0, 700));
        reopened.claimDebris(id, 1, second.impactAt());
        assertEquals(List.of(first.claim(), second.claim()), TransferJournal.open(multiple).current().transit().debris());
    }

    private static void writeDebrisFixture(Path path, byte[] prefix, int schema, List<StormDebris.Impact> impacts) throws IOException {
        ByteBuffer.wrap(prefix).putInt(Integer.BYTES, schema);
        var buffer = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(buffer)) {
            out.write(prefix);
            out.writeByte(impacts.size());
            for (var impact : impacts) impact.write(out);
            out.write(HexFormat.of().parseHex(TransferJournal.fingerprint(buffer.toByteArray())));
        }
        Files.write(path, buffer.toByteArray());
    }

    private void verifyPirateRecovery(byte[] current, UUID id) throws IOException {
        var legacy = new PirateRaid.State(Direction.EAST, 0);
        var older = TransferJournal.open(writePirateFixture(current, legacy, 13));
        assertEquals(legacy, older.current().transit().raid());
        var raid = new PirateRaid.State(Direction.EAST, 0, new BlockPos(0, 120, 0), 300, PirateRaid.Phase.BUILD);
        assertTrue(TransferJournal.open(writePirateFixture(current, raid, 14)).current().transit().raid().legacyGangway());
        var path = writePirateFixture(current, raid, 15);
        var plan = TransferJournal.open(path);
        assertTrue(plan.transitActiveAt(500));
        assertFalse(plan.transitStormAt(500));
        assertTrue(plan.current().transit().canDepartAt(800));
        plan.raidPhase(id, PirateRaid.Phase.BUILD, PirateRaid.Phase.OPEN);
        plan.disableGunner(id, 0, 500);
        var resumed = TransferJournal.open(path);
        assertEquals(PirateRaid.Phase.OPEN, resumed.current().transit().raid().phase());
        assertFalse(resumed.current().transit().raid().legacyGangway());
        assertEquals(300, resumed.current().transit().raid().seconds());
        assertFalse(resumed.current().transit().raid().armed(0));
        assertTrue(resumed.current().transit().raid().armed(1));
        resumed.disableGunner(id, 1, 600);
        var disarmed = TransferJournal.open(path);
        assertTrue(disarmed.transitActiveAt(600));
        assertTrue(disarmed.current().transit().canDepartAt(600));
        disarmed.raidPhase(id, PirateRaid.Phase.OPEN, PirateRaid.Phase.RETURN);
        assertFalse(TransferJournal.open(path).transitActiveAt(600));
    }

    private Path writePirateFixture(byte[] current, PirateRaid.State raid, int schema) throws IOException {
        var path = directory.resolve("pirate-raid-" + schema + ".bin");
        var source = new String(current, StandardCharsets.ISO_8859_1);
        int incident = source.indexOf("THUNDERSTORM") - Short.BYTES;
        int clock = source.indexOf("minecraft:the_nether", incident) + "minecraft:the_nether".length() + 3 * Integer.BYTES;
        var buffer = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(buffer)) {
            out.write(current, 0, Integer.BYTES);
            out.writeInt(schema);
            out.write(current, 2 * Integer.BYTES, incident - 2 * Integer.BYTES);
            out.writeUTF("PIRATE_RAID");
            int afterIncident = incident + Short.BYTES + "THUNDERSTORM".length();
            out.write(current, afterIncident, clock - afterIncident);
            out.writeLong(800);
            out.writeByte(0);
            out.writeByte(0);
            out.writeByte(0);
            out.writeBoolean(true);
            if (schema == 13) {
                out.writeUTF(raid.side().getName());
                out.writeByte(raid.disabled());
            } else if (schema == 14 || schema == 15) {
                out.writeUTF(raid.side().getName());
                out.writeByte(raid.disabled());
                out.writeBoolean(true);
                out.writeLong(raid.berth().asLong());
                out.writeShort(raid.seconds());
                out.writeUTF(raid.phase().name());
                if (schema == 15) out.writeBoolean(raid.legacyGangway());
            } else {
                raid.write(out);
            }
            out.write(HexFormat.of().parseHex(TransferJournal.fingerprint(buffer.toByteArray())));
        }
        Files.write(path, buffer.toByteArray());
        return path;
    }

    @Test
    void stormCountdownIsOnlyInTheOperatorStatus() {
        assertEquals(JourneyTransit.stormStatus(1, false), JourneyTransit.stormStatus(800, false));
        assertEquals("Underway. Storm clearing in about 2 seconds.", JourneyTransit.stormStatus(21, true));
        assertEquals(JourneyTransit.stormStatus(0, true), JourneyTransit.stormStatus(0, false));
    }

    @Test
    void commitsTheLiveSmeltingClocksWithoutOverlookingInventoryOrFacingChanges() throws IOException {
        Path path = directory.resolve("journey-transfer.bin");
        var journal = TransferJournal.open(path);
        var earlier = smelter(false, 0, 0, 3, "north");
        var draft = journal.prepare("voyage", CONFIG_HASH, earlier);
        var live = smelter(true, 1400, 35, 3, "north");
        assertThrows(IllegalStateException.class, () -> journal.commit(draft.id(), smelter(true, 1400, 35, 2, "north")));
        assertThrows(IllegalStateException.class, () -> journal.commit(draft.id(), smelter(true, 1400, 35, 3, "west")));
        assertEquals(draft, TransferJournal.open(path).current());
        assertFalse(earlier.source().equals(live.source()));
        assertEquals(VesselInspection.forReview(earlier.source()), VesselInspection.forReview(live.source()));

        var committed = journal.commit(draft.id(), live);
        assertEquals(TransferJournal.Stage.PLACING, committed.stage());
        assertEquals(live.source(), committed.source());
        assertEquals(live.landingAfter(), committed.landingAfter());
        assertEquals(committed, TransferJournal.open(path).current());
    }

    private static VesselInspection.Result smelter(boolean lit, int fuelTime, int cookingTime, int count, String facing) {
        var cells = evidence();
        String block = "{\"Name\":\"minecraft:furnace\",\"Properties\":{\"facing\":\"" + facing + "\",\"lit\":\"" + lit + "\"}}";
        String nbt = "{id:\"minecraft:furnace\",Items:[{Slot:0b,id:\"minecraft:iron_ore\",count:" + count
                + "}],lit_time_remaining:" + fuelTime + "s,lit_total_time:" + (lit ? 1600 : 0)
                + "s,cooking_time_spent:" + cookingTime + "s,cooking_total_time:200s";
        return new VesselInspection.Result(
                new AreaSnapshot(cells.source().bounds(), List.of(block), new int[1], Map.of(0, nbt + ",x:2,y:100,z:1}")),
                cells.landingBefore(),
                new AreaSnapshot(cells.landingAfter().bounds(), List.of(block), new int[1], Map.of(0, nbt + ",x:2,y:120,z:1}")), 1, 1);
    }

    private static VesselInspection.Result evidence() {
        return evidence(1);
    }

    private static VesselInspection.Result evidence(int height) {
        var source = new BlockPosition(2, 100, 1);
        var target = new BlockPosition(2, 120, 1);
        var origin = new AreaBounds("hull", "minecraft:overworld", 1, source, new BlockPosition(2, 99 + height, 1));
        var arrival = new AreaBounds("hull", "minecraft:the_nether", 1, target, new BlockPosition(2, 119 + height, 1));
        var palette = List.of("{\"Name\":\"minecraft:air\"}", "{\"Name\":\"minecraft:chest\"}");
        int[] deck = new int[height];
        deck[0] = 1;
        var sourceSnapshot = new AreaSnapshot(origin, palette, deck, Map.of(0, "{id:\"minecraft:chest\",x:2,y:100,z:1}"));
        var targetSnapshot = new AreaSnapshot(arrival, palette, deck, Map.of(0, "{id:\"minecraft:chest\",x:2,y:120,z:1}"));
        var empty = new AreaSnapshot(arrival, List.of(palette.getFirst()), new int[height], Map.of());
        return new VesselInspection.Result(sourceSnapshot, empty, targetSnapshot, 1, 1);
    }
}
