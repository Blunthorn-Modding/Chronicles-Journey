package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaBounds;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.block.Blocks;
import net.minecraft.block.BlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.decoration.DisplayEntity.BlockDisplayEntity;
import net.minecraft.entity.mob.PillagerEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.storage.WriteView;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import org.slf4j.LoggerFactory;

/** A temporary raider alongside the expedition ship, with one pillager per cannon. */
final class PirateRaid {
    static final int GUNNERS = 2;
    private static final Map<MinecraftServer, PirateShip> SHIPS = new IdentityHashMap<>();
    private static final org.slf4j.Logger LOGGER = LoggerFactory.getLogger("chronicle_journey");

    private PirateRaid() {}

    record State(Direction side, int disabled) {
        State {
            if (!side.getAxis().isHorizontal() || disabled < 0 || disabled >= 1 << GUNNERS) {
                throw new IllegalArgumentException("Invalid Journey pirate crew.");
            }
        }

        boolean armed(int gunner) { return gunner >= 0 && gunner < GUNNERS && (disabled & (1 << gunner)) == 0; }
        boolean disarmed() { return disabled == (1 << GUNNERS) - 1; }
        State disable(int gunner) { return new State(side, disabled | (1 << gunner)); }

        void write(DataOutputStream out) throws IOException {
            out.writeUTF(side.getId());
            out.writeByte(disabled);
        }

        static State read(DataInputStream in) throws IOException {
            Direction side = Direction.byId(in.readUTF());
            if (side == null) throw new IOException("Invalid Journey pirate approach.");
            return new State(side, in.readUnsignedByte());
        }
    }

    static State plan(MinecraftServer server, AreaBounds bounds) {
        var world = VesselInspection.loadedWorld(server, bounds);
        for (Direction side : List.of(Direction.EAST, Direction.SOUTH, Direction.WEST, Direction.NORTH)) {
            if (spaceIsClear(world, anchor(bounds, side), side)) return new State(side, 0);
        }
        return null;
    }

    private static boolean spaceIsClear(ServerWorld world, BlockPos anchor, Direction side) {
        for (int along = -4; along <= 4; along++) {
            for (int across = -2; across <= 1; across++) {
                var column = local(anchor, side, across, along, -1);
                if (!world.getChunkManager().isChunkLoaded(column.getX() >> 4, column.getZ() >> 4)) return false;
                for (int y = 0; y <= 6; y++) {
                    var pos = column.up(y);
                    if (!world.isInBuildLimit(pos) || !world.getWorldBorder().contains(pos) || !world.isAir(pos)) return false;
                }
            }
        }
        return true;
    }

    static BlockPos anchor(AreaBounds bounds, Direction side) {
        int x = switch (side) {
            case WEST -> bounds.min().x() - 14;
            case EAST -> bounds.max().x() + 14;
            default -> bounds.min().x() + Math.max(4, bounds.sizeX() / 2);
        };
        int z = switch (side) {
            case NORTH -> bounds.min().z() - 14;
            case SOUTH -> bounds.max().z() + 14;
            default -> bounds.min().z() + Math.max(4, bounds.sizeZ() / 2);
        };
        return new BlockPos(x, bounds.min().y(), z);
    }

    static BlockPos muzzle(AreaBounds bounds, Direction side, int gunner) {
        return local(anchor(bounds, side), side, -2, gunner == 0 ? -2 : 2, 1);
    }

    private static BlockPos local(BlockPos anchor, Direction side, int across, int along, int y) {
        return anchor.offset(side, across).offset(side.rotateYClockwise(), along).up(y);
    }

