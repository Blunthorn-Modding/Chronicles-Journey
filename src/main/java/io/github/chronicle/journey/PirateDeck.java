package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaBounds;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;

/** Fixed, temporary build in the empty sky alongside the surveyed vessel. */
final class PirateDeck {
    private PirateDeck() {}

    static BlockPos templateOrigin(PirateRaid.State raid) {
        var template = raid.template();
        var size = template.blocks().bounds();
        var edge = raid.berth();
        int x = switch (raid.side()) {
            case EAST -> edge.getX() + 12;
            case WEST -> edge.getX() - 11 - size.sizeX();
            default -> Math.max(0, edge.getX() - size.sizeX() / 2);
        };
        int z = switch (raid.side()) {
            case SOUTH -> edge.getZ() + 12;
            case NORTH -> edge.getZ() - 11 - size.sizeZ();
            default -> Math.max(0, edge.getZ() - size.sizeZ() / 2);
        };
        int deck = java.util.stream.Stream.concat(template.guards().stream(), template.cannons().stream())
                .mapToInt(BlockPos::getY).min().orElse(1) - 1;
        return new BlockPos(x, edge.getY() - deck, z);
    }

    static Box templateBounds(PirateRaid.State raid) {
        var min = templateOrigin(raid);
        var size = raid.template().blocks().bounds();
        return new Box(min.getX(), min.getY(), min.getZ(), min.getX() + size.sizeX(),
                min.getY() + size.sizeY() + 2, min.getZ() + size.sizeZ());
    }

    static Map<BlockPos, BlockState> blocks(MinecraftServer server, AreaBounds hull, PirateRaid.State raid) {
        if (raid.template() == null) return blocks(hull, raid);
        var origin = templateOrigin(raid);
        var snapshot = raid.template().blocks();
        var min = VesselInspection.position(snapshot.bounds().min());
        var palette = new HashMap<String, BlockState>();
        var build = new LinkedHashMap<BlockPos, BlockState>();
        for (int i = 0; i < snapshot.cells(); i++) {
            var cell = snapshot.cell(i);
            var state = palette.computeIfAbsent(cell.blockStateJson(), ignored -> VesselTransfer.decode(server, cell));
            if (!state.isAir()) build.put(origin.add(VesselTransfer.position(snapshot.bounds(), i).subtract(min)), state);
        }
        return build;
    }

    static BlockPos anchor(AreaBounds hull, PirateRaid.State raid) {
        BlockPos edge = raid.berth();
        var side = raid.side();
        var shifted = side.getAxis() == Direction.Axis.X
                ? new BlockPos(edge.getX(), edge.getY(), Math.max(edge.getZ(), hull.min().z() + 4))
                : new BlockPos(Math.max(edge.getX(), hull.min().x() + 4), edge.getY(), edge.getZ());
        return shifted.offset(side, 14);
    }

    static BlockPos local(BlockPos anchor, Direction side, int across, int along, int y) {
        return anchor.offset(side, across).offset(side.rotateYClockwise(), along).up(y);
    }

    static BlockPos muzzle(AreaBounds hull, PirateRaid.State raid, int gunner) {
        if (raid.template() != null) return templateOrigin(raid).add(raid.template().muzzles().get(gunner));
        return local(anchor(hull, raid), raid.side(), -2, gunner == 0 ? -2 : 2, 1);
    }

    static BlockPos gunnerStation(AreaBounds hull, PirateRaid.State raid, int gunner) {
        if (raid.template() != null) return templateOrigin(raid).add(raid.template().cannons().get(gunner));
        return local(anchor(hull, raid), raid.side(), 0, gunner == 0 ? -2 : 2, 1);
    }

    static BlockPos loot(AreaBounds hull, PirateRaid.State raid) {
        return local(anchor(hull, raid), raid.side(), 1, 3, 1);
    }

