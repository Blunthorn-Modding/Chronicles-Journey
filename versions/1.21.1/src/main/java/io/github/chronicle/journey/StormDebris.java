package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaBounds;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.decoration.DisplayEntity.BlockDisplayEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.AffineTransformation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.BlockView;
import net.minecraft.world.World;
import org.joml.Matrix4f;
import org.slf4j.LoggerFactory;

/** A visible rock with a bounded blast on the live transit hull. */
final class StormDebris {
    private static final int FLIGHT_TICKS = 60;
    private static final int BLAST_BLOCKS = 3;
    private static final int BLOCKS_PER_ROCK = 40;
    static final int MAX_IMPACTS = countForBlocks(VesselInspection.MAX_CELLS);
    private static final Map<MinecraftServer, Map<Integer, Rock>> FLIGHTS = new IdentityHashMap<>();
    private static final org.slf4j.Logger LOGGER = LoggerFactory.getLogger("chronicle_journey");

    private StormDebris() {}

    record Impact(long impactAt, BlockPos target, Direction side, boolean claimed) {
        Impact {
            if (impactAt < FLIGHT_TICKS || !side.getAxis().isHorizontal()) {
                throw new IllegalArgumentException("Invalid Journey debris trajectory.");
            }
            target = target.toImmutable();
        }

        long launchAt() { return impactAt - FLIGHT_TICKS; }
        Impact claim() { return new Impact(impactAt, target, side, true); }

        void write(DataOutputStream out) throws IOException {
            out.writeLong(impactAt);
            out.writeLong(target.asLong());
            out.writeUTF(side.getName());
            out.writeBoolean(claimed);
        }

        static Impact read(DataInputStream in) throws IOException {
            long at = in.readLong();
            BlockPos pos = BlockPos.fromLong(in.readLong());
            Direction side = Direction.byName(in.readUTF());
            if (side == null) throw new IOException("Invalid Journey debris approach.");
            return new Impact(at, pos, side, in.readBoolean());
        }
    }

    static int countForBlocks(int blocks) {
        return blocks == 0 ? 0 : Math.max(1, (blocks + BLOCKS_PER_ROCK / 2) / BLOCKS_PER_ROCK);
    }

    static List<Impact> plan(MinecraftServer server, RouteDanger.Incident incident, AreaBounds bounds, long start, RandomGenerator random) {
        if (incident != RouteDanger.Incident.SEVERE_STORM) return List.of();
        var world = VesselInspection.loadedWorld(server, bounds);
        int blocks = 0;
        for (var position : BlockPos.iterate(VesselInspection.position(bounds.min()), VesselInspection.position(bounds.max()))) {
            if (!world.getBlockState(position).isAir()) blocks++;
        }
        var faces = new LinkedHashMap<BlockPos, List<Direction>>();
        for (Direction side : Direction.Type.HORIZONTAL) {
            for (var pos : exposed(world, bounds, side)) faces.computeIfAbsent(pos, ignored -> new ArrayList<>()).add(side);
        }
        var targets = new ArrayList<>(faces.keySet());
        int count = Math.min(countForBlocks(blocks), targets.size());
        var impacts = new ArrayList<Impact>(count);
        for (int i = 0; i < count; i++) {
            var target = targets.remove(random.nextInt(targets.size()));
            var sides = faces.get(target);
            impacts.add(new Impact(impactAt(start, i, count, random), target, sides.get(random.nextInt(sides.size())), false));
        }
        return List.copyOf(impacts);
    }

    static List<Impact> cannonPlan(MinecraftServer server, AreaBounds bounds, PirateRaid.State raid, long start, RandomGenerator random) {
        Direction side = raid.side();
        var targets = exposed(VesselInspection.loadedWorld(server, bounds), bounds, side);
        if (targets.isEmpty() || raid.cannons() == 0) return List.of();
        var shots = new ArrayList<Impact>();
        int count = raid.template() == null ? 6 : raid.cannons() * 3;
        int first = Math.min(18, raid.seconds() / 5);
        int interval = (raid.seconds() - first - 4) * 20 / count;
        if (raid.template() == null) interval = interval / 20 * 20;
        for (int i = 0; i < count; i++) {
            var muzzle = PirateDeck.muzzle(bounds, raid, i % raid.cannons());
            var candidates = targets.stream().sorted(java.util.Comparator.comparingInt(pos -> pos.getManhattanDistance(muzzle))).limit(5).toList();
            shots.add(new Impact(start + first * 20L + i * interval, candidates.get(random.nextInt(candidates.size())), side, false));
        }
        return List.copyOf(shots);
    }

