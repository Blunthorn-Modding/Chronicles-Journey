package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.areas.AreaChange;
import io.github.chronicle.core.server.AreaChanges;
import io.github.chronicle.core.areas.AreaSnapshot;
import io.github.chronicle.core.areas.AreaSnapshotCodec;
import io.github.chronicle.core.authoring.AuthoringSite;
import io.github.chronicle.core.persistence.AtomicDataFile;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.random.RandomGenerator;
import java.util.LinkedHashMap;
import java.util.List;
import net.minecraft.block.BlockState;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.EmptyBlockView;

/** Immutable player-authored pirate ships captured from Core sites during expedition setup. */
final class PirateShip {
    static final int MAX_GUARDS = 24;
    static final int MAX_CANNONS = 8;
    static final int MAX_TEMPLATE_BYTES = 1024 * 1024;

    private PirateShip() {}

    record Design(JourneyConfig.Attachment region, List<JourneyConfig.Attachment> guards,
                  List<JourneyConfig.Attachment> cannons, String capture) {
        Design {
            guards = List.copyOf(guards);
            cannons = List.copyOf(cannons);
            if (guards.size() > MAX_GUARDS || cannons.size() > MAX_CANNONS) {
                throw new IllegalArgumentException("Too many pirate ship markers.");
            }
        }

        Design(JourneyConfig.Attachment region, List<JourneyConfig.Attachment> guards,
               List<JourneyConfig.Attachment> cannons) {
            this(region, guards, cannons, null);
        }
    }

    record Template(AreaSnapshot blocks, List<BlockPos> guards, List<BlockPos> cannons, List<BlockPos> muzzles) {
        Template {
            guards = List.copyOf(guards);
            cannons = List.copyOf(cannons);
            muzzles = List.copyOf(muzzles);
            if (muzzles.size() != cannons.size() || blocks.cells() > VesselInspection.MAX_CELLS || guards.size() > MAX_GUARDS || cannons.size() > MAX_CANNONS) {
                throw new IllegalArgumentException("Invalid pirate ship template size.");
            }
            var occupied = new java.util.HashSet<BlockPos>();
            for (var marker : guards) requireOffset(blocks.bounds(), marker, occupied);
            for (var marker : cannons) requireOffset(blocks.bounds(), marker, occupied);
        }

        Template(AreaSnapshot blocks, List<BlockPos> guards, List<BlockPos> cannons) {
            this(blocks, guards, cannons, cannons.stream().map(BlockPos::up).toList());
        }

        void write(DataOutputStream out) throws IOException {
            byte[] snapshot = AreaSnapshotCodec.encode(blocks).bytes();
            if (snapshot.length > MAX_TEMPLATE_BYTES) throw new IOException("Pirate ship snapshot exceeds 1 MiB.");
            out.writeInt(snapshot.length);
            out.write(snapshot);
            writeMarkers(out, guards, MAX_GUARDS);
            writeMarkers(out, cannons, MAX_CANNONS);
            writeMarkers(out, muzzles, MAX_CANNONS);
        }

        static Template read(DataInputStream in, boolean hasMuzzles) throws IOException {
            int length = in.readInt();
            if (length < 1 || length > MAX_TEMPLATE_BYTES || length > in.available()) {
                throw new IOException("Invalid pirate ship snapshot length.");
            }
            var blocks = AreaSnapshotCodec.decode(in.readNBytes(length), null);
            var guards = readMarkers(in, MAX_GUARDS);
            var cannons = readMarkers(in, MAX_CANNONS);
            return hasMuzzles ? new Template(blocks, guards, cannons, readMarkers(in, MAX_CANNONS))
                    : new Template(blocks, guards, cannons);
        }
    }

    static Design validateDesign(MinecraftServer server, Design requested, Design previous,
                                 java.util.Map<String, AuthoringSite> sites) throws IOException {
        if (requested == null) return null;
        var region = currentRegion(sites, requested.region());
        if (previous == null || !previous.region().id().equals(region.id())) {
            if (requested.region().revision() != region.revision()) throw new IllegalStateException("Select the current pirate ship Region.");
        }
        var design = new Design(new JourneyConfig.Attachment(region.id(), region.revision()), requested.guards(), List.of(), null);
        var published = PirateTemplates.reference(server, region.id());
        if (published != null) {
            if (!published.bounds().matches(region)) throw new IllegalStateException("The Region changed. Update its pirate ship template in Core Regions.");
            validateBlueprint(server, design, AreaChanges.snapshots(server).load(published));
            return design;
        }
        if (previous != null && previous.region().id().equals(region.id())) {
            var savedStart = legacyStart(server, region);
            if (savedStart != null) {
                var blocks = AreaChanges.snapshots(server).load(savedStart);
                validateBlueprint(server, design, blocks);
                PirateTemplates.publish(server, blocks);
                return design;
            }
            if (requested.equals(previous) && previous.capture() != null) return previous;
        }
        PirateTemplates.capture(server, region, design);
        return design;
    }

