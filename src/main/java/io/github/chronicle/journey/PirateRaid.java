package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaBounds;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.boss.BossBar;
import net.minecraft.entity.boss.ServerBossBar;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.mob.PillagerEntity;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.storage.WriteView;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import org.slf4j.LoggerFactory;

/** A durably built, temporary boarding stop in the transit dimension. */
final class PirateRaid {
    static final int GUNNERS = 2;
    private static final Map<MinecraftServer, RaidRuntime> RUNTIME = new IdentityHashMap<>();
    private static final org.slf4j.Logger LOGGER = LoggerFactory.getLogger("chronicle_journey");
    private static final int REMOVE = Block.NOTIFY_ALL | Block.SKIP_DROPS | Block.SKIP_BLOCK_ENTITY_REPLACED_CALLBACK;

    private PirateRaid() {}

    enum Phase { LEGACY, BUILD, OPEN, RETURN, SKIPPED }

    record State(Direction side, int disabled, BlockPos berth, int seconds, Phase phase, boolean legacyGangway) {
        State {
            if (!side.getAxis().isHorizontal() || disabled < 0 || disabled >= 1 << GUNNERS
                    || (phase == Phase.LEGACY) != (berth == null)
                    || seconds < RouteDanger.MIN_RAID_SECONDS || seconds > RouteDanger.MAX_RAID_SECONDS) {
                throw new IllegalArgumentException("Invalid Journey pirate crew.");
            }
            if (berth != null) berth = berth.toImmutable();
        }

        State(Direction side, int disabled) { this(side, disabled, null, 110, Phase.LEGACY, false); }
        State(Direction side, int disabled, BlockPos berth, int seconds, Phase phase) { this(side, disabled, berth, seconds, phase, false); }
        boolean boardable() { return berth != null; }
        boolean armed(int gunner) { return gunner >= 0 && gunner < GUNNERS && (disabled & (1 << gunner)) == 0; }
        boolean disarmed() { return disabled == (1 << GUNNERS) - 1; }
        State disable(int gunner) { return new State(side, disabled | (1 << gunner), berth, seconds, phase, legacyGangway); }
        State at(Phase next) { return new State(side, disabled, berth, seconds, next, legacyGangway); }

        void write(DataOutputStream out) throws IOException {
            out.writeUTF(side.getId());
            out.writeByte(disabled);
            out.writeBoolean(boardable());
            if (boardable()) {
                out.writeLong(berth.asLong());
                out.writeShort(seconds);
                out.writeUTF(phase.name());
                out.writeBoolean(legacyGangway);
            }
        }

        static State read(DataInputStream in, int schema) throws IOException {
            Direction side = Direction.byId(in.readUTF());
            if (side == null) throw new IOException("Invalid Journey pirate approach.");
            int disabled = in.readUnsignedByte();
            return schema >= 14 && in.readBoolean()
                    ? new State(side, disabled, BlockPos.fromLong(in.readLong()), in.readUnsignedShort(), Phase.valueOf(in.readUTF()),
                    schema == 14 || in.readBoolean())
                    : new State(side, disabled);
        }
    }

    static boolean onEdge(AreaBounds hull, BlockPos pos, Direction side) {
        if (!StormDebris.contains(hull, pos)) return false;
        return switch (side) {
            case EAST -> pos.getX() == hull.max().x();
            case WEST -> pos.getX() == hull.min().x();
            case NORTH -> pos.getZ() == hull.min().z();
            case SOUTH -> pos.getZ() == hull.max().z();
            default -> false;
        };
    }