    private static List<BlockPos> exposed(ServerWorld world, AreaBounds bounds, Direction side) {
        var faces = new ArrayList<BlockPos>();
        boolean alongX = side.getAxis() == Direction.Axis.X;
        int depth = alongX ? bounds.sizeX() : bounds.sizeZ();
        int width = alongX ? bounds.sizeZ() : bounds.sizeX();
        for (int y = bounds.min().y(); y <= bounds.max().y(); y++) {
            for (int across = 0; across < width; across++) {
                int x = alongX ? (side == Direction.WEST ? bounds.min().x() : bounds.max().x()) : bounds.min().x() + across;
                int z = alongX ? bounds.min().z() + across : (side == Direction.NORTH ? bounds.min().z() : bounds.max().z());
                var edge = new BlockPos(x, y, z);
                for (int distance = 0; distance < depth; distance++) {
                    var pos = edge.offset(side.getOpposite(), distance);
                    if (world.getBlockState(pos).getCollisionShape(world, pos).isEmpty()) continue;
                    faces.add(pos);
                    break;
                }
            }
        }
        return faces;
    }

    static long impactAt(long start, int index, int count, RandomGenerator random) {
        if (count == 1) return start + random.nextInt(50, 76) * 20L;
        int slot = (130 - 24) * 20 / count;
        return start + 24 * 20L + (long) index * slot + random.nextInt(slot);
    }

    static void tick(MinecraftServer server, TransferJournal journal, TransferJournal.Prepared passage, long now) throws IOException {
        var transit = passage.transit();
        if (transit.debris().isEmpty() || now >= transit.readyAt()) {
            clear(server);
            return;
        }
        var bounds = passage.landingAfter().bounds();
        ServerWorld world = null;
        boolean cannon = transit.raid() != null;
        for (int i = 0; i < transit.debris().size(); i++) {
            var impact = transit.debris().get(i);
            if (now < impact.launchAt()) break;
            if (impact.claimed()) continue;
            var flights = FLIGHTS.get(server);
            if (cannon && !transit.raid().armed(i % transit.raid().cannons()) && (flights == null || !flights.containsKey(i))) continue;
            if (world == null) world = VesselInspection.loadedWorld(server, bounds);
            fly(server, journal, passage, world, bounds, i, impact, now, cannon);
        }
    }

    private static void fly(MinecraftServer server, TransferJournal journal, TransferJournal.Prepared passage,
                            ServerWorld world, AreaBounds bounds, int index, Impact impact, long now, boolean cannon) throws IOException {
        var raid = passage.transit().raid();
        var muzzle = cannon ? Vec3d.ofCenter(PirateDeck.muzzle(bounds, raid, index % raid.cannons())) : null;
        var position = muzzle == null ? position(bounds, impact, now) : position(muzzle, impact, now);
        var previous = muzzle == null ? position(bounds, impact, now - 1) : position(muzzle, impact, now - 1);
        var hit = firstContact(world, bounds, previous, position);
        if (hit != null || now >= impact.impactAt()) {
            // Claim before any mutations, just like a scheduled lightning strike.
            journal.claimDebris(passage.id(), index, now);
            var flights = FLIGHTS.get(server);
            if (flights != null) {
                var landed = flights.remove(index);
                if (landed != null) landed.discard();
            }
            if (hit != null && now <= impact.impactAt()) blast(world, bounds, hit, passage, cannon);
            return;
        }
        var flights = FLIGHTS.computeIfAbsent(server, ignored -> new HashMap<>());
        var rock = flights.get(index);
        long age = now - impact.launchAt();
        if (rock == null || rock.isRemoved()) {
            rock = new Rock(world, cannon);
            rock.setPosition(position);
            rock.tumble(age);
            if (!world.spawnEntity(rock)) return;
            flights.put(index, rock);
            if (cannon && age < 5) {
                world.playSound(null, BlockPos.ofFloored(position), SoundEvents.ENTITY_FIREWORK_ROCKET_BLAST, SoundCategory.HOSTILE, 1.6F, 0.65F);
            } else if (index == 0 && age < 5) {
                JourneyTransit.tellCrew(server, passage, "Windblown debris is headed for the ship!");
            }
        }
        rock.setPosition(position);
        if (age % Rock.TRANSFORM_INTERVAL == 0) rock.tumble(age);
    }

