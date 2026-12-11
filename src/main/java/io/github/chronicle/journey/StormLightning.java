package io.github.chronicle.journey;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.random.RandomGenerator;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnReason;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;
import org.slf4j.LoggerFactory;

/** Schedules normal lightning entities against the live transit vessel. */
final class StormLightning {
    static final int MAX_STRIKES = 5;
    private static final org.slf4j.Logger LOGGER = LoggerFactory.getLogger("chronicle_journey");

    private StormLightning() {}

    static List<Long> schedule(RouteDanger.Incident storm, long start, RandomGenerator random) {
        if (storm.durationTicks == 0) return List.of();
        int count = 1;
        while (count < MAX_STRIKES && random.nextInt(100) < storm.extraStrikePercent) count++;
        // Leave time for vanilla weather to build and for the crew to deal with the last strike.
        int window = (storm.durationTicks - 32 * 20) / count;
        var strikes = new ArrayList<Long>(count);
        for (int i = 0; i < count; i++) {
            strikes.add(start + 12 * 20L + (long) i * window + random.nextInt(window - 5 * 20 + 1));
        }
        return List.copyOf(strikes);
    }

    static void strikeIfDue(MinecraftServer server, TransferJournal journal, TransferJournal.Prepared passage,
                            long now, RandomGenerator random) throws IOException {
        var transit = passage.transit();
        long due = transit.nextStrikeAt();
        if (now < due) return;
        var bounds = passage.landingAfter().bounds();
        var world = VesselInspection.loadedWorld(server, bounds);
        var hull = VesselInspection.box(bounds);
        var candidates = new ArrayList<BlockPos>();
        if (now - due < 20 && world.isThundering()) {
            for (var traveler : passage.passengers().travelers()) {
                var player = server.getPlayerManager().getPlayer(traveler.id());
                if (player == null || !player.isAlive() || player.isSpectator() || player.getEntityWorld() != world
                        || CrewBoarding.onlinePosition(true, hull, player.getBoundingBox(), true) != CrewBoarding.Position.ABOARD) continue;
                // Vanilla lightning hits the sky-facing deck or roof over the selected traveler.
                var surface = world.getTopPosition(Heightmap.Type.MOTION_BLOCKING, player.getBlockPos());
                if (surface.getY() >= bounds.min().y() && surface.getY() <= bounds.max().y() + 1
                        && world.hasRain(surface)) candidates.add(surface);
            }
        }
        // Claim before spawning. A crash can skip this bolt but cannot repeat its damage.
        journal.claimStrike(passage.id(), due, now);
        if (candidates.isEmpty()) return;
        var target = candidates.get(random.nextInt(candidates.size()));
        var bolt = EntityType.LIGHTNING_BOLT.create(world, SpawnReason.EVENT);
        if (bolt == null) return;
        bolt.refreshPositionAfterTeleport(Vec3d.ofBottomCenter(target));
        if (world.spawnEntity(bolt)) {
            LOGGER.info("Journey passage {} lightning strike at {}", passage.id(), target.toShortString());
        }
    }
}
