package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.areas.AreaSnapshot;
import io.github.chronicle.core.areas.AreaSnapshotCodec;
import io.github.chronicle.core.authoring.AuthoringSite;
import io.github.chronicle.core.authoring.BlockPosition;
import io.github.chronicle.core.persistence.AtomicDataFile;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** World-owned evidence for one prepared move. Publication never applies a world effect. */
final class TransferJournal {
    private static final int MAGIC = 0x4a545246; // JTRF
    private static final int SCHEMA = 19;
    private static final int CHECKSUM_BYTES = 32;
    private static final int MAX_BYTES = 9 * 1024 * 1024;
    private final AtomicDataFile file;
    private Prepared state;

    private TransferJournal(AtomicDataFile file, Prepared state) {
        this.file = file;
        this.state = state;
    }

    static TransferJournal open(Path file) throws IOException {
        var storage = new AtomicDataFile(file, MAX_BYTES);
        byte[] bytes = storage.load();
        return new TransferJournal(storage, bytes == null ? null : decode(bytes));
    }

    Prepared current() throws IOException {
        file.verifyUnchanged();
        return state;
    }

    void requireEmpty() throws IOException {
        if (current() != null && state.stage() != Stage.COMPLETE && state.stage() != Stage.DISCARDED) {
            throw new IllegalStateException("Transfer " + state.id() + " is already prepared. Review or discard it first.");
        }
    }

    Prepared prepare(String route, String configHash, VesselInspection.Result evidence) throws IOException {
        return prepare(route, configHash, evidence, -1);
    }

    Prepared prepare(String route, String configHash, VesselInspection.Result evidence, int fuelCell) throws IOException {
        return prepare(route, configHash, evidence, fuelCell, null);
    }

    Prepared prepare(String route, String configHash, VesselInspection.Result evidence, int fuelCell,
                     PassengerManifest passengers) throws IOException {
        return prepare(route, configHash, evidence, legacyStore(fuelCell), passengers, null, Set.of());
    }

    Prepared prepare(String route, String configHash, VesselInspection.Result evidence, List<Integer> stores,
                     PassengerManifest passengers, Leg leg, Set<String> destinations) throws IOException {
        return prepare(route, configHash, evidence, stores, passengers, leg, destinations, null);
    }

    Prepared prepare(String route, String configHash, VesselInspection.Result evidence, List<Integer> stores,
                     PassengerManifest passengers, Leg leg, Set<String> destinations, ReturnVoyage voyage) throws IOException {
        requireEmpty();
        if (state != null) {
            if (!VesselInspection.sameFootprint(state.dockedBounds(), evidence.source().bounds())) {
                throw new IllegalStateException("Use the vessel's last committed arrival footprint as the source.");
            }
            if (leg != null && state.leg() != null && !state.dockedDestination().equals(leg.from())) {
                throw new IllegalStateException("Choose a route from the vessel's current destination.");
            }
        }
        var visited = new ArrayList<String>();
        if (state != null) {
            for (String destination : state.visited()) {
                if (destinations.contains(destination)) visited.add(destination);
            }
        }
        if (leg != null && !visited.contains(leg.from())) visited.add(leg.from());
        var savedVoyage = state == null ? null : state.returnVoyage();
        if (voyage != null && voyage.wasCompletedBy(state)) voyage = voyage.finish();
        if (voyage == null && leg != null && savedVoyage != null && savedVoyage.complete()) voyage = savedVoyage;
        var next = new Prepared(UUID.randomUUID(), route, configHash, evidence.source(), evidence.landingBefore(),
                evidence.landingAfter(), Stage.PREPARED, state != null, stores, passengers, leg, visited, null, null, voyage, evidence.cargo());
        publish(next);
        return next;
    }

    void discard(UUID id) throws IOException {
        var draft = requirePrepared(id);
        if (draft.stage() != Stage.PREPARED) throw new IllegalStateException("Only an uncommitted draft can be discarded.");
        // Retain the canonical footprint if this draft was prepared after a completed move.
        publish(draft.knownOrigin() ? draft.at(Stage.DISCARDED) : null);
    }

