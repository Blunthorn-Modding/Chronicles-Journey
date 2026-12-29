package io.github.chronicle.journey;

import com.google.gson.JsonParser;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.serialization.JsonOps;
import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.areas.AreaCell;
import io.github.chronicle.core.areas.AreaSnapshot;
import io.github.chronicle.core.authoring.AuthoringSite;
import io.github.chronicle.core.authoring.BlockPosition;
import io.github.chronicle.core.server.AreaChanges;
import io.github.chronicle.core.server.AreaWorldPolicies;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.block.AbstractSignBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.HangingSignBlock;
import net.minecraft.block.WallHangingSignBlock;
import net.minecraft.block.WallSignBlock;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.block.entity.LootableContainerBlockEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.StringNbtReader;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.RegistryOps;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

/** Read-only inspection of a translation between two already loaded vessel footprints. */
final class VesselInspection {
    // This pass runs synchronously. A larger vessel needs a budgeted inspection across ticks.
    static final int MAX_CELLS = 4096;
    private static final int MAX_PAYLOAD_BYTES = 1024 * 1024;

    private VesselInspection() {}

    static Result inspect(MinecraftServer server, JourneyConfig config, Map<String, AuthoringSite> sites,
                          JourneyConfig.Route route, AreaBounds source, Set<UUID> travelers) {
        if (!server.isOnThread()) throw new IllegalStateException("Vessel inspection requires the server thread.");
        return inspect(server, source, targetBounds(config, sites, route, source), travelers);
    }

    static AreaBounds targetBounds(JourneyConfig config, Map<String, AuthoringSite> sites, JourneyConfig.Route route, AreaBounds source) {
        var from = config.destinations().get(route.from());
        var to = config.destinations().get(route.to());
        if (!source.dimension().equals(from.dimension())) {
            throw new IllegalArgumentException("Choose a vessel Region in the route's source world.");
        }
        return translate(source, point(from, sites), point(to, sites));
    }

    static Result inspect(MinecraftServer server, AreaBounds source, AreaBounds target, Set<UUID> travelers) {
        if (!server.isOnThread()) throw new IllegalStateException("Vessel inspection requires the server thread.");
        if (overlaps(source, target)) throw new IllegalStateException("Transfer footprints overlap.");
        VesselTransfer.requireUnbound(server, source, target);
        ServerWorld sourceWorld = loadedWorld(server, source);
        ServerWorld targetWorld = loadedWorld(server, target);
        AreaWorldPolicies.validate(server, source);
        AreaWorldPolicies.validate(server, target);
        var cargo = DeckTransfer.inspect(sourceWorld, source, travelers);
        requireVacantOfEntities(targetWorld, target, "Landing footprint");

        var sourceCells = new ArrayList<AreaCell>(source.cells());
        var beforeCells = new ArrayList<AreaCell>(target.cells());
        var afterCells = new ArrayList<AreaCell>(target.cells());
        BlockPos sourceMin = position(source.min());
        BlockPos targetMin = position(target.min());
        Box hull = box(source);
        var airStates = new LinkedHashMap<BlockState, AreaCell>();
        int blocks = 0;
        int blockEntities = 0;
        long payloadBytes = 0;
        // Same order as Core's Area snapshot codec and native writer.
        for (int y = 0; y < source.sizeY(); y++) {
            for (int z = 0; z < source.sizeZ(); z++) {
                for (int x = 0; x < source.sizeX(); x++) {
                    BlockPos origin = sourceMin.add(x, y, z);
                    BlockPos landing = targetMin.add(x, y, z);
                    BlockState landingState = targetWorld.getBlockState(landing);
                    if (!landingState.isAir() || targetWorld.getBlockEntity(landing) != null) {
                        throw new IllegalStateException("Landing footprint is occupied at " + landing.toShortString() + ".");
                    }
                    AreaCell before = airStates.computeIfAbsent(landingState, state -> new AreaCell(encode(server, state), null));
                    beforeCells.add(before);
                    BlockState state = sourceWorld.getBlockState(origin);
                    if (state.isAir()) {
                        sourceCells.add(airStates.computeIfAbsent(state, air -> new AreaCell(encode(server, air), null)));
                        afterCells.add(before);
                        continue;
                    }
                    if (!state.getFluidState().isEmpty()) {
                        throw new IllegalStateException("Vessel contains fluid or a waterlogged block at " + origin.toShortString() + ".");
                    }
                    if (state.getBlock() instanceof AbstractSignBlock && !hasOnboardSignSupport(sourceWorld, hull, origin, state)) {
                        throw new IllegalStateException("Sign at " + origin.toShortString() + " needs a valid mount inside the vessel Region.");
                    }
                    AreaCell sourceCell = captureCell(server, sourceWorld, source, origin, state);
                    sourceCells.add(sourceCell);
                    var data = readBlockEntity(sourceCell, origin);
                    if (data != null) {
                        payloadBytes += 3L * sourceCell.blockEntityNbt().length(); // Conservative UTF-8 upper bound.
                        if (payloadBytes > MAX_PAYLOAD_BYTES) throw new IllegalStateException("Vessel block entity data exceeds inspection limits.");
                        if (VesselLore.mayContainMarker(sourceCell)) VesselLore.books(server, state, origin, data);
                        verifyReconstruction(targetWorld, state, data, landing);
                        afterCells.add(new AreaCell(sourceCell.blockStateJson(), data.toString()));
                        blockEntities++;
                    } else {
                        afterCells.add(sourceCell);
                    }
                    blocks++;
                }
            }
        }
        if (blocks == 0) throw new IllegalStateException("Vessel Region contains no blocks.");
        return new Result(snapshot(source, sourceCells), snapshot(target, beforeCells), snapshot(target, afterCells), blocks, blockEntities, cargo);
    }