    static boolean showShip(MinecraftServer server, TransferJournal journal, TransferJournal.Prepared passage) {
        var raid = passage.transit().raid();
        if (SHIPS.containsKey(server)) return true;
        var bounds = passage.landingAfter().bounds();
        var world = VesselInspection.loadedWorld(server, bounds);
        var anchor = anchor(bounds, raid.side());
        if (world.getPlayers().isEmpty() || !spaceIsClear(world, anchor, raid.side())) return false;
        var entities = new ArrayList<Entity>();
        Direction side = raid.side();
        for (int along = -4; along <= 4; along++) {
            int width = Math.abs(along) == 4 ? 0 : 1;
            for (int across = -width; across <= width; across++) {
                addBlock(world, entities, local(anchor, side, across, along, 0), Blocks.DARK_OAK_PLANKS.getDefaultState());
            }
            if (Math.abs(along) <= 3) addBlock(world, entities, local(anchor, side, 0, along, -1), Blocks.DARK_OAK_LOG.getDefaultState());
        }
        for (int y = 1; y <= 5; y++) addBlock(world, entities, anchor.up(y), Blocks.SPRUCE_LOG.getDefaultState());
        for (int along : new int[]{-1, 1}) {
            for (int y = 3; y <= 5; y++) addBlock(world, entities, local(anchor, side, 0, along, y), Blocks.BLACK_WOOL.getDefaultState());
        }
        for (int gunner = 0; gunner < GUNNERS; gunner++) {
            int along = gunner == 0 ? -2 : 2;
            addBlock(world, entities, local(anchor, side, -1, along, 1), Blocks.POLISHED_BLACKSTONE.getDefaultState());
            addBlock(world, entities, muzzle(bounds, side, gunner), Blocks.POLISHED_BLACKSTONE.getDefaultState());
            if (!raid.armed(gunner)) continue;
            var actor = new Gunner(world, journal, passage.id(), gunner);
            actor.refreshPositionAfterTeleport(Vec3d.ofBottomCenter(local(anchor, side, 0, along, 1)));
            float yaw = side.getOpposite().getPositiveHorizontalDegrees();
            actor.setYaw(yaw);
            actor.setHeadYaw(yaw);
            actor.setBodyYaw(yaw);
            entities.add(actor);
        }
        for (var entity : entities) {
            if (!world.spawnEntity(entity)) {
                entities.forEach(Entity::discard);
                return false;
            }
        }
        SHIPS.put(server, new PirateShip(entities));
        return true;
    }

    private static void addBlock(ServerWorld world, List<Entity> entities, BlockPos pos, BlockState state) {
        var block = new ShipBlock(world);
        block.setBlockState(state);
        block.setDisplayWidth(2);
        block.setDisplayHeight(2);
        block.setPosition(pos.getX(), pos.getY(), pos.getZ());
        entities.add(block);
    }

    static void clear(MinecraftServer server) {
        var ship = SHIPS.remove(server);
        if (ship != null) ship.entities().forEach(Entity::discard);
    }

    private record PirateShip(List<Entity> entities) {}

    private static final class ShipBlock extends BlockDisplayEntity {
        ShipBlock(ServerWorld world) { super(EntityType.BLOCK_DISPLAY, world); }
        @Override public boolean saveSelfData(WriteView view) { return false; }
    }

    private static final class Gunner extends PillagerEntity {
        private final TransferJournal journal;
        private final UUID passageId;
        private final int index;

        Gunner(ServerWorld world, TransferJournal journal, UUID passageId, int index) {
            super(EntityType.PILLAGER, world);
            this.journal = journal;
            this.passageId = passageId;
            this.index = index;
            setAiDisabled(true);
            setNoGravity(true);
            setPersistent();
            addCommandTag("journey_pirate_gunner");
            addCommandTag("journey_pirate_gunner_" + index);
        }

        @Override public void checkDespawn() {}
        @Override public boolean saveSelfData(WriteView view) { return false; }
        @Override protected boolean shouldDropLoot(ServerWorld world) { return false; }

        @Override public void onDeath(DamageSource source) {
            if (getEntityWorld() instanceof ServerWorld world) {
                var server = world.getServer();
                long now = JourneyTransit.now(server);
                try {
                    var current = journal.current();
                    if (journal.transitActiveAt(now) && current.id().equals(passageId) && current.transit().raid().armed(index)) {
                        journal.disableGunner(passageId, index, now);
                        JourneyTransit.tellCrew(server, current, current.transit().raid().disable(index).disarmed()
                                ? "Both cannons are silent. The pirates are falling back." : "One pirate cannon has gone silent.");
                    }
                } catch (IOException storage) {
                    setHealth(1);
                    LOGGER.warn("Could not save disabled Journey cannon", storage);
                    return;
                }
            }
            super.onDeath(source);
        }
    }
}