    Prepared commit(UUID id, VesselInspection.Result live) throws IOException {
        return commit(id, live, null);
    }

    Prepared commit(UUID id, VesselInspection.Result live, RouteDanger danger) throws IOException {
        return commit(id, live, danger, null);
    }

    Prepared commit(UUID id, VesselInspection.Result live, RouteDanger danger, VesselInspection.Result transitLeg) throws IOException {
        return commit(id, live, danger, transitLeg, null);
    }

    Prepared commit(UUID id, VesselInspection.Result live, RouteDanger danger, VesselInspection.Result transitLeg,
                    PirateRaid.State plannedRaider) throws IOException {
        var draft = requirePrepared(id);
        if (draft.stage() != Stage.PREPARED) throw new IllegalStateException("Only a prepared draft can be committed.");
        draft.verify(live);
        // The stage, live clocks and one crossing outcome share the same atomic write.
        var incident = danger == null ? null : danger.roll(ThreadLocalRandom.current());
        var transit = transitLeg != null && incident != null && incident != RouteDanger.Incident.QUIET
                ? new Transit(live.landingAfter().bounds(), -1, List.of(), 0, List.of(),
                incident == RouteDanger.Incident.PIRATE_RAID ? plannedRaider : null) : null;
        var firstLeg = transit == null ? live : transitLeg;
        var committed = new Prepared(id, draft.route(), draft.configHash(), firstLeg.source(), firstLeg.landingBefore(), firstLeg.landingAfter(),
                Stage.PLACING, draft.knownOrigin(), draft.stores(), draft.passengers(), draft.leg(), draft.visited(), incident, transit, draft.returnVoyage(), firstLeg.cargo());
        publish(committed);
        return committed;
    }

    Prepared enterTransit(UUID id, long readyAt, List<StormLightning.Strike> strikes, List<StormDebris.Impact> debris,
                          PirateRaid.State raid) throws IOException {
        var draft = requirePrepared(id);
        if (draft.stage() != Stage.RETIRING || draft.transit() == null || readyAt < 0) {
            throw new IllegalStateException("The ship has no transit stop ready to enter.");
        }
        var updated = new Prepared(id, draft.route(), draft.configHash(), draft.source(), draft.landingBefore(), draft.landingAfter(),
                Stage.IN_TRANSIT, draft.knownOrigin(), draft.stores(), draft.passengers(), draft.leg(), draft.visited(),
                draft.incident(), new Transit(draft.transit().destination(), readyAt, strikes, 0, debris, raid), draft.returnVoyage(), draft.cargo());
        publish(updated);
        return updated;
    }

    void claimStrike(UUID id, StormLightning.Strike expected, long now) throws IOException {
        var draft = requirePrepared(id);
        var transit = draft.transit();
        if (draft.stage() != Stage.IN_TRANSIT || now < expected.at() || now >= transit.readyAt()
                || !expected.equals(transit.nextStrike())) throw new IllegalStateException("That Journey lightning strike is no longer pending.");
        var claimed = new Transit(transit.destination(), transit.readyAt(), transit.strikes(), transit.claimed() + 1, transit.debris(), transit.raid());
        publishTransit(draft, claimed);
    }

    void claimDebris(UUID id, int index, long now) throws IOException {
        var draft = requirePrepared(id);
        var transit = draft.transit();
        if (draft.stage() != Stage.IN_TRANSIT || index < 0 || index >= transit.debris().size() || now >= transit.readyAt()) {
            throw new IllegalStateException("That Journey debris impact is no longer pending.");
        }
        var impact = transit.debris().get(index);
        if (impact.claimed() || now < impact.launchAt()) throw new IllegalStateException("That Journey debris impact is no longer pending.");
        var debris = new ArrayList<>(transit.debris());
        debris.set(index, impact.claim());
        publishTransit(draft, new Transit(transit.destination(), transit.readyAt(), transit.strikes(), transit.claimed(), debris, transit.raid()));
    }