    static State plan(MinecraftServer server, AreaBounds bounds, int seconds) {
        var world = VesselInspection.loadedWorld(server, bounds);
        for (Direction side : List.of(Direction.EAST, Direction.SOUTH, Direction.WEST, Direction.NORTH)) {
            var candidates = new ArrayList<BlockPos>();
            for (var pos : BlockPos.iterate(VesselInspection.position(bounds.min()), VesselInspection.position(bounds.max()))) {
                if (pos.getY() > bounds.max().y() - 2 || !onEdge(bounds, pos, side)) continue;
                if (world.getBlockState(pos).isSideSolidFullSquare(world, pos, Direction.UP)
                        && world.getBlockState(pos.up()).getCollisionShape(world, pos.up()).isEmpty()
                        && world.getBlockState(pos.up(2)).getCollisionShape(world, pos.up(2)).isEmpty()) candidates.add(pos.toImmutable());
            }
            var center = VesselInspection.box(bounds).getCenter();
            candidates.sort(Comparator.comparingDouble(pos -> Vec3d.ofCenter(pos).squaredDistanceTo(center)));
            var fallback = BlockPos.ofFloored(center.x, bounds.min().y(), center.z);
            candidates.add(switch (side) {
                case EAST -> new BlockPos(bounds.max().x(), fallback.getY(), fallback.getZ());
                case WEST -> new BlockPos(bounds.min().x(), fallback.getY(), fallback.getZ());
                case SOUTH -> new BlockPos(fallback.getX(), fallback.getY(), bounds.max().z());
                case NORTH -> new BlockPos(fallback.getX(), fallback.getY(), bounds.min().z());
                default -> throw new IllegalStateException("A pirate approach must be horizontal.");
            });
            for (var pos : candidates) {
                var raid = new State(side, 0, pos, seconds, Phase.BUILD);
                if (areaAvailable(world, PirateDeck.blocks(bounds, raid), false)) return raid;
            }
        }
        return null;
    }

    private static boolean areaAvailable(ServerWorld world, Map<BlockPos, BlockState> build, boolean recovering) {
        var box = PirateDeck.bounds(build);
        for (var pos : BlockPos.iterate(BlockPos.ofFloored(box.minX, box.minY, box.minZ),
                BlockPos.ofFloored(box.maxX - 1, box.maxY - 1, box.maxZ - 1))) {
            if (!world.isInBuildLimit(pos) || !world.getWorldBorder().contains(pos)
                    || !world.getChunkManager().isChunkLoaded(pos.getX() >> 4, pos.getZ() >> 4)) return false;
            var live = world.getBlockState(pos);
            if (!live.isAir() && (!recovering || !live.equals(build.get(pos)))) return false;
        }
        return true;
    }

    static void tick(MinecraftServer server, TransferJournal journal, TransferJournal.Prepared passage, long now) throws IOException {
        var raid = passage.transit().raid();
        if (!raid.boardable()) return;
        var hull = passage.landingAfter().bounds();
        var world = VesselInspection.loadedWorld(server, hull);
        var runtime = RUNTIME.computeIfAbsent(server, ignored -> new RaidRuntime());
        if (raid.phase() == Phase.SKIPPED) {
            updateBar(server, passage, runtime, now);
            return;
        }
        if (now >= passage.transit().readyAt() || raid.phase() == Phase.RETURN) {
            if (!runtime.lootClosed) {
                closeLoot(world, journal, passage);
                runtime.lootClosed = true;
            }
            updateBar(server, passage, runtime, now);
            return;
        }
        if (raid.phase() == Phase.BUILD) {
            var build = PirateDeck.blocks(hull, raid);
            if (!areaAvailable(world, build, true)) {
                journal.raidPhase(passage.id(), Phase.BUILD, Phase.SKIPPED);
                JourneyTransit.tellCrew(server, passage, "The raider cannot get alongside. Use the navigation table to continue.");
                return;
            }
            try {
                assemble(world, passage, build);
                world.save(null, true, false);
                journal.raidPhase(passage.id(), Phase.BUILD, Phase.OPEN);
            } catch (IOException | IllegalStateException failure) {
                clearLootAndCrew(world, passage);
                throw failure;
            }
            passage = journal.current();
        }
        if (!runtime.gunnersSpawned && !world.getPlayers().isEmpty()) {
            showGunners(world, journal, passage, runtime);
        }
        if (server.getTicks() % 10 == 0) alertGuards(world, passage, runtime);
        updateBar(server, passage, runtime, now);
    }