    static AreaSnapshot emptyLanding(MinecraftServer server, AreaBounds bounds) {
        ServerWorld world = loadedWorld(server, bounds);
        AreaWorldPolicies.validate(server, bounds);
        requireVacantOfEntities(world, bounds, "Transit footprint");
        var cells = new ArrayList<AreaCell>(bounds.cells());
        var states = new LinkedHashMap<BlockState, AreaCell>();
        for (int i = 0; i < bounds.cells(); i++) {
            BlockPos pos = VesselTransfer.position(bounds, i);
            BlockState state = world.getBlockState(pos);
            if (!state.isAir() || world.getBlockEntity(pos) != null) {
                throw new IllegalStateException("Transit footprint is occupied at " + pos.toShortString() + ".");
            }
            cells.add(states.computeIfAbsent(state, air -> new AreaCell(encode(server, air), null)));
        }
        return snapshot(bounds, cells);
    }

    /** Project the already charged cargo onto another empty footprint using the native block entity codec. */
    static AreaSnapshot retarget(MinecraftServer server, Result live, AreaSnapshot empty) {
        var world = loadedWorld(server, empty.bounds());
        var charged = live.landingAfter();
        var cells = new ArrayList<AreaCell>(charged.cells());
        for (int i = 0; i < charged.cells(); i++) {
            var cell = charged.cell(i);
            if (live.landingBefore().cell(i).equals(cell)) {
                cells.add(empty.cell(i));
            } else if (cell.blockEntityNbt() == null) {
                cells.add(cell);
            } else {
                var pos = VesselTransfer.position(empty.bounds(), i);
                var nbt = readBlockEntity(cell, pos);
                verifyReconstruction(world, VesselTransfer.decode(server, cell), nbt, pos);
                cells.add(new AreaCell(cell.blockStateJson(), nbt.toString()));
            }
        }
        return snapshot(empty.bounds(), cells);
    }

    private static boolean hasOnboardSignSupport(ServerWorld world, Box hull, BlockPos pos, BlockState state) {
        return switch (state.getBlock()) {
            case WallHangingSignBlock sign -> {
                var side = state.get(WallHangingSignBlock.FACING).rotateYClockwise();
                yield hasWallHangingSignAnchor(world, hull, pos, state, sign, side)
                        || hasWallHangingSignAnchor(world, hull, pos, state, sign, side.getOpposite());
            }
            case WallSignBlock ignored -> hull.contains(Vec3d.ofCenter(pos.offset(state.get(WallSignBlock.FACING).getOpposite())))
                    && state.canPlaceAt(world, pos);
            case HangingSignBlock ignored -> hull.contains(Vec3d.ofCenter(pos.up())) && state.canPlaceAt(world, pos);
            default -> hull.contains(Vec3d.ofCenter(pos.down())) && state.canPlaceAt(world, pos);
        };
    }

    private static boolean hasWallHangingSignAnchor(ServerWorld world, Box hull, BlockPos pos, BlockState state,
                                                     WallHangingSignBlock sign, Direction towardMount) {
        // A chain of hanging signs needs a mount at one end. Signs alone can satisfy their neighbor checks.
        Direction face = towardMount.getOpposite();
        for (BlockPos mount = pos.offset(towardMount); hull.contains(Vec3d.ofCenter(mount)); mount = mount.offset(towardMount)) {
            if (!sign.canAttachTo(world, state, mount, face)) return false;
            if (!(world.getBlockState(mount).getBlock() instanceof WallHangingSignBlock)) return true;
        }
        return false;
    }