    void disableGunner(UUID id, int gunner, long now) throws IOException {
        var draft = requirePrepared(id);
        var transit = draft.transit();
        if (draft.stage() != Stage.IN_TRANSIT || transit.raid() == null || !transit.activeAt(now) || !transit.raid().armed(gunner)) {
            throw new IllegalStateException("That Journey pirate gunner is no longer active.");
        }
        publishTransit(draft, new Transit(transit.destination(), transit.readyAt(), transit.strikes(), transit.claimed(),
                transit.debris(), transit.raid().disable(gunner)));
    }

    void raidPhase(UUID id, PirateRaid.Phase from, PirateRaid.Phase to) throws IOException {
        var draft = requirePrepared(id);
        var transit = draft.transit();
        var raid = transit == null ? null : transit.raid();
        if (draft.stage() != Stage.IN_TRANSIT || raid == null || !raid.boardable() || raid.phase() != from
                || !(from == PirateRaid.Phase.BUILD && (to == PirateRaid.Phase.OPEN || to == PirateRaid.Phase.SKIPPED)
                || from == PirateRaid.Phase.OPEN && to == PirateRaid.Phase.RETURN)) {
            throw new IllegalStateException("The pirate boarding phase changed.");
        }
        publishTransit(draft, new Transit(transit.destination(), transit.readyAt(), transit.strikes(), transit.claimed(), transit.debris(), raid.at(to)));
    }

    private void publishTransit(Prepared draft, Transit transit) throws IOException {
        publish(new Prepared(draft.id(), draft.route(), draft.configHash(), draft.source(), draft.landingBefore(), draft.landingAfter(),
                draft.stage(), draft.knownOrigin(), draft.stores(), draft.passengers(), draft.leg(), draft.visited(), draft.incident(), transit,
                draft.returnVoyage(), draft.cargo()));
    }

    /** Only the native destructive-removal observer may retire a transit cargo identity. */
    void retireTransitCargo(UUID id, UUID entityId, String type) throws IOException {
        var draft = requirePrepared(id);
        if (draft.stage() != Stage.IN_TRANSIT) throw new IllegalStateException("Cargo can only be retired during a live transit encounter.");
        var existing = draft.cargo().stream().filter(entry -> entry.id().equals(entityId)).findFirst();
        if (existing.isEmpty()) return;
        if (!existing.get().type().equals(type)) throw new IllegalStateException("Transit cargo identity changed.");
        var remaining = draft.cargo().stream().filter(entry -> !entry.id().equals(entityId)).toList();
        publish(new Prepared(draft.id(), draft.route(), draft.configHash(), draft.source(), draft.landingBefore(), draft.landingAfter(),
                draft.stage(), draft.knownOrigin(), draft.stores(), draft.passengers(), draft.leg(), draft.visited(), draft.incident(),
                draft.transit(), draft.returnVoyage(), remaining));
    }

    Prepared departTransit(UUID id, long now, VesselInspection.Result live, PassengerManifest manifest) throws IOException {
        var draft = requirePrepared(id);
        if (draft.stage() != Stage.IN_TRANSIT || !draft.transit().canDepartAt(now)) {
            throw new IllegalStateException("The transit encounter has not finished.");
        }
        if (!live.source().bounds().equals(draft.landingAfter().bounds())
                || !live.landingAfter().bounds().equals(draft.transit().destination())
                || !manifest.travelerIds().equals(draft.passengers().travelerIds()) || !manifest.ashore().equals(draft.passengers().ashore())) {
            throw new IllegalStateException("Transit footprints or crew do not match the confirmed passage.");
        }
        DeckCargo.requireSameIdentities(draft.cargo(), live.cargo());
        var updated = new Prepared(id, draft.route(), draft.configHash(), live.source(), live.landingBefore(), live.landingAfter(),
                Stage.PLACING, true, List.of(), manifest, draft.leg(), draft.visited(), draft.incident(), null, draft.returnVoyage(), live.cargo());
        publish(updated);
        return updated;
    }

    Prepared advance(UUID id, Stage expected, Stage next) throws IOException {
        var draft = requirePrepared(id);
        if (draft.stage() != expected || !expected.canAdvanceTo(next, draft.passengers() != null, !draft.cargo().isEmpty())
                || (next == Stage.COMPLETE && draft.transit() != null)) {
            throw new IllegalStateException("Unexpected Journey transfer stage: " + draft.stage() + ".");
        }
        var updated = draft.at(next);
        publish(updated);
        return updated;
    }