    static Map<BlockPos, BlockState> blocks(AreaBounds hull, PirateRaid.State raid) {
        var build = new LinkedHashMap<BlockPos, BlockState>();
        var side = raid.side();
        var anchor = anchor(hull, raid);
        for (int along = -4; along <= 4; along++) {
            int width = Math.abs(along) == 4 ? 1 : 2;
            for (int across = -width; across <= width; across++) {
                build.put(local(anchor, side, across, along, 0), Blocks.SPRUCE_PLANKS.getDefaultState());
                if (Math.abs(along) < 4 && Math.abs(across) == width) {
                    build.put(local(anchor, side, across, along, -1), Blocks.DARK_OAK_PLANKS.getDefaultState());
                }
            }
        }
        // Existing open raids must still recognize and retire their original boarding blocks.
        if (raid.legacyGangway()) {
            for (int distance = 1; distance <= 13; distance++) {
                var bridge = raid.berth().offset(side, distance);
                for (int width = -1; width <= 1; width++) {
                    build.put(bridge.offset(side.rotateYClockwise(), width), Blocks.OAK_PLANKS.getDefaultState());
                }
            }
        }
        for (int y = 1; y <= 6; y++) build.put(anchor.up(y), Blocks.STRIPPED_DARK_OAK_LOG.getDefaultState());
        for (int along = -2; along <= 2; along++) {
            for (int y = 4; y <= 6; y++) {
                if (along != 0) build.put(local(anchor, side, 0, along, y),
                        (y == 5 ? Blocks.WHITE_WOOL : Blocks.RED_WOOL).getDefaultState());
            }
        }
        for (int gunner = 0; gunner < PirateRaid.GUNNERS; gunner++) {
            int along = gunner == 0 ? -2 : 2;
            build.put(local(anchor, side, -1, along, 1), Blocks.POLISHED_BLACKSTONE.getDefaultState());
            build.put(muzzle(hull, raid, gunner), Blocks.POLISHED_BLACKSTONE.getDefaultState());
        }
        for (int along : new int[]{-3, 3}) {
            build.put(local(anchor, side, 2, along, 0), Blocks.SEA_LANTERN.getDefaultState());
        }
        build.put(loot(hull, raid), Blocks.BARREL.getDefaultState());
        return build;
    }

    static List<BlockPos> guardStations(AreaBounds hull, PirateRaid.State raid) {
        if (raid.template() != null) {
            var origin = templateOrigin(raid);
            return raid.template().guards().stream().map(origin::add).toList();
        }
        var anchor = anchor(hull, raid);
        return List.of(local(anchor, raid.side(), -1, -3, 1), local(anchor, raid.side(), -1, 0, 1),
                local(anchor, raid.side(), -1, 3, 1));
    }

    static List<BlockPos> randomGuardStations(net.minecraft.server.world.ServerWorld world, AreaBounds hull, PirateRaid.State raid,
                                            Map<BlockPos, BlockState> build, int crew, java.util.UUID passage) {
        var anchor = anchor(hull, raid);
        var candidates = build.keySet().stream().filter(pos -> pos.getY() == anchor.getY())
                .filter(pos -> world.getBlockState(pos).isSideSolidFullSquare(world, pos, Direction.UP)).map(BlockPos::up)
                .filter(pos -> world.getBlockState(pos).getCollisionShape(world, pos).isEmpty()
                        && world.getBlockState(pos.up()).getCollisionShape(world, pos.up()).isEmpty())
                .filter(pos -> !pos.equals(gunnerStation(hull, raid, 0)) && !pos.equals(gunnerStation(hull, raid, 1))).toList();
        return PirateShip.randomGuards(candidates, crew, new java.util.Random(passage.getMostSignificantBits() ^ passage.getLeastSignificantBits()));
    }

    static Box bounds(Map<BlockPos, BlockState> build) {
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (var pos : build.keySet()) {
            minX = Math.min(minX, pos.getX()); minY = Math.min(minY, pos.getY()); minZ = Math.min(minZ, pos.getZ());
            maxX = Math.max(maxX, pos.getX()); maxY = Math.max(maxY, pos.getY()); maxZ = Math.max(maxZ, pos.getZ());
        }
        return new Box(minX, minY, minZ, maxX + 1.0, maxY + 3.0, maxZ + 1.0);
    }
}