    private static AreaSnapshot snapshot(AreaBounds bounds, List<AreaCell> cells) {
        var palette = new LinkedHashMap<String, Integer>();
        var entities = new LinkedHashMap<Integer, String>();
        int[] indices = new int[cells.size()];
        for (int i = 0; i < indices.length; i++) {
            AreaCell cell = cells.get(i);
            indices[i] = palette.computeIfAbsent(cell.blockStateJson(), key -> palette.size());
            if (cell.blockEntityNbt() != null) entities.put(i, cell.blockEntityNbt());
        }
        return new AreaSnapshot(bounds, List.copyOf(palette.keySet()), indices, entities);
    }

    /** A review follows the ship and its inventory. The exact furnace clocks are captured at commitment. */
    static List<DeckCargo> reviewCargo(List<DeckCargo> cargo) {
        return cargo.stream().map(DeckTransfer::forReview).toList();
    }

    static AreaSnapshot forReview(AreaSnapshot source) {
        var equivalent = new LinkedHashMap<Integer, AreaCell>();
        for (int index : source.blockEntities().keySet()) {
            var cell = source.cell(index);
            var state = JsonParser.parseString(cell.blockStateJson()).getAsJsonObject();
            if (!VesselTransfer.isVanillaSmelter(state.get("Name").getAsString())) continue;
            var properties = state.getAsJsonObject("Properties");
            if (properties != null && properties.has("lit")) properties.addProperty("lit", "false");
            var data = readBlockEntity(cell, VesselTransfer.position(source.bounds(), index));
            data.remove("lit_time_remaining");
            data.remove("lit_total_time");
            data.remove("cooking_time_spent");
            data.remove("cooking_total_time");
            equivalent.put(index, new AreaCell(state.toString(), data.toString()));
        }
        if (equivalent.isEmpty()) return source;
        var cells = new ArrayList<AreaCell>(source.cells());
        for (int index = 0; index < source.cells(); index++) cells.add(equivalent.getOrDefault(index, source.cell(index)));
        return snapshot(source.bounds(), cells);
    }

    static AreaBounds translate(AreaBounds source, AuthoringSite.Location from, AuthoringSite.Location to) {
        if (source.cells() > MAX_CELLS) throw new IllegalArgumentException("Vessel inspection supports up to " + MAX_CELLS + " cells.");
        if (!source.dimension().equals(from.dimension())) throw new IllegalArgumentException("Vessel and source Point must share a world.");
        BlockPos delta = floor(to).subtract(floor(from));
        var target = new AreaBounds(source.regionId(), to.dimension(), source.regionRevision(),
                coordinate(position(source.min()).add(delta)), coordinate(position(source.max()).add(delta)));
        if (overlaps(source, target)) {
            throw new IllegalArgumentException("Vessel and landing footprints overlap.");
        }
        return target;
    }

    static AuthoringSite.Location point(JourneyConfig.Destination destination, Map<String, AuthoringSite> sites) {
        if (sites.get(destination.landingPoint()) instanceof AuthoringSite.Location point
                && point.revision() == destination.pointRevision() && point.dimension().equals(destination.dimension())) {
            return point;
        }
        throw new IllegalArgumentException(destination.label() + ": " + Journey.landingStatus(destination, sites.get(destination.landingPoint())));
    }

    static boolean sameFootprint(AreaBounds a, AreaBounds b) {
        return a.dimension().equals(b.dimension()) && a.min().equals(b.min()) && a.max().equals(b.max());
    }

    static boolean overlaps(AreaBounds a, AreaBounds b) {
        return a.dimension().equals(b.dimension()) && box(a).intersects(box(b));
    }

    static ServerWorld loadedWorld(MinecraftServer server, AreaBounds bounds) {
        ServerWorld world = worldFor(server, bounds);
        for (int x = bounds.min().x() >> 4; x <= bounds.max().x() >> 4; x++) {
            for (int z = bounds.min().z() >> 4; z <= bounds.max().z() >> 4; z++) {
                if (!world.getChunkManager().isChunkLoaded(x, z)) {
                    throw new UnloadedFootprint("Footprint chunk is unloaded in " + bounds.dimension() + " at " + x + ", " + z + ".");
                }
            }
        }
        return world;
    }

    static ServerWorld worldFor(MinecraftServer server, AreaBounds bounds) {
        ServerWorld world = server.getWorld(RegistryKey.of(RegistryKeys.WORLD, Identifier.of(bounds.dimension())));
        if (world == null) throw new IllegalStateException("World unavailable: " + bounds.dimension());
        BlockPos min = position(bounds.min());
        BlockPos max = position(bounds.max());
        if (!world.isInBuildLimit(min) || !world.isInBuildLimit(max)
                || !world.getWorldBorder().contains(min) || !world.getWorldBorder().contains(max)) {
            throw new IllegalArgumentException("Footprint is outside the build limits or border of " + bounds.dimension() + ".");
        }
        return world;
    }

    static final class UnloadedFootprint extends IllegalStateException {
        UnloadedFootprint(String message) { super(message); }
    }