    boolean pendingCommit() {
        return state != null && state.stage().committed();
    }

    boolean inTransit() { return state != null && state.stage() == Stage.IN_TRANSIT; }

    boolean transitActiveAt(long time) { return inTransit() && state.transit().activeAt(time); }

    boolean transitStormAt(long time) { return transitActiveAt(time) && state.incident().storm(); }

    Prepared requirePrepared(UUID id) throws IOException {
        if (current() == null || !state.id().equals(id)) {
            throw new IllegalStateException("No prepared transfer matches " + id + ".");
        }
        return state;
    }

    private void publish(Prepared next) throws IOException {
        file.save(encode(next));
        state = next;
    }

    static String fingerprint(byte[] bytes) {
        return HexFormat.of().formatHex(digest(bytes));
    }

    private static byte[] digest(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    private static byte[] encode(Prepared draft) throws IOException {
        var buffer = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(buffer)) {
            out.writeInt(MAGIC);
            var voyage = draft == null ? null : draft.returnVoyage();
            boolean hasCargo = draft != null && !draft.cargo().isEmpty();
            out.writeInt(hasCargo ? SCHEMA : voyage == null ? 17 : 18);
            out.writeByte(draft == null ? 0 : 1);
            if (draft != null) {
                out.writeLong(draft.id().getMostSignificantBits());
                out.writeLong(draft.id().getLeastSignificantBits());
                out.writeUTF(draft.route());
                out.writeUTF(draft.configHash());
                writeSnapshot(out, draft.source());
                writeSnapshot(out, draft.landingBefore());
                writeSnapshot(out, draft.landingAfter());
                out.writeUTF(draft.stage().name());
                out.writeBoolean(draft.knownOrigin());
                out.writeByte(draft.stores().size());
                for (int store : draft.stores()) out.writeInt(store);
                out.writeBoolean(draft.passengers() != null);
                if (draft.passengers() != null) draft.passengers().write(out);
                out.writeBoolean(draft.leg() != null);
                if (draft.leg() != null) {
                    out.writeUTF(draft.leg().from());
                    out.writeUTF(draft.leg().to());
                }
                out.writeByte(draft.visited().size());
                for (String destination : draft.visited()) out.writeUTF(destination);
                out.writeUTF(draft.incident() == null ? "" : draft.incident().name());
                out.writeBoolean(draft.transit() != null);
                if (draft.transit() != null) {
                    var destination = draft.transit().destination();
                    out.writeUTF(destination.dimension());
                    out.writeInt(destination.min().x());
                    out.writeInt(destination.min().y());
                    out.writeInt(destination.min().z());
                    out.writeLong(draft.transit().readyAt());
                    out.writeByte(draft.transit().strikes().size());
                    for (var strike : draft.transit().strikes()) {
                        out.writeLong(strike.at());
                        out.writeBoolean(strike.traveler() != null);
                        if (strike.traveler() != null) {
                            out.writeLong(strike.traveler().getMostSignificantBits());
                            out.writeLong(strike.traveler().getLeastSignificantBits());
                        }
                    }
                    out.writeByte(draft.transit().claimed());
                    var debris = draft.transit().debris();
                    out.writeByte(debris.size());
                    for (var impact : debris) impact.write(out);
                    var raid = draft.transit().raid();
                    out.writeBoolean(raid != null);
                    if (raid != null) raid.write(out);
                }
                if (hasCargo) out.writeBoolean(voyage != null);
                if (voyage != null) {
                    out.writeUTF(voyage.home());
                    out.writeUTF(voyage.destination());
                    out.writeBoolean(voyage.complete());
                }
                if (hasCargo) DeckCargo.write(out, draft.cargo());
            }
            out.write(digest(buffer.toByteArray()));
        }
        return buffer.toByteArray();
    }

