package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaBounds;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.random.RandomGenerator;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnReason;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;
import org.slf4j.LoggerFactory;

/** Schedules lightning over travelers and runs the storm around the live vessel. */
final class StormLightning {
    private static final org.slf4j.Logger LOGGER = LoggerFactory.getLogger("chronicle_journey");

    private StormLightning() {}

    // A missing traveler preserves a pending strike from the older, random-target schedule.
    record Strike(long at, UUID traveler) {}

    static List<Strike> schedule(RouteDanger.Incident storm, long start, List<PassengerManifest.Traveler> travelers,
                                 RandomGenerator random) {
        if (!storm.storm()) return List.of();
        var targets = new ArrayList<UUID>();
        for (var traveler : travelers) {
            if (random.nextInt(100) < storm.travelerStrikePercent) targets.add(traveler.id());
        }
        int count = targets.size();
        if (count == 0) return List.of();
        // Space strikes through the storm, with time for the weather to build and for the crew to recover.
        int window = (storm.durationTicks - 32 * 20) / count;
        int jitter = Math.min(window / 2, window - 20);
        var strikes = new ArrayList<Strike>(count);
        for (int i = 0; i < count; i++) {
            long at = start + 12 * 20L + (long) i * window + random.nextInt(jitter + 1);
            strikes.add(new Strike(at, targets.remove(random.nextInt(targets.size()))));
        }
        return List.copyOf(strikes);
    }

    static void tick(MinecraftServer server, TransferJournal journal, TransferJournal.Prepared passage,
                     long now, RandomGenerator random) throws IOException {
        var transit = passage.transit();
        var strike = transit.nextStrike();
        boolean deckDue = strike != null && now >= strike.at();
        var incident = passage.incident();
        long elapsed = now - (transit.readyAt() - incident.durationTicks);
        boolean skyDue = skyStrikeDue(incident, elapsed, passage.id().getLeastSignificantBits());
        if (!deckDue && !skyDue) return;
        var bounds = passage.landingAfter().bounds();
        var world = VesselInspection.loadedWorld(server, bounds);
        if (deckDue) {
            // Claim before spawning. A crash can skip this bolt but cannot repeat its damage.
            journal.claimStrike(passage.id(), strike, now);
            if (now - strike.at() < 20 && world.isThundering()) {
                BlockPos target = strike.traveler() != null
                        ? deckTarget(server.getPlayerManager().getPlayer(strike.traveler()), world, bounds)
                        : legacyTarget(server, world, passage, bounds, random);
                if (target != null && spawn(world, target, false)) {
                    LOGGER.info("Journey passage {} lightning strike at {}", passage.id(), target.toShortString());
                }
            }
        }
        if (skyDue && world.isThundering() && !world.getPlayers().isEmpty()) {
            var target = skyTarget(world, bounds, random);
            if (target != null && spawn(world, target, true)) {
                LOGGER.debug("Journey passage {} sky lightning at {}", passage.id(), target.toShortString());
            }
        }
    }

    static boolean skyStrikeDue(RouteDanger.Incident storm, long elapsed, long seed) {
        if (!storm.storm() || elapsed < 8 * 20 || elapsed >= storm.durationTicks - 12 * 20) return false;
        long seconds = elapsed / 20 - 8;
        int interval = storm.skyStrikeIntervalSeconds;
        long slot = seconds / interval;
        // Decouple the cadence from player count. The same storm clock keeps its slots across restarts.
        int offset = new SplittableRandom(seed ^ slot).nextInt(interval / 2);
        return seconds % interval == offset;
    }

    private static BlockPos deckTarget(ServerPlayerEntity player, ServerWorld world, AreaBounds bounds) {
        if (player == null || !player.isAlive() || player.isSpectator() || player.getEntityWorld() != world
                || CrewBoarding.onlinePosition(true, VesselInspection.box(bounds), player.getBoundingBox(), true)
                != CrewBoarding.Position.ABOARD) return null;
        var surface = world.getTopPosition(Heightmap.Type.MOTION_BLOCKING, player.getBlockPos());
        return surface.getY() >= bounds.min().y() && surface.getY() <= bounds.max().y() + 1
                && world.hasRain(surface) ? surface : null;
    }

    private static BlockPos legacyTarget(MinecraftServer server, ServerWorld world, TransferJournal.Prepared passage,
                                          AreaBounds bounds, RandomGenerator random) {
        var candidates = new ArrayList<BlockPos>();
        for (var traveler : passage.passengers().travelers()) {
            var target = deckTarget(server.getPlayerManager().getPlayer(traveler.id()), world, bounds);
            if (target != null) candidates.add(target);
        }
        return candidates.isEmpty() ? null : candidates.get(random.nextInt(candidates.size()));
    }

    private static BlockPos skyTarget(ServerWorld world, AreaBounds bounds, RandomGenerator random) {
        for (int attempt = 0; attempt < 4; attempt++) {
            int margin = random.nextInt(8, 21);
            int side = random.nextInt(4);
            int x = switch (side) {
                case 0 -> bounds.min().x() - margin;
                case 1 -> bounds.max().x() + margin;
                default -> random.nextInt(bounds.min().x(), bounds.max().x() + 1);
            };
            int z = switch (side) {
                case 2 -> bounds.min().z() - margin;
                case 3 -> bounds.max().z() + margin;
                default -> random.nextInt(bounds.min().z(), bounds.max().z() + 1);
            };
            var target = new BlockPos(x, bounds.min().y() + random.nextInt(-12, 5), z);
            if (world.getWorldBorder().contains(target) && world.getChunkManager().isChunkLoaded(x >> 4, z >> 4)
                    && world.getTopPosition(Heightmap.Type.MOTION_BLOCKING, target).getY() <= target.getY()
                    && world.isAir(target)) return target;
        }
        return null;
    }

    private static boolean spawn(ServerWorld world, BlockPos target, boolean cosmetic) {
        var bolt = EntityType.LIGHTNING_BOLT.create(world, SpawnReason.EVENT);
        if (bolt == null) return false;
        bolt.setCosmetic(cosmetic);
        bolt.refreshPositionAfterTeleport(Vec3d.ofBottomCenter(target));
        return world.spawnEntity(bolt);
    }
}
