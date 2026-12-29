package io.github.chronicle.journey;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.areas.AreaSnapshot;
import io.github.chronicle.core.authoring.BlockPosition;
import java.io.IOException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.server.MinecraftServer;
import net.minecraft.text.Text;

/** Runs the live encounter between two moves in the same journalled passenger passage. */
final class JourneyTransit {
    static final String WORLD = "journey:transit";
    private static final BlockPosition ANCHOR = new BlockPosition(0, 120, 0);
    static final AreaBounds PIRATE_BERTH = new AreaBounds("journey_transit", WORLD, 1, ANCHOR, new BlockPosition(63, 120, 63));
    private static final Map<MinecraftServer, String> BLOCKERS = new IdentityHashMap<>();

    private JourneyTransit() {}

    static AreaBounds placedAt(AreaBounds source, String dimension, BlockPosition min) {
        return new AreaBounds(source.regionId(), dimension, source.regionRevision(), min,
                new BlockPosition(Math.addExact(min.x(), source.sizeX() - 1), Math.addExact(min.y(), source.sizeY() - 1),
                        Math.addExact(min.z(), source.sizeZ() - 1)));
    }

    static AreaSnapshot emptyFootprint(MinecraftServer server, RouteDanger danger, VesselInspection.Result evidence) {
        var source = evidence.source().bounds();
        var transit = footprint(source, evidence.landingAfter().bounds(), danger);
        if (transit == null) return null;
        VesselTransfer.requireUnbound(server, source, transit);
        if (danger.level() == RouteDanger.Level.PIRATES) VesselInspection.loadedWorld(server, PIRATE_BERTH);
        return VesselInspection.emptyLanding(server, transit);
    }

    static AreaBounds footprint(AreaBounds source, AreaBounds destination, RouteDanger danger) {
        if (danger == null || danger.chance() == 0) return null;
        if (WORLD.equals(source.dimension()) || WORLD.equals(destination.dimension())) {
            throw new IllegalStateException("Use campaign docks outside the dedicated Journey transit world.");
        }
        return placedAt(source, WORLD, ANCHOR);
    }

    static VesselInspection.Result plan(MinecraftServer server, RouteDanger danger, VesselInspection.Result paid) {
        var empty = emptyFootprint(server, danger, paid);
        if (empty == null) return null;
        var after = VesselInspection.retarget(server, paid, empty);
        VesselTransfer.validateSupported(server, paid.source(), empty, after);
        return new VesselInspection.Result(paid.source(), empty, after, paid.blocks(), paid.blockEntities(), paid.cargo());
    }

    static long now(MinecraftServer server) { return server.getOverworld().getTime(); }

    static String status(MinecraftServer server, TransferJournal.Prepared passage, boolean operator) {
        String blocker = BLOCKERS.get(server);
        if (blocker != null) return "Underway. " + blocker;
        long clock = now(server);
        long remaining = passage.transit().activeAt(clock) ? passage.transit().readyAt() - clock : 0;
        var raid = passage.transit().raid();
        if (raid != null && raid.boardable()) {
            if (raid.phase() == PirateRaid.Phase.RETURN || remaining == 0) return "Boarding closed. Return aboard and select Continue voyage.";
            if (raid.disarmed()) return "Cannons silenced. Keep exploring or regroup and select Continue voyage.";
            return "Stopped alongside the pirates. Board if you choose or take cover.";
        }
        if (remaining > 0 && passage.transit().raid() != null) {
            return operator ? "Underway. Pirates disengage in about " + ((remaining + 19) / 20) + " seconds."
                    : "Underway. A pirate ship is alongside. Stay aboard and take cover.";
        }
        return stormStatus(remaining, operator);
    }

    static String stormStatus(long remaining, boolean operator) {
        if (remaining <= 0) return "Underway. Return to a clear standing position on deck to finish the passage.";
        if (!operator) return "Underway. Stay aboard while the ship rides out the storm.";
        return "Underway. Storm clearing in about " + ((remaining + 19) / 20) + " seconds.";
    }

    static TransferJournal.Prepared finish(MinecraftServer server, TransferJournal journal, TransferJournal.Prepared passage)
            throws IOException, CommandSyntaxException {
        VesselTransfer.requirePassengerPilot(server);
        long clock = now(server);
        if (!passage.transit().canDepartAt(clock)) throw new IllegalStateException(status(server, passage, true));
        StormDebris.clear(server);
        var origin = passage.landingAfter().bounds();
        var world = VesselInspection.worldFor(server, origin);
        var original = passage.passengers();
        var travelers = new ArrayList<PassengerManifest.Traveler>();
        for (var traveler : original.travelers()) {
            var player = server.getPlayerManager().getPlayer(traveler.id());
            if (player == null) throw new IllegalStateException("Waiting for a traveler to reconnect aboard.");
            if (CrewBoarding.onlinePosition(player.getServerWorld() == world, VesselInspection.box(origin),
                    player.getBoundingBox(), !player.isSpectator()) != CrewBoarding.Position.ABOARD) {
                throw new IllegalStateException("Waiting for " + player.getName().getString() + " to return fully aboard.");
            }
            PassengerTravel.requireStanding(player, world, player.getPos());
            travelers.add(new PassengerManifest.Traveler(traveler.id(),
                    player.getPos().subtract(origin.min().x(), origin.min().y(), origin.min().z())));
        }
        var manifest = new PassengerManifest(travelers, original.ashore());
        manifest.validateBounds(origin);
        DockChunks.await(server, List.of(origin, passage.transit().destination()));
        DeckTransfer.validateTransitCargo(world, passage);
        var evidence = VesselInspection.inspect(server, origin, passage.transit().destination(), manifest.travelerIds());
        VesselTransfer.validateSupported(server, evidence.source(), evidence.landingBefore(), evidence.landingAfter());
        server.getPlayerManager().saveAllPlayerData();
        PassengerTravel.requireSaved(server, manifest, origin);
        PirateRaid.depart(world, journal, passage);
        var committed = journal.departTransit(passage.id(), clock, evidence, manifest);
        VesselTransfer.reserve(server, committed);
        clear(server);
        while (committed.stage().committed()) committed = VesselTransfer.resume(server, journal, committed.id());
        return committed;
    }

    static void tick(MinecraftServer server, TransferJournal journal) {
        if (journal == null || !journal.inTransit()) {
            StormDebris.clear(server);
            PirateRaid.clear(server);
            return;
        }
        if (!server.getTickManager().shouldTick()) return;
        TransferJournal.Prepared passage = null;
        try {
            passage = journal.current();
            long clock = now(server);
            var raid = passage.transit().raid();
            if (raid != null && raid.boardable()) {
                var current = PirateRaid.tick(server, journal, passage, clock);
                if (current.transit().activeAt(clock) && current.transit().raid().phase() == PirateRaid.Phase.OPEN) {
                    StormDebris.tick(server, journal, current, clock);
                } else {
                    StormDebris.clear(server);
                }
                clear(server);
                return;
            }
            if (journal.transitActiveAt(clock)) {
                if (raid == null) StormDebris.tick(server, journal, passage, clock);
                if (server.getTicks() % 20 == 0) {
                    if (journal.transitStormAt(clock)) StormLightning.tick(server, journal, journal.current(), clock, ThreadLocalRandom.current());
                    clear(server);
                }
                return;
            }
            if (server.getTicks() % 20 == 0) finish(server, journal, passage);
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

}