    private static Prepared decode(byte[] bytes) throws IOException {
        if (bytes.length < Integer.BYTES * 2 + 1 + CHECKSUM_BYTES || bytes.length > MAX_BYTES) {
            throw new IOException("Invalid Journey journal length.");
        }
        byte[] body = java.util.Arrays.copyOf(bytes, bytes.length - CHECKSUM_BYTES);
        byte[] checksum = java.util.Arrays.copyOfRange(bytes, body.length, bytes.length);
        if (!MessageDigest.isEqual(digest(body), checksum)) throw new IOException("Journey journal checksum differs.");
        try (var in = new DataInputStream(new ByteArrayInputStream(body))) {
            if (in.readInt() != MAGIC) throw new IOException("Unsupported Journey journal format.");
            int schema = in.readInt();
            if (schema < 1 || schema > SCHEMA) throw new IOException("Unsupported Journey journal schema.");
            Prepared draft = switch (in.readUnsignedByte()) {
                case 0 -> null;
                case 1 -> readDraft(in, schema);
                default -> throw new IOException("Unknown Journey journal state.");
            };
            if (in.read() != -1) throw new IOException("Unexpected trailing Journey journal data.");
            return draft;
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            throw new IOException("Invalid Journey transfer evidence.", invalid);
        }
    }

    private static Prepared readDraft(DataInputStream in, int schema) throws IOException {
        var id = new UUID(in.readLong(), in.readLong());
        String route = in.readUTF();
        String hash = in.readUTF();
        var source = readSnapshot(in);
        var before = readSnapshot(in);
        var after = readSnapshot(in);
        Stage stage = schema == 1 ? Stage.PREPARED : Stage.valueOf(in.readUTF());
        boolean knownOrigin = schema >= 2 && in.readBoolean();
        List<Integer> stores = schema >= 5 ? readStores(in) : legacyStore(schema >= 3 ? in.readInt() : -1);
        PassengerManifest passengers = schema >= 4 && in.readBoolean() ? PassengerManifest.read(in) : null;
        Leg leg = schema >= 5 && in.readBoolean() ? new Leg(in.readUTF(), in.readUTF()) : null;
        List<String> visited = schema >= 6 ? readVisits(in) : legacyVisits(leg, stage);
        String outcome = schema >= 7 ? in.readUTF() : "";
        var incident = outcome.isEmpty() ? null : RouteDanger.Incident.valueOf(outcome);
        Transit transit = null;
        if (schema >= 8 && in.readBoolean()) {
            String dimension = in.readUTF();
            var min = new BlockPosition(in.readInt(), in.readInt(), in.readInt());
            var destination = JourneyTransit.placedAt(source.bounds(), dimension, min);
            long readyAt = in.readLong();
            if (schema >= 9) {
                int count = in.readUnsignedByte();
                if (count > PassengerManifest.MAX_CREW) throw new IOException("Invalid Journey lightning count.");
                var strikes = new ArrayList<StormLightning.Strike>(count);
                for (int i = 0; i < count; i++) {
                    long at = in.readLong();
                    UUID traveler = schema >= 10 && in.readBoolean() ? new UUID(in.readLong(), in.readLong()) : null;
                    strikes.add(new StormLightning.Strike(at, traveler));
                }
                int claimed = in.readUnsignedByte();
                var debris = readDebris(in, schema);
                var raid = schema >= 13 && in.readBoolean() ? PirateRaid.State.read(in, schema) : null;
                transit = new Transit(destination, readyAt, strikes, claimed, debris, raid);
            } else {
                transit = new Transit(destination, readyAt);
            }
        }
        var voyage = schema == 18 || schema >= 19 && in.readBoolean()
                ? new ReturnVoyage(in.readUTF(), in.readUTF(), in.readBoolean()) : null;
        var cargo = schema >= 19 ? DeckCargo.read(in) : List.<DeckCargo>of();
        return new Prepared(id, route, hash, source, before, after, stage, knownOrigin, stores, passengers, leg, visited, incident, transit, voyage, cargo);
    }

    private static List<StormDebris.Impact> readDebris(DataInputStream in, int schema) throws IOException {
        if (schema < 11) return List.of();
        int count = schema == 11 ? (in.readBoolean() ? 1 : 0) : in.readUnsignedByte();
        if (count > StormDebris.MAX_IMPACTS) throw new IOException("Invalid Journey debris count.");
        var debris = new ArrayList<StormDebris.Impact>(count);
        for (int i = 0; i < count; i++) debris.add(StormDebris.Impact.read(in));
        return debris;
    }

