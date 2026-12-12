package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaBounds;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.random.RandomGenerator;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.decoration.DisplayEntity.BlockDisplayEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.storage.WriteView;
import net.minecraft.util.math.AffineTransformation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.joml.Matrix4f;
import org.slf4j.LoggerFactory;

/** A visible rock with a bounded blast on the live transit hull. */
final class StormDebris {
    private static final int FLIGHT_TICKS = 60;
    private static final int BLAST_BLOCKS = 3;
    private static final Map<MinecraftServer, Rock> FLIGHTS = new IdentityHashMap<>();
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
            out.writeUTF(side.getId());
            out.writeBoolean(claimed);
        }

        static Impact read(DataInputStream in) throws IOException {
            long at = in.readLong();
            BlockPos pos = BlockPos.fromLong(in.readLong());
            Direction side = Direction.byId(in.readUTF());
            if (side == null) throw new IOException("Invalid Journey debris approach.");
            return new Impact(at, pos, side, in.readBoolean());
        }
    }

    private record Face(BlockPos pos, Direction side) {}

    static Impact plan(MinecraftServer server, RouteDanger.Incident incident, AreaBounds bounds, long start, RandomGenerator random) {
        if (incident != RouteDanger.Incident.SEVERE_STORM) return null;
        var world = VesselInspection.loadedWorld(server, bounds);
        var faces = new ArrayList<Face>();
        for (Direction side : Direction.Type.HORIZONTAL) {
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
                        faces.add(new Face(pos, side));
                        break;
                    }
                }
            }
        }
        if (faces.isEmpty()) return null;
        var face = faces.get(random.nextInt(faces.size()));
        return new Impact(start + random.nextInt(50, 76) * 20L, face.pos(), face.side(), false);
    }

    static void tick(MinecraftServer server, TransferJournal journal, TransferJournal.Prepared passage, long now) throws IOException {
        var impact = passage.transit().debris();
        if (impact == null || impact.claimed() || now >= passage.transit().readyAt()) {
            clear(server);
            return;
        }
        if (now < impact.launchAt()) return;
        var bounds = passage.landingAfter().bounds();
        var world = VesselInspection.loadedWorld(server, bounds);
        var position = position(bounds, impact, now);
        var hit = firstContact(world, bounds, impact, now, position);
        if (hit != null || now >= impact.impactAt()) {
            // Claim before any mutations, just like a scheduled lightning strike.
            journal.claimDebris(passage.id(), now);
            clear(server);
            if (hit != null && now <= impact.impactAt()) blast(world, bounds, hit, passage);
            return;
        }
        var rock = FLIGHTS.get(server);
        if (rock == null || rock.isRemoved()) {
            rock = new Rock(world);
            rock.setPosition(position);
            if (!world.spawnEntity(rock)) return;
            FLIGHTS.put(server, rock);
            if (now - impact.launchAt() < 5) {
                JourneyTransit.tellCrew(server, passage, "Windblown debris is headed for the ship!");
            }
        }
        rock.setPosition(position);
    }

    static void clear(MinecraftServer server) {
        var rock = FLIGHTS.remove(server);
        if (rock != null) rock.discard();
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
        double progress = Math.clamp((double) (now - impact.launchAt()) / FLIGHT_TICKS, 0, 1);
        return Vec3d.ofCenter(target.offset(side, alongHull + 12)).lerp(Vec3d.ofCenter(target), progress);
    }

    static boolean contains(AreaBounds bounds, BlockPos pos) {
        return bounds.min().x() <= pos.getX() && pos.getX() <= bounds.max().x()
                && bounds.min().y() <= pos.getY() && pos.getY() <= bounds.max().y()
                && bounds.min().z() <= pos.getZ() && pos.getZ() <= bounds.max().z();
    }

    private static BlockPos firstContact(ServerWorld world, AreaBounds bounds, Impact impact, long now, Vec3d position) {
        BlockPos previous = BlockPos.ofFloored(position(bounds, impact, now - 1));
        BlockPos current = BlockPos.ofFloored(position);
        Direction heading = impact.side().getOpposite();
        int traversed = previous.getManhattanDistance(current);
        for (int step = 0; step <= traversed; step++) {
            var pos = previous.offset(heading, step);
            if (contains(bounds, pos) && !world.getBlockState(pos).getCollisionShape(world, pos).isEmpty()) return pos;
        }
        return null;
    }

    private static void blast(ServerWorld world, AreaBounds bounds, BlockPos hit, TransferJournal.Prepared passage) {
        Vec3d center = Vec3d.ofCenter(hit);
        // Use the native blast and apply terrain damage explicitly within the vessel footprint.
        world.createExplosion(null, center.x, center.y, center.z, 1.5F, World.ExplosionSourceType.NONE);
        int broken = breakHullBlock(world, bounds, hit) ? 1 : 0;
        for (Direction side : Direction.values()) {
            if (broken == BLAST_BLOCKS) break;
            if (breakHullBlock(world, bounds, hit.offset(side))) broken++;
        }
        LOGGER.info("Journey passage {} debris impact at {} broke {} hull blocks", passage.id(), hit.toShortString(), broken);
    }

    private static boolean breakHullBlock(ServerWorld world, AreaBounds bounds, BlockPos pos) {
        if (!contains(bounds, pos)) return false;
        var state = world.getBlockState(pos);
        if (state.isAir() || state.isOf(Blocks.CARTOGRAPHY_TABLE)) return false;
        // Suppress vanilla container scattering as well as block drops. Cargo in the blast is lost.
        return world.setBlockState(pos, Blocks.AIR.getDefaultState(),
                Block.NOTIFY_ALL | Block.SKIP_DROPS | Block.SKIP_BLOCK_ENTITY_REPLACED_CALLBACK);
    }

    private static final class Rock extends BlockDisplayEntity {
        private Rock(ServerWorld world) {
            super(EntityType.BLOCK_DISPLAY, world);
            setBlockState(Blocks.TUFF.getDefaultState());
            setDisplayWidth(2);
            setDisplayHeight(2);
            setTeleportDuration(2);
            setTransformation(new AffineTransformation(new Matrix4f()
                    .rotateZ(0.35F).rotateY(0.5F).translate(-0.45F, -0.45F, -0.45F).scale(0.9F)));
        }

        @Override public boolean saveSelfData(WriteView view) { return false; }
    }
}