    static void clear(MinecraftServer server) {
        var flights = FLIGHTS.remove(server);
        if (flights != null) flights.values().forEach(Rock::discard);
    }

    static Vec3d position(AreaBounds bounds, Impact impact, long now) {
        var target = impact.target();
        var side = impact.side();
        int alongHull = switch (side) {
            case NORTH -> target.getZ() - bounds.min().z();
            case SOUTH -> bounds.max().z() - target.getZ();
            case WEST -> target.getX() - bounds.min().x();
            case EAST -> bounds.max().x() - target.getX();
            default -> throw new IllegalArgumentException("A debris approach must be horizontal.");
        };
        return position(Vec3d.ofCenter(target.offset(side, alongHull + 12)), impact, now);
    }

    private static Vec3d position(Vec3d start, Impact impact, long now) {
        double progress = Math.clamp((double) (now - impact.launchAt()) / FLIGHT_TICKS, 0, 1);
        return start.lerp(Vec3d.ofCenter(impact.target()), progress);
    }

    static boolean contains(AreaBounds bounds, BlockPos pos) {
        return bounds.min().x() <= pos.getX() && pos.getX() <= bounds.max().x()
                && bounds.min().y() <= pos.getY() && pos.getY() <= bounds.max().y()
                && bounds.min().z() <= pos.getZ() && pos.getZ() <= bounds.max().z();
    }

    private static BlockPos firstContact(ServerWorld world, AreaBounds bounds, Vec3d previous, Vec3d position) {
        return BlockView.raycast(previous, position, bounds, (hull, pos) -> contains(hull, pos)
                && !world.getBlockState(pos).getCollisionShape(world, pos).isEmpty() ? pos.toImmutable() : null, ignored -> null);
    }

    private static void blast(ServerWorld world, AreaBounds bounds, BlockPos hit, TransferJournal.Prepared passage, boolean cannon) {
        Vec3d center = Vec3d.ofCenter(hit);
        // Use the native blast and apply terrain damage explicitly within the vessel footprint.
        world.createExplosion(null, center.x, center.y, center.z, 1.5F, World.ExplosionSourceType.NONE);
        int broken = breakHullBlock(world, bounds, hit) ? 1 : 0;
        for (Direction side : Direction.values()) {
            if (broken == BLAST_BLOCKS) break;
            if (breakHullBlock(world, bounds, hit.offset(side))) broken++;
        }
        LOGGER.info("Journey passage {} {} impact at {} broke {} hull blocks", passage.id(), cannon ? "cannon" : "debris", hit.toShortString(), broken);
    }

    private static boolean breakHullBlock(ServerWorld world, AreaBounds bounds, BlockPos pos) {
        if (!contains(bounds, pos)) return false;
        var state = world.getBlockState(pos);
        if (state.isAir() || state.isOf(Blocks.CARTOGRAPHY_TABLE)) return false;
        // Remove the inventory before 1.21.1 invokes the old replacement callback. Cargo in the blast is lost.
        world.removeBlockEntity(pos);
        return world.setBlockState(pos, Blocks.AIR.getDefaultState(),
                Block.NOTIFY_ALL | Block.SKIP_DROPS);
    }

    private static final class Rock extends BlockDisplayEntity {
        private static final int TRANSFORM_INTERVAL = 3;

        private Rock(ServerWorld world, boolean cannon) {
            super(EntityType.BLOCK_DISPLAY, world);
            ((io.github.chronicle.journey.mixin.BlockDisplayEntityAccess)(Object) this).journey$setBlockState(
                    (cannon ? Blocks.BLACK_CONCRETE : Blocks.TUFF).getDefaultState());
            var display = (io.github.chronicle.journey.mixin.DisplayEntityAccess)(Object) this;
            display.journey$setDisplayWidth(2);
            display.journey$setDisplayHeight(2);
            display.journey$setTeleportDuration(2);
            display.journey$setInterpolationDuration(TRANSFORM_INTERVAL);
        }

        private void tumble(long age) {
            var display = (io.github.chronicle.journey.mixin.DisplayEntityAccess)(Object) this;
            display.journey$setStartInterpolation(0);
            display.journey$setTransformation(new AffineTransformation(new Matrix4f()
                    .rotateY(0.5F + age * 0.13F).rotateX(age * 0.083F).rotateZ(0.35F + age * 0.046F)
                    .scale(0.55F).translate(-0.5F, -0.5F, -0.5F)));
        }

        @Override public boolean saveSelfNbt(NbtCompound nbt) { return false; }
    }
}