    static AreaCell captureCell(MinecraftServer server, ServerWorld world, AreaBounds bounds,
                                        BlockPos pos, BlockState state) {
        BlockEntity entity = world.getBlockEntity(pos);
        if (entity instanceof LootableContainerBlockEntity lootable && lootable.getLootTable() != null) {
            throw new IllegalStateException("Vessel contains an unresolved loot table at " + pos.toShortString() + ".");
        }
        if (state.hasBlockEntity() != (entity != null)) {
            throw new IllegalStateException("Vessel block entity state is incomplete at " + pos.toShortString() + ".");
        }
        // These live block entities use Journey's reconstruction checks instead of Core's template allowlist.
        if (state.isOf(Blocks.LECTERN)) {
            return new AreaCell(encode(server, state), entity.createNbtWithIdentifyingData(world.getRegistryManager()).toString());
        }
        if (VesselTransfer.isVanillaSmelter(state)) {
            if (!(entity instanceof AbstractFurnaceBlockEntity smelter)) {
                throw new IllegalStateException("Vessel furnace data is incomplete at " + pos.toShortString() + ".");
            }
            return new AreaCell(encode(server, state), smelter.createNbtWithIdentifyingData(world.getRegistryManager()).toString());
        }
        return AreaChanges.captureCell(server, world, pos, bounds, false);
    }

    private static String encode(MinecraftServer server, BlockState state) {
        return BlockState.CODEC.encodeStart(RegistryOps.of(JsonOps.INSTANCE, server.getRegistryManager()), state)
                .getOrThrow().toString();
    }

    static NbtCompound readBlockEntity(AreaCell cell, BlockPos pos) {
        String nbt = cell.blockEntityNbt();
        try {
            return nbt == null ? null : StringNbtReader.parse(nbt);
        } catch (CommandSyntaxException invalid) {
            throw new IllegalStateException("Vessel block entity data is invalid at " + pos.toShortString() + ".", invalid);
        }
    }

    private static void verifyReconstruction(ServerWorld world, BlockState state, NbtCompound data, BlockPos landing) {
        data.putInt("x", landing.getX());
        data.putInt("y", landing.getY());
        data.putInt("z", landing.getZ());
        var rebuilt = BlockEntity.createFromNbt(landing, state, data.copy(), world.getRegistryManager());
        if (rebuilt == null || !data.equals(rebuilt.createNbtWithIdentifyingData(world.getRegistryManager()))) {
            throw new IllegalStateException("Block entity data did not survive reconstruction at " + landing.toShortString() + ".");
        }
    }

    static void requireVacantOfEntities(ServerWorld world, AreaBounds bounds, String label) {
        requireVacantOfEntities(world, bounds, label, Set.of());
    }

    static void requireVacantOfEntities(ServerWorld world, AreaBounds bounds, String label, Set<UUID> travelers) {
        Box volume = box(bounds);
        if (world.getPlayers().stream().anyMatch(player -> !travelers.contains(player.getUuid()) && player.getBoundingBox().intersects(volume))
                || !world.getOtherEntities(null, volume, entity -> !(entity instanceof ServerPlayerEntity player)
                || !travelers.contains(player.getUuid())).isEmpty()) {
            throw new IllegalStateException(label + " contains players or other entities. Clear it for this inspection.");
        }
    }

    static Box box(AreaBounds bounds) {
        return new Box(bounds.min().x(), bounds.min().y(), bounds.min().z(),
                bounds.max().x() + 1.0, bounds.max().y() + 1.0, bounds.max().z() + 1.0);
    }

    private static BlockPos floor(AuthoringSite.Location point) {
        return BlockPos.ofFloored(point.x(), point.y(), point.z());
    }

    static BlockPos position(BlockPosition pos) {
        return new BlockPos(pos.x(), pos.y(), pos.z());
    }

    private static BlockPosition coordinate(BlockPos pos) {
        return new BlockPosition(pos.getX(), pos.getY(), pos.getZ());
    }

    record Result(AreaSnapshot source, AreaSnapshot landingBefore, AreaSnapshot landingAfter,
                  int blocks, int blockEntities, List<DeckCargo> cargo) {
        Result(AreaSnapshot source, AreaSnapshot landingBefore, AreaSnapshot landingAfter, int blocks, int blockEntities) {
            this(source, landingBefore, landingAfter, blocks, blockEntities, List.of());
        }

        String summary() {
            AreaBounds target = landingBefore.bounds();
            return "Vessel inspection passed: " + blocks + " blocks, " + blockEntities + " block entities. Landing in "
                    + target.dimension() + " from " + position(target.min()).toShortString() + " to "
                    + position(target.max()).toShortString() + ". Inspection only; vessel stays in place.";
        }
    }
}
