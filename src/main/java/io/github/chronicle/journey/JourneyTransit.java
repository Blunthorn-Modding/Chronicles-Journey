package io.github.chronicle.journey;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.areas.AreaSnapshot;
import io.github.chronicle.core.authoring.BlockPosition;
import java.io.IOException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;

/** Runs the live encounter between two moves in the same journalled passenger passage. */
final class JourneyTransit {
    static final String WORLD = "journey:transit";
    private static final BlockPosition ANCHOR = new BlockPosition(0, 120, 0);
    private static final Map<MinecraftServer, String> BLOCKERS = new IdentityHashMap<>();

    private JourneyTransit() {}

    static AreaBounds placedAt(AreaBounds source, String dimension, BlockPosition min) {
        return new AreaBounds(source.regionId(), dimension, source.regionRevision(), min,
                new BlockPosition(Math.addExact(min.x(), source.sizeX() - 1), Math.addExact(min.y(), source.sizeY() - 1),
                        Math.addExact(min.z(), source.sizeZ() - 1)));
    }

    static AreaSnapshot emptyFootprint(MinecraftServer server, RouteDanger danger, VesselInspection.Result evidence) {
        if (danger == null || danger.chance() == 0) return null;
        var source = evidence.source().bounds();
        if (WORLD.equals(source.dimension()) || WORLD.equals(evidence.landingAfter().bounds().dimension())) {
            throw new IllegalStateException("Use campaign docks outside the dedicated Journey transit world.");
        }
        var transit = placedAt(source, WORLD, ANCHOR);
        VesselTransfer.requireUnbound(server, source, transit);
        return VesselInspection.emptyLanding(server, transit);
    }

    static VesselInspection.Result plan(MinecraftServer server, RouteDanger danger, VesselInspection.Result paid) {
        var empty = emptyFootprint(server, danger, paid);
        if (empty == null) return null;
        var after = VesselInspection.retarget(server, paid, empty);
        VesselTransfer.validateSupported(server, paid.source(), empty, after);
        return new VesselInspection.Result(paid.source(), empty, after, paid.blocks(), paid.blockEntities());
    }

    static long now(MinecraftServer server) { return server.getOverworld().getTime(); }

    static long duration(RouteDanger.Incident incident) {
        return switch (incident) {
            case THUNDERSTORM -> 20 * 20L;
            case ELECTRICAL_STORM -> 30 * 20L;
            case SEVERE_STORM -> 40 * 20L;
            case QUIET -> throw new IllegalArgumentException("Quiet crossings have no transit encounter.");
        };
    }

    static String status(MinecraftServer server, TransferJournal.Prepared passage) {
        String blocker = BLOCKERS.get(server);
        if (blocker != null) return "Underway. " + blocker;
        long remaining = passage.transit().readyAt() - now(server);
        return remaining <= 0 ? "Underway. Return to a clear standing position on deck to finish the passage."
                : "Underway. Storm clearing in about " + ((remaining + 19) / 20) + " seconds.";
    }

    static TransferJournal.Prepared finish(MinecraftServer server, TransferJournal journal, TransferJournal.Prepared passage)
            throws IOException, CommandSyntaxException {
        VesselTransfer.requirePassengerPilot(server);
        long clock = now(server);
        if (clock < passage.transit().readyAt()) throw new IllegalStateException(status(server, passage));
        var origin = passage.landingAfter().bounds();
        var world = VesselInspection.loadedWorld(server, origin);
        var original = passage.passengers();
        var travelers = new ArrayList<PassengerManifest.Traveler>();
        for (var traveler : original.travelers()) {
            var player = server.getPlayerManager().getPlayer(traveler.id());
            if (player == null) throw new IllegalStateException("Waiting for a traveler to reconnect aboard.");
            if (CrewBoarding.onlinePosition(player.getEntityWorld() == world, VesselInspection.box(origin),
                    player.getBoundingBox(), !player.isSpectator()) != CrewBoarding.Position.ABOARD) {
                throw new IllegalStateException("Waiting for " + player.getName().getString() + " to return fully aboard.");
            }
            PassengerTravel.requireStanding(player, world, player.getEntityPos());
            travelers.add(new PassengerManifest.Traveler(traveler.id(),
                    player.getEntityPos().subtract(origin.min().x(), origin.min().y(), origin.min().z())));
        }
        var manifest = new PassengerManifest(travelers, original.ashore());
        manifest.validateBounds(origin);
        var evidence = VesselInspection.inspect(server, origin, passage.transit().destination(), manifest.travelerIds());
        VesselTransfer.validateSupported(server, evidence.source(), evidence.landingBefore(), evidence.landingAfter());
        server.getPlayerManager().saveAllPlayerData();
        PassengerTravel.requireSaved(server, manifest, origin);
        var committed = journal.departTransit(passage.id(), clock, evidence, manifest);
        VesselTransfer.reserve(server, committed);
        clear(server);
        while (committed.stage().committed()) committed = VesselTransfer.resume(server, journal, committed.id());
        return committed;
    }

    static void tick(MinecraftServer server, TransferJournal journal) {
        if (journal == null || !journal.inTransit() || server.getTicks() % 20 != 0 || !server.getTickManager().shouldTick()) return;
        TransferJournal.Prepared passage = null;
        try {
            passage = journal.current();
            if (now(server) < passage.transit().readyAt()) {
                var world = VesselInspection.loadedWorld(server, passage.landingAfter().bounds());
                weather(server, world, passage, false);
                clear(server);
                return;
            }
            finish(server, journal, passage);
        } catch (IOException | IllegalArgumentException | IllegalStateException | CommandSyntaxException failure) {
            String message = JourneyNavigation.message(failure);
            if (!message.equals(BLOCKERS.put(server, message)) && passage != null) {
                tellCrew(server, passage, "Journey is waiting to continue. " + message);
            }
        }
    }

    static void clear(MinecraftServer server) { BLOCKERS.remove(server); }

    static void tellCrew(MinecraftServer server, TransferJournal.Prepared passage, String message) {
        for (var id : passage.passengers().travelerIds()) {
            var player = server.getPlayerManager().getPlayer(id);
            if (player != null) player.sendMessage(Text.literal(message), false);
        }
    }

    static void weather(MinecraftServer server, ServerWorld world, TransferJournal.Prepared passage, boolean begins) {
        var incident = passage.incident();
        for (var id : passage.passengers().travelerIds()) {
            var player = server.getPlayerManager().getPlayer(id);
            if (player == null || player.getEntityWorld() != world) continue;
            if (begins) player.sendMessage(Text.literal(incident.cue + " Stay aboard while the ship rides it out."), false);
            if (begins || server.getTicks() % 80 == 0) {
                player.playSoundToPlayer(SoundEvents.ENTITY_LIGHTNING_BOLT_THUNDER, SoundCategory.WEATHER, incident.volume, incident.pitch);
            }
            world.spawnParticles(player, ParticleTypes.RAIN, false, false, player.getX(), player.getY() + 2, player.getZ(),
                    32, 2, 1, 2, 0.1);
        }
    }
}