    static Template load(MinecraftServer server, Design design, int crew, RandomGenerator random) throws IOException {
        var region = currentRegion(VesselSites.sites(server), design.region());
        if (PirateTemplates.reference(server, region.id()) == null && design.capture() != null && legacyStart(server, region) == null) {
            var template = legacyTemplate(server, design);
            return new Template(PirateLoot.prepare(server, template.blocks(), random), template.guards(), template.cannons(), template.muzzles());
        }
        var blocks = blueprint(server, design);
        if (!blocks.bounds().matches(region)) throw new IllegalStateException("The Region changed. Update its pirate ship template in Core Regions.");
        return plan(server, design, PirateLoot.prepare(server, blocks, random), crew, random);
    }

    static AreaSnapshot blueprint(MinecraftServer server, Design design) throws IOException {
        var region = currentRegion(VesselSites.sites(server), design.region());
        var reference = PirateTemplates.reference(server, region.id());
        if (reference == null) reference = legacyStart(server, region);
        if (reference != null) return AreaChanges.snapshots(server).load(reference);
        if (design.capture() != null) return legacyTemplate(server, design).blocks();
        throw new IllegalStateException("Save the pirate ship to capture its first template.");
    }

    private static AuthoringSite.Region currentRegion(java.util.Map<String, AuthoringSite> sites, JourneyConfig.Attachment reference) {
        if (!(sites.get(reference.id()) instanceof AuthoringSite.Region region)) {
            throw new IllegalStateException("Choose a current Core Region for the pirate ship.");
        }
        return region;
    }

    private static io.github.chronicle.core.areas.SnapshotRef legacyStart(MinecraftServer server, AuthoringSite.Region region) {
        var reference = AreaChanges.forRegion(server, region.id()).filter(area -> area.bounds().matches(region))
                .flatMap(AreaChange::start).orElse(null);
        if (reference == null) return null;
        if (reference.cells() > VesselInspection.MAX_CELLS || reference.encodedBytes() > MAX_TEMPLATE_BYTES) {
            throw new IllegalArgumentException("The pirate ship Start state may cover up to 4,096 cells and 1 MiB.");
        }
        return reference;
    }

    private static Template legacyTemplate(MinecraftServer server, Design design) throws IOException {
        var bytes = new AtomicDataFile(path(server, design.capture()), MAX_TEMPLATE_BYTES).load();
        if (bytes == null || !fingerprint(bytes).equals(design.capture())) {
            throw new IOException("The old pirate ship capture is unavailable. Update its pirate ship template in Core Regions.");
        }
        try (var input = new DataInputStream(new ByteArrayInputStream(bytes))) {
            var template = Template.read(input, false);
            if (input.available() != 0) throw new IOException("Unexpected data after pirate ship snapshot.");
            return template;
        }
    }

    static void validateBlueprint(MinecraftServer server, Design design, AreaSnapshot snapshot) {
        validateBlueprint(server,design,snapshot,VesselSites.sites(server));
    }

    static void validateBlueprint(MinecraftServer server, Design design, AreaSnapshot snapshot, java.util.Map<String, AuthoringSite> sites) {
        if (AreaSnapshotCodec.encode(snapshot).ref().encodedBytes() > MAX_TEMPLATE_BYTES) {
            throw new IllegalArgumentException("The pirate ship template exceeds 1 MiB.");
        }
        plan(server, design, snapshot, 0, new java.util.Random(0), sites);
    }

    private static Template plan(MinecraftServer server, Design design, AreaSnapshot blocks, int crew, RandomGenerator random) {
        return plan(server,design,blocks,crew,random,VesselSites.sites(server));
    }