    private static List<String> readVisits(DataInputStream in) throws IOException {
        int size = in.readUnsignedByte();
        if (size > JourneyConfig.MAX_DESTINATIONS) throw new IOException("Too many Journey visited destinations.");
        var visited = new ArrayList<String>(size);
        for (int index = 0; index < size; index++) visited.add(in.readUTF());
        return visited;
    }

    private static List<String> legacyVisits(Leg leg, Stage stage) {
        if (leg == null) return List.of();
        return stage == Stage.COMPLETE ? List.of(leg.from(), leg.to()) : List.of(leg.from());
    }

    private static List<Integer> readStores(DataInputStream in) throws IOException {
        int size = in.readUnsignedByte();
        if (size > JourneyConfig.Vessel.MAX_STORES) throw new IOException("Too many Journey supply stores.");
        var stores = new ArrayList<Integer>(size);
        for (int index = 0; index < size; index++) stores.add(in.readInt());
        return stores;
    }

    private static List<Integer> legacyStore(int cell) {
        return cell == -1 ? List.of() : List.of(cell);
    }
    private static void writeSnapshot(DataOutputStream out, AreaSnapshot snapshot) throws IOException {
        byte[] bytes = AreaSnapshotCodec.encode(snapshot).bytes();
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static AreaSnapshot readSnapshot(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 1 || length > in.available()) throw new IOException("Invalid Journey snapshot length.");
        return AreaSnapshotCodec.decode(in.readNBytes(length), null);
    }

    enum Stage {
        PREPARED, PLACING, ARRIVING, RETIRING, IN_TRANSIT, COMPLETE, DISCARDED, STOWING;

        boolean committed() { return this == PLACING || this == ARRIVING || this == STOWING || this == RETIRING; }

        boolean canAdvanceTo(Stage to, boolean passengers, boolean cargo) {
            var retirement = cargo ? STOWING : RETIRING;
            return (this == PREPARED && to == PLACING) || (this == PLACING && to == (passengers ? ARRIVING : retirement))
                    || (this == ARRIVING && passengers && to == retirement)
                    || (this == STOWING && cargo && to == RETIRING)
                    || (this == RETIRING && to == COMPLETE);
        }
    }

    record Transit(AreaBounds destination, long readyAt, List<StormLightning.Strike> strikes, int claimed,
                   List<StormDebris.Impact> debris, PirateRaid.State raid) {
        Transit {
            strikes = List.copyOf(strikes);
            if (strikes.size() > PassengerManifest.MAX_CREW || claimed < 0 || claimed > strikes.size()) {
                throw new IllegalArgumentException("Invalid Journey lightning count.");
            }
            long previous = -1;
            for (var strike : strikes) {
                if (strike.at() <= previous || strike.at() >= readyAt) throw new IllegalArgumentException("Invalid Journey lightning timing.");
                previous = strike.at();
            }
            debris = List.copyOf(debris);
            if (debris.size() > StormDebris.MAX_IMPACTS) throw new IllegalArgumentException("Invalid Journey debris count.");
            previous = -1;
            for (var impact : debris) {
                if (impact.impactAt() <= previous || impact.impactAt() >= readyAt) throw new IllegalArgumentException("Invalid Journey debris timing.");
                previous = impact.impactAt();
            }
        }

        Transit(AreaBounds destination, long readyAt) { this(destination, readyAt, List.of(), 0, List.of(), null); }

        boolean activeAt(long now) {
            return now < readyAt && (raid == null || (raid.boardable()
                    ? raid.phase() != PirateRaid.Phase.RETURN && raid.phase() != PirateRaid.Phase.SKIPPED : !raid.disarmed()));
        }

        boolean canDepartAt(long now) { return !activeAt(now) || raid != null && raid.boardable() && raid.disarmed(); }

        StormLightning.Strike nextStrike() { return claimed < strikes.size() ? strikes.get(claimed) : null; }
    }

