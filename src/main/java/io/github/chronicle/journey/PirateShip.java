package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.areas.AreaCell;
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
import java.util.LinkedHashMap;
import java.util.List;
import net.minecraft.block.BlockState;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.enums.ChestType;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;

/** Immutable player-authored pirate ships captured from Core sites during expedition setup. */
final class PirateShip {
    static final int MAX_GUARDS = 24;
    static final int MAX_CANNONS = 8;
    private static final int MAX_TEMPLATE_BYTES = 1024 * 1024;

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

    record Template(AreaSnapshot blocks, List<BlockPos> guards, List<BlockPos> cannons) {
        Template {
            guards = List.copyOf(guards);
            cannons = List.copyOf(cannons);
            if (blocks.cells() > VesselInspection.MAX_CELLS || guards.size() > MAX_GUARDS || cannons.size() > MAX_CANNONS) {
                throw new IllegalArgumentException("Invalid pirate ship template size.");
            }
            var occupied = new java.util.HashSet<BlockPos>();
            for (var marker : guards) requireOffset(blocks.bounds(), marker, occupied);
            for (var marker : cannons) requireOffset(blocks.bounds(), marker, occupied);
        }

        void write(DataOutputStream out) throws IOException {
            byte[] snapshot = AreaSnapshotCodec.encode(blocks).bytes();
            if (snapshot.length > MAX_TEMPLATE_BYTES) throw new IOException("Pirate ship snapshot exceeds 1 MiB.");
            out.writeInt(snapshot.length);
            out.write(snapshot);
            writeMarkers(out, guards, MAX_GUARDS);
            writeMarkers(out, cannons, MAX_CANNONS);
        }

        static Template read(DataInputStream in) throws IOException {
            int length = in.readInt();
            if (length < 1 || length > MAX_TEMPLATE_BYTES || length > in.available()) {
                throw new IOException("Invalid pirate ship snapshot length.");
            }
            var blocks = AreaSnapshotCodec.decode(in.readNBytes(length), null);
            return new Template(blocks, readMarkers(in, MAX_GUARDS), readMarkers(in, MAX_CANNONS));
        }
    }

    static Design capture(MinecraftServer server, Design requested, Design previous,
                          java.util.Map<String, AuthoringSite> sites) throws IOException {
        if (requested == null) return null;
        if (requested.capture() != null && previous != null && previous.capture() != null && samePins(requested, previous)) {
            return previous;
        }
        var region = site(sites, requested.region(), AuthoringSite.Region.class);
        var bounds = AreaBounds.from(region);
        if (bounds.cells() > VesselInspection.MAX_CELLS) {
            throw new IllegalArgumentException("The pirate ship Region may cover up to " + VesselInspection.MAX_CELLS + " blocks.");
        }
        var world = VesselInspection.loadedWorld(server, bounds);
        var guards = markers(sites, requested.guards(), bounds, world, "guard", MAX_GUARDS);
        var cannons = markers(sites, requested.cannons(), bounds, world, "cannon", MAX_CANNONS);
        var markerTiles = new java.util.HashSet<>(guards);
        for (var cannon : cannons) {
            if (!markerTiles.add(cannon)) throw new IllegalArgumentException("Pirate ship markers cannot share a deck tile.");
        }
        var template = new Template(snapshot(server, world, bounds), guards, cannons);
        byte[] encoded = encode(template);
        String hash = fingerprint(encoded);
        var store = new AtomicDataFile(path(server, hash), MAX_TEMPLATE_BYTES);
        byte[] existing = store.load();
        if (existing == null) store.save(encoded);
        else if (!java.util.Arrays.equals(existing, encoded)) throw new IOException("Pirate ship capture hash does not match its stored content.");
        return new Design(requested.region(), requested.guards(), requested.cannons(), hash);
    }

    private static boolean samePins(Design left, Design right) {
        return right != null && samePin(left.region(), right.region()) && samePins(left.guards(), right.guards())
                && samePins(left.cannons(), right.cannons());
    }

    private static boolean samePins(List<JourneyConfig.Attachment> left, List<JourneyConfig.Attachment> right) {
        if (left.size() != right.size()) return false;
        for (int index = 0; index < left.size(); index++) if (!samePin(left.get(index), right.get(index))) return false;
        return true;
    }

    private static boolean samePin(JourneyConfig.Attachment left, JourneyConfig.Attachment right) {
        return left.id().equals(right.id()) && left.revision() == right.revision();
    }

    static Template load(MinecraftServer server, Design design) throws IOException {
        if (design == null) return null;
        if (design.capture() == null) throw new IOException("Capture the pirate ship in the expedition editor before departure.");
        var bytes = new AtomicDataFile(path(server, design.capture()), MAX_TEMPLATE_BYTES).load();
        if (bytes == null || !fingerprint(bytes).equals(design.capture())) {
            throw new IOException("The captured pirate ship is unavailable or has changed.");
        }
        try (var input = new DataInputStream(new ByteArrayInputStream(bytes))) {
            var template = Template.read(input);
            if (input.available() != 0) throw new IOException("Unexpected data after pirate ship snapshot.");
            return template;
        }
    }