    private static Template plan(MinecraftServer server, Design design, AreaSnapshot blocks, int crew, RandomGenerator random,
                                 java.util.Map<String, AuthoringSite> sites) {
        var bounds = blocks.bounds();
        var min = VesselInspection.position(bounds.min());
        var palette = new HashMap<String, BlockState>();
        var build = new LinkedHashMap<BlockPos, BlockState>();
        for (int i = 0; i < blocks.cells(); i++) {
            var cell = blocks.cell(i);
            var state = palette.computeIfAbsent(cell.blockStateJson(), ignored -> VesselTransfer.decode(server, cell));
            if (!state.getFluidState().isEmpty()) throw new IllegalStateException("Remove fluids from the pirate ship template at "
                    + VesselTransfer.position(bounds, i).toShortString() + ".");
            if (!state.isAir()) build.put(VesselTransfer.position(bounds, i).subtract(min), state);
        }
        if (build.isEmpty()) throw new IllegalStateException("The pirate ship template contains no blocks.");
        var safeTiles = new ArrayList<BlockPos>();
        for (var entry : build.entrySet()) {
            var floor = entry.getKey();
            if (!PirateCannon.isCannon(entry.getValue()) && floor.getY() + 1 < bounds.sizeY()
                    && entry.getValue().isSideSolidFullSquare(EmptyBlockView.INSTANCE, floor, Direction.UP)
                    && clear(build, floor.up()) && clear(build, floor.up(2))) safeTiles.add(floor.up());
        }
        var guards = new ArrayList<BlockPos>();
        for (var reference : design.guards()) {
            if (!(sites.get(reference.id()) instanceof AuthoringSite.Location point) || point.revision() != reference.revision()
                    || !bounds.dimension().equals(point.dimension())) {
                throw new IllegalStateException("Choose the current Core guard Point " + reference.id() + ".");
            }
            var tile = BlockPos.ofFloored(point.x(), point.y(), point.z()).subtract(min);
            if (!safeTiles.remove(tile)) throw new IllegalStateException("Guard Point " + point.id() + " needs a distinct clear deck tile.");
            guards.add(tile);
        }
        var cannons = new ArrayList<BlockPos>();
        var muzzles = new ArrayList<BlockPos>();
        for (var entry : build.entrySet()) {
            if (!PirateCannon.isCannon(entry.getValue())) continue;
            if (cannons.size() == MAX_CANNONS) throw new IllegalStateException("A pirate ship may carry up to eight cannons.");
            var cannon = entry.getKey();
            var station = cannonStation(cannon, entry.getValue(), safeTiles);
            if (station == null) throw new IllegalStateException("Leave a clear deck tile behind or beside the pirate cannon at "
                    + min.add(cannon).toShortString() + ".");
            safeTiles.remove(station);
            cannons.add(station);
            muzzles.add(cannon);
        }
        if (guards.isEmpty()) guards.addAll(randomGuards(safeTiles, crew, random));
        return new Template(blocks, guards, cannons, muzzles);
    }

    static BlockPos cannonStation(BlockPos cannon, BlockState state, java.util.Collection<BlockPos> safeTiles) {
        var facing = PirateCannon.facing(state);
        for (var direction : List.of(facing.getOpposite(), facing.rotateYClockwise(), facing.rotateYCounterclockwise())) {
            var tile = cannon.offset(direction);
            if (safeTiles.contains(tile)) return tile;
        }
        return null;
    }

    static List<BlockPos> randomGuards(List<BlockPos> safeTiles, int crew, RandomGenerator random) {
        var remaining = new ArrayList<>(safeTiles);
        var guards = new ArrayList<BlockPos>();
        for (int i = 0; i < Math.min(crew, MAX_GUARDS) && !remaining.isEmpty(); i++) {
            guards.add(remaining.remove(random.nextInt(remaining.size())));
        }
        return List.copyOf(guards);
    }

    private static boolean clear(java.util.Map<BlockPos, BlockState> build, BlockPos pos) {
        var state = build.get(pos);
        return state == null || state.getCollisionShape(EmptyBlockView.INSTANCE, pos).isEmpty();
    }

    private static void requireOffset(AreaBounds bounds, BlockPos offset, java.util.Set<BlockPos> seen) {
        if (offset.getX() < 0 || offset.getY() < 0 || offset.getZ() < 0
                || offset.getX() >= bounds.sizeX() || offset.getY() >= bounds.sizeY() || offset.getZ() >= bounds.sizeZ()
                || !seen.add(offset)) {
            throw new IllegalArgumentException("Invalid pirate ship marker offset.");
        }
    }

    private static void writeMarkers(DataOutputStream out, List<BlockPos> positions, int maximum) throws IOException {
        if (positions.size() > maximum) throw new IOException("Too many pirate ship markers.");
        out.writeByte(positions.size());
        for (var pos : positions) out.writeLong(pos.asLong());
    }

    private static List<BlockPos> readMarkers(DataInputStream in, int maximum) throws IOException {
        int count = in.readUnsignedByte();
        if (count > maximum || count * Long.BYTES > in.available()) throw new IOException("Invalid pirate ship markers.");
        var result = new ArrayList<BlockPos>(count);
        for (int index = 0; index < count; index++) result.add(BlockPos.fromLong(in.readLong()));
        return List.copyOf(result);
    }

    private static Path path(MinecraftServer server, String hash) {
        return server.getSavePath(WorldSavePath.ROOT).resolve("chronicle").resolve("journey-pirates").resolve(hash + ".bin");
    }

    private static String fingerprint(byte[] bytes) throws IOException {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            return java.util.HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IOException("SHA-256 is unavailable.", unavailable);
        }
    }
}