    record Leg(String from, String to) {
        Leg {
            if (!AuthoringSite.ID.matcher(from).matches() || !AuthoringSite.ID.matcher(to).matches() || from.equals(to)) {
                throw new IllegalArgumentException("Invalid Journey destination evidence.");
            }
        }
    }

    record ReturnVoyage(String home, String destination, boolean complete) {
        ReturnVoyage {
            if (!AuthoringSite.ID.matcher(home).matches() || !AuthoringSite.ID.matcher(destination).matches() || home.equals(destination)) {
                throw new IllegalArgumentException("Invalid Journey return voyage destinations.");
            }
        }

        ReturnVoyage finish() { return complete ? this : new ReturnVoyage(home, destination, true); }

        boolean wasCompletedBy(Prepared evidence) {
            if (evidence == null || evidence.leg() == null) return false;
            var saved = evidence.returnVoyage();
            return finish().equals(saved) || (saved == null && evidence.passengers() != null && evidence.stage() == Stage.COMPLETE
                    && home.equals(evidence.leg().to()) && evidence.visited().contains(destination));
        }
    }

    record Prepared(UUID id, String route, String configHash, AreaSnapshot source, AreaSnapshot landingBefore,
                    AreaSnapshot landingAfter, Stage stage, boolean knownOrigin, List<Integer> stores,
                    PassengerManifest passengers, Leg leg, List<String> visited, RouteDanger.Incident incident, Transit transit,
                    ReturnVoyage returnVoyage, List<DeckCargo> cargo) {
        Prepared(UUID id, String route, String configHash, AreaSnapshot source, AreaSnapshot landingBefore,
                 AreaSnapshot landingAfter, Stage stage, boolean knownOrigin, List<Integer> stores,
                 PassengerManifest passengers, Leg leg, List<String> visited, RouteDanger.Incident incident,
                 Transit transit, ReturnVoyage returnVoyage) {
            this(id, route, configHash, source, landingBefore, landingAfter, stage, knownOrigin, stores, passengers,
                    leg, visited, incident, transit, returnVoyage, List.of());
        }

        Prepared {
            cargo = DeckCargo.validate(cargo, source.bounds());
            if (stage == Stage.STOWING && cargo.isEmpty()) throw new IllegalArgumentException("Missing deck cargo.");
            if (!AuthoringSite.ID.matcher(route).matches() || !configHash.matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("Invalid Journey route or configuration fingerprint.");
            }
            var origin = source.bounds();
            var target = landingBefore.bounds();
            if (!target.equals(landingAfter.bounds()) || !origin.regionId().equals(target.regionId())
                    || origin.regionRevision() != target.regionRevision() || source.cells() > VesselInspection.MAX_CELLS
                    || origin.sizeX() != target.sizeX() || origin.sizeY() != target.sizeY() || origin.sizeZ() != target.sizeZ()) {
                throw new IllegalArgumentException("Invalid Journey transfer footprints.");
            }
            if (stage == Stage.DISCARDED && !knownOrigin) {
                throw new IllegalArgumentException("Invalid Journey transfer origin.");
            }
            if (incident != null && (stage == Stage.PREPARED || stage == Stage.DISCARDED)) {
                throw new IllegalArgumentException("Uncommitted Journey transfer has an incident outcome.");
            }
            validateTransit(stage, origin, target, passengers, incident, transit);
            stores = List.copyOf(stores);
            if (stores.size() > JourneyConfig.Vessel.MAX_STORES || new HashSet<>(stores).size() != stores.size()
                    || stores.stream().anyMatch(cell -> cell < 0 || cell >= source.cells())) {
                throw new IllegalArgumentException("Invalid Journey supply store indices.");
            }
            if (stage == Stage.ARRIVING && passengers == null) throw new IllegalArgumentException("Missing Journey passenger evidence.");
            if (returnVoyage != null && leg == null) throw new IllegalArgumentException("Missing Journey route for the tracked return voyage.");
            if (passengers != null) {
                passengers.validateBounds(origin);
                passengers.validateBounds(target);
            }
            visited = List.copyOf(visited);
            if (visited.size() > JourneyConfig.MAX_DESTINATIONS || new HashSet<>(visited).size() != visited.size()
                    || visited.stream().anyMatch(destination -> !AuthoringSite.ID.matcher(destination).matches())
                    || (leg != null && (!visited.contains(leg.from()) || (stage == Stage.COMPLETE && !visited.contains(leg.to()))))) {
                throw new IllegalArgumentException("Invalid Journey visited destinations.");
            }
        }

        private static void validateTransit(Stage stage, AreaBounds origin, AreaBounds target, PassengerManifest passengers,
                                            RouteDanger.Incident incident, Transit transit) {
            if (transit == null) {
                if (stage == Stage.IN_TRANSIT) throw new IllegalArgumentException("Missing Journey transit evidence.");
                return;
            }
            var destination = transit.destination();
            if (passengers == null || !(stage.committed() || stage == Stage.IN_TRANSIT)
                    || incident == null || incident == RouteDanger.Incident.QUIET || !target.dimension().equals(JourneyTransit.WORLD)
                    || origin.dimension().equals(JourneyTransit.WORLD) || destination.dimension().equals(JourneyTransit.WORLD)
                    || !destination.equals(JourneyTransit.placedAt(origin, destination.dimension(), destination.min()))
                    || (stage == Stage.IN_TRANSIT ? transit.readyAt() < 0 : transit.readyAt() != -1)) {
                throw new IllegalArgumentException("Invalid Journey transit evidence.");
            }
            var debris = transit.debris();
            if (!debris.isEmpty() && (stage != Stage.IN_TRANSIT || (incident != RouteDanger.Incident.SEVERE_STORM && transit.raid() == null)
                    || debris.stream().anyMatch(impact -> !StormDebris.contains(target, impact.target())))) {
                throw new IllegalArgumentException("Invalid Journey debris evidence.");
            }
            var raid = transit.raid();
            if (raid != null) {
                boolean planning = raid.phase() == PirateRaid.Phase.PLANNING;
                if (planning != stage.committed() || incident != RouteDanger.Incident.PIRATE_RAID
                        || !transit.strikes().isEmpty() || !debris.isEmpty() && raid.cannons() == 0
                        || debris.stream().anyMatch(impact -> impact.side() != raid.side())
                        || raid.boardable() && !PirateRaid.onEdge(target, raid.berth(), raid.side())) {
                    throw new IllegalArgumentException("Invalid Journey pirate evidence.");
                }
            }
        }

        AreaBounds dockedBounds() { return stage == Stage.COMPLETE ? landingAfter.bounds() : source.bounds(); }

        String dockedDestination() { return stage == Stage.COMPLETE ? leg.to() : leg.from(); }

        Prepared at(Stage next) {
            List<String> visits = visited;
            var voyage = returnVoyage;
            if (next == Stage.COMPLETE && leg != null && !visited.contains(leg.to())) {
                visits = new ArrayList<>(visited);
                visits.add(leg.to());
            }
            if (next == Stage.COMPLETE && passengers != null && voyage != null
                    && voyage.home().equals(leg.to()) && visited.contains(voyage.destination())) voyage = voyage.finish();
            return new Prepared(id, route, configHash, source, landingBefore, landingAfter, next, knownOrigin, stores, passengers, leg, visits, incident,
                    transit, voyage, next == Stage.COMPLETE || next == Stage.DISCARDED ? List.of() : cargo);
        }

        void verify(VesselInspection.Result live) {
            verifySource(live.source());
            verifyLanding(live);
        }

        void verifySource(AreaSnapshot live) {
            if (!VesselInspection.forReview(source).equals(VesselInspection.forReview(live))) {
                throw new IllegalStateException("Source vessel or cargo changed since preparation.");
            }
        }

        void verifyLanding(VesselInspection.Result live) {
            if (!VesselInspection.reviewCargo(cargo).equals(VesselInspection.reviewCargo(live.cargo()))) {
                throw new IllegalStateException("Aircraft or cushions changed since preparation. Review the passage again.");
            }
            if (!landingBefore.equals(live.landingBefore())
                    || !VesselInspection.forReview(landingAfter).equals(VesselInspection.forReview(live.landingAfter()))) {
                throw new IllegalStateException("Landing evidence changed since preparation.");
            }
        }
    }
}