    private static AreaSnapshot snapshot(MinecraftServer server, ServerWorld world, AreaBounds bounds) {
        var cells = new ArrayList<AreaCell>(bounds.cells());
        var palette = new LinkedHashMap<String, Integer>();
        var entities = new LinkedHashMap<Integer, String>();
        for (int index = 0; index < bounds.cells(); index++) {
            BlockPos pos = VesselTransfer.position(bounds, index);
            BlockState state = world.getBlockState(pos);
            if (!state.getFluidState().isEmpty()) throw new IllegalArgumentException("Pirate ship contains fluid or a waterlogged block at " + pos.toShortString() + ".");
            if ((state.isOf(net.minecraft.block.Blocks.CHEST) || state.isOf(net.minecraft.block.Blocks.TRAPPED_CHEST))
                    && state.get(ChestBlock.CHEST_TYPE) != ChestType.SINGLE && doublePartner(world, bounds, pos, state) == null) {
                throw new IllegalArgumentException("Both halves of the pirate ship chest at " + pos.toShortString() + " must be inside the Region.");
            }
            AreaCell cell = io.github.chronicle.core.server.AreaChanges.captureCell(server, world, pos, bounds, true);
            int paletteIndex = palette.computeIfAbsent(cell.blockStateJson(), ignored -> palette.size());
            if (cell.blockEntityNbt() != null) entities.put(index, cell.blockEntityNbt());
            cells.add(cell);
        }
        if (cells.stream().allMatch(cell -> cell.blockEntityNbt() == null && cell.blockStateJson().contains("minecraft:air"))) {
            throw new IllegalArgumentException("Pirate ship Region contains no blocks.");
        }
        int[] indices = new int[cells.size()];
        for (int index = 0; index < cells.size(); index++) indices[index] = palette.get(cells.get(index).blockStateJson());
        return new AreaSnapshot(bounds, List.copyOf(palette.keySet()), indices, entities);
    }

    private static List<BlockPos> markers(java.util.Map<String, AuthoringSite> sites, List<JourneyConfig.Attachment> requested,
                                          AreaBounds bounds, ServerWorld world, String label, int maximum) {
        if (requested.size() > maximum) throw new IllegalArgumentException("Too many pirate ship " + label + " markers.");
        var result = new ArrayList<BlockPos>();
        for (var attachment : requested) {
            var point = site(sites, attachment, AuthoringSite.Location.class);
            if (!point.dimension().equals(bounds.dimension())) throw new IllegalArgumentException("Pirate ship " + label + " Point " + point.id() + " is in another world.");
            var feet = BlockPos.ofFloored(point.x(), point.y(), point.z());
            var floor = feet.down();
            if (!inside(bounds, floor) || !inside(bounds, feet) || !inside(bounds, feet.up()) || !world.getBlockState(floor).isSideSolidFullSquare(world, floor, net.minecraft.util.math.Direction.UP)
                    || !world.getBlockState(feet).getCollisionShape(world, feet).isEmpty()
                    || !world.getBlockState(feet.up()).getCollisionShape(world, feet.up()).isEmpty()) {
                throw new IllegalArgumentException("Pirate ship " + label + " Point " + point.id() + " needs a clear deck tile inside the Region.");
            }
            var offset = feet.subtract(VesselInspection.position(bounds.min()));
            if (result.contains(offset)) {
                throw new IllegalArgumentException("Pirate ship markers cannot share a deck tile.");
            }
            result.add(offset);
        }
        return List.copyOf(result);
    }

    private static boolean inside(AreaBounds bounds, BlockPos pos) {
        return pos.getX() >= bounds.min().x() && pos.getX() <= bounds.max().x()
                && pos.getY() >= bounds.min().y() && pos.getY() <= bounds.max().y()
                && pos.getZ() >= bounds.min().z() && pos.getZ() <= bounds.max().z();
    }

    private static BlockPos doublePartner(ServerWorld world, AreaBounds bounds, BlockPos position, BlockState state) {
        for (var direction : net.minecraft.util.math.Direction.Type.HORIZONTAL) {
            var adjacent = position.offset(direction);
            var other = world.getBlockState(adjacent);
            if (other.isOf(state.getBlock()) && other.get(ChestBlock.CHEST_TYPE) != ChestType.SINGLE && inside(bounds, adjacent)) return adjacent;
        }
        return null;
    }

    private static void requireOffset(AreaBounds bounds, BlockPos offset, java.util.Set<BlockPos> seen) {
        if (offset.getX() < 0 || offset.getY() < 0 || offset.getZ() < 0
                || offset.getX() >= bounds.sizeX() || offset.getY() >= bounds.sizeY() || offset.getZ() >= bounds.sizeZ()
                || !seen.add(offset)) {
            throw new IllegalArgumentException("Invalid pirate ship marker offset.");
        }
    }

    private static <T extends AuthoringSite> T site(java.util.Map<String, AuthoringSite> sites,
                                                     JourneyConfig.Attachment attachment, Class<T> type) {
        var actual = sites.get(attachment.id());
        if (!type.isInstance(actual) || actual.revision() != attachment.revision()) {
            throw new IllegalArgumentException("Choose the current Core site for " + attachment.id() + ".");
        }
        return type.cast(actual);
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

    private static byte[] encode(Template template) throws IOException {
        var bytes = new java.io.ByteArrayOutputStream();
        try (var output = new DataOutputStream(bytes)) { template.write(output); }
        byte[] encoded = bytes.toByteArray();
        if (encoded.length > MAX_TEMPLATE_BYTES) throw new IOException("Pirate ship snapshot exceeds 1 MiB.");
        return encoded;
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