    private static void assemble(ServerWorld world, TransferJournal.Prepared passage, Map<BlockPos, BlockState> build) {
        var hull = passage.landingAfter().bounds();
        var raid = passage.transit().raid();
        build.forEach((pos, state) -> world.setBlockState(pos, state, Block.NOTIFY_ALL));
        var loot = world.getBlockEntity(PirateDeck.loot(hull, raid));
        if (!(loot instanceof Inventory inventory)) throw new IllegalStateException("The pirate supply barrel could not be placed.");
        inventory.clear();
        inventory.setStack(0, new ItemStack(Items.BREAD, 12));
        inventory.setStack(1, new ItemStack(Items.COAL, 16));
        inventory.setStack(2, new ItemStack(Items.IRON_INGOT, 6));
        inventory.setStack(3, new ItemStack(Items.EMERALD, 3));
        inventory.markDirty();
        var area = PirateDeck.bounds(build);
        world.getOtherEntities(null, area, actor -> actor.getCommandTags().contains(tag(passage.id()))).forEach(Entity::discard);
        var anchor = PirateDeck.anchor(hull, raid);
        for (var station : PirateDeck.guardStations(hull, raid)) {
            var guard = EntityType.VINDICATOR.create(world, SpawnReason.EVENT);
            if (guard == null) throw new IllegalStateException("A pirate guard could not be created.");
            guard.refreshPositionAfterTeleport(Vec3d.ofBottomCenter(station));
            guard.initialize(world, world.getLocalDifficulty(station), SpawnReason.EVENT, null);
            guard.equipStack(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_AXE));
            guard.setPersistent();
            guard.setPositionTarget(anchor, 7);
            guard.addCommandTag(tag(passage.id()));
            if (!world.spawnEntity(guard)) throw new IllegalStateException("A pirate guard could not be placed.");
        }
    }

    private static void alertGuards(ServerWorld world, TransferJournal.Prepared passage, RaidRuntime runtime) {
        if (runtime.deck == null) runtime.deck = PirateDeck.bounds(PirateDeck.blocks(passage.landingAfter().bounds(), passage.transit().raid()));
        var travelers = passage.passengers().travelerIds();
        var boarders = world.getPlayers(player -> player.isAlive() && !player.isCreative() && !player.isSpectator()
                && travelers.contains(player.getUuid()) && player.getBoundingBox().intersects(runtime.deck));
        var tag = tag(passage.id());
        for (var guard : world.getEntitiesByType(EntityType.VINDICATOR, actor -> actor.isAlive() && actor.getCommandTags().contains(tag))) {
            var previous = guard.getTarget();
            if (previous != null && boarders.contains(previous)) continue;
            var target = boarders.stream().min(Comparator.comparingDouble(guard::squaredDistanceTo)).orElse(null);
            if (target != previous) guard.setTarget(target);
        }
    }

    private static void showGunners(ServerWorld world, TransferJournal journal, TransferJournal.Prepared passage, RaidRuntime runtime) {
        var raid = passage.transit().raid();
        var anchor = PirateDeck.anchor(passage.landingAfter().bounds(), raid);
        for (int gunner = 0; gunner < GUNNERS; gunner++) {
            if (!raid.armed(gunner)) continue;
            var actor = new Gunner(world, journal, passage.id(), gunner);
            actor.refreshPositionAfterTeleport(Vec3d.ofBottomCenter(PirateDeck.local(anchor, raid.side(), 0, gunner == 0 ? -2 : 2, 1)));
            float yaw = raid.side().getOpposite().getPositiveHorizontalDegrees();
            actor.setYaw(yaw);
            actor.setHeadYaw(yaw);
            actor.setBodyYaw(yaw);
            if (!world.spawnEntity(actor)) {
                runtime.gunners.forEach(Entity::discard);
                runtime.gunners.clear();
                return;
            }
            runtime.gunners.add(actor);
        }
        runtime.gunnersSpawned = true;
    }

    private static void updateBar(MinecraftServer server, TransferJournal.Prepared passage, RaidRuntime runtime, long now) {
        long remaining = Math.max(0, passage.transit().readyAt() - now);
        long seconds = (remaining + 19) / 20;
        var phase = passage.transit().raid().phase();
        boolean closed = remaining == 0 || phase == Phase.RETURN || phase == Phase.SKIPPED;
        if (runtime.displayedSeconds != seconds || runtime.displayedClosed != closed) {
            long remainder = seconds % 60;
            String title = closed ? "Boarding closed. Return to your ship." : "Pirate boarding  " + (seconds / 60) + ":" + (remainder < 10 ? "0" : "") + remainder;
            runtime.bar.setName(Text.literal(title));
            runtime.bar.setPercent(closed ? 0 : (float) Math.min(1, seconds / (double) passage.transit().raid().seconds()));
            runtime.displayedSeconds = seconds;
            runtime.displayedClosed = closed;
        } else if (server.getTicks() % 20 != 0) {
            return;
        }
        var travelers = passage.passengers().travelerIds();
        for (var player : List.copyOf(runtime.bar.getPlayers())) {
            if (player.isRemoved() || !JourneyTransit.WORLD.equals(player.getEntityWorld().getRegistryKey().getValue().toString())) runtime.bar.removePlayer(player);
        }
        for (var id : travelers) {
            var player = server.getPlayerManager().getPlayer(id);
            if (player != null && JourneyTransit.WORLD.equals(player.getEntityWorld().getRegistryKey().getValue().toString())) runtime.bar.addPlayer(player);
        }
    }

    private static String tag(UUID passage) { return "journey_raid_" + passage; }

    private static void closeLoot(ServerWorld world, TransferJournal journal, TransferJournal.Prepared passage) throws IOException {
        var raid = passage.transit().raid();
        if (raid.phase() == Phase.BUILD) {
            journal.raidPhase(passage.id(), Phase.BUILD, Phase.SKIPPED);
            return;
        }
        if (raid.phase() == Phase.SKIPPED) return;
        if (raid.phase() != Phase.RETURN) {
            journal.raidPhase(passage.id(), raid.phase(), Phase.RETURN);
            JourneyTransit.tellCrew(world.getServer(), passage, "Boarding has ended. Return to your ship and continue at the navigation table.");
        }
        clearLootAndCrew(world, passage);
    }

    private static void clearLootAndCrew(ServerWorld world, TransferJournal.Prepared passage) {
        var loot = PirateDeck.loot(passage.landingAfter().bounds(), passage.transit().raid());
        if (world.getBlockState(loot).isOf(Blocks.BARREL)) world.setBlockState(loot, Blocks.AIR.getDefaultState(), REMOVE);
        var runtime = RUNTIME.get(world.getServer());
        if (runtime != null) runtime.gunners.forEach(Entity::discard);
        for (var actor : world.getEntitiesByType(EntityType.VINDICATOR, guard -> guard.getCommandTags().contains(tag(passage.id())))) {
            actor.discard();
        }
    }

    static void depart(ServerWorld world, TransferJournal journal, TransferJournal.Prepared passage) throws IOException {
        var raid = passage.transit().raid();
        if (raid == null || !raid.boardable()) return;
        if (raid.phase() == Phase.SKIPPED) {
            clear(world.getServer());
            return;
        }
        var build = PirateDeck.blocks(passage.landingAfter().bounds(), raid);
        var area = PirateDeck.bounds(build);
        if (world.getPlayers().stream().anyMatch(player -> !player.isSpectator() && player.getBoundingBox().intersects(area))) {
            throw new IllegalStateException("The pirate ship must be clear of players before continuing.");
        }
        for (var pos : build.keySet()) {
            if (!world.getChunkManager().isChunkLoaded(pos.getX() >> 4, pos.getZ() >> 4)) {
                throw new IllegalStateException("The pirate ship's boarding area is unloaded.");
            }
        }
        closeLoot(world, journal, passage);
        build.forEach((pos, state) -> {
            if (world.getBlockState(pos).isOf(state.getBlock())) world.setBlockState(pos, Blocks.AIR.getDefaultState(), REMOVE);
        });
        world.save(null, true, false);
        clear(world.getServer());
    }

    static void clear(MinecraftServer server) {
        var runtime = RUNTIME.remove(server);
        if (runtime != null) {
            runtime.bar.clearPlayers();
            runtime.gunners.forEach(Entity::discard);
        }
    }

    private static final class RaidRuntime {
        final ServerBossBar bar = new ServerBossBar(Text.literal("Pirate boarding"), BossBar.Color.RED, BossBar.Style.PROGRESS);
        final List<Gunner> gunners = new ArrayList<>();
        boolean gunnersSpawned;
        boolean lootClosed;
        boolean displayedClosed;
        long displayedSeconds = -1;
        Box deck;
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
            setPersistent();
            addCommandTag("journey_pirate_gunner");
            addCommandTag("journey_pirate_gunner_" + index);
        }

        @Override public void checkDespawn() {}
        @Override public boolean saveSelfData(WriteView view) { return false; }
        @Override protected boolean shouldDropLoot(ServerWorld world) { return false; }

        @Override public void onDeath(DamageSource source) {
            if (getEntityWorld() instanceof ServerWorld world) {
                long now = JourneyTransit.now(world.getServer());
                try {
                    var current = journal.current();
                    if (journal.transitActiveAt(now) && current.id().equals(passageId) && current.transit().raid().armed(index)) {
                        journal.disableGunner(passageId, index, now);
                        JourneyTransit.tellCrew(world.getServer(), current, current.transit().raid().disable(index).disarmed()
                                ? "Both cannons are silent. You can continue at the navigation table once everyone is back aboard."
                                : "One pirate cannon has gone silent.");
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
