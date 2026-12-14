package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.authoring.AuthoringSite;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.minecraft.server.MinecraftServer;

/** Surveys a draft passage using the live registered hull, including berths it hasn't visited yet. */
final class JourneyRouteCheck {
    private JourneyRouteCheck() {}

    static boolean ready(MinecraftServer server, JourneyConfig config, JourneyUi.RouteCheck check) throws IOException {
        if (config == null || config.vessel() == null) {
            throw new IllegalStateException("Register the ship in Game setup before checking a route.");
        }
        var journal = Journey.requireJournal(server);
        journal.requireEmpty();
        var sites = VesselSites.sites(server);
        var ship = VesselRegistration.current(config, sites, journal.current());
        var from = destination(check.from());
        var to = destination(check.to());
        if (from.id().equals(to.id())) throw new IllegalArgumentException("Choose two different islands.");
        var fromPoint = VesselInspection.point(from, sites);
        var toPoint = VesselInspection.point(to, sites);
        var current = ship.destination();
        var currentPoint = current.equals(from.id()) ? fromPoint : current.equals(to.id()) ? toPoint
                : VesselInspection.point(config.destinations().get(current), sites);
        var origin = ship.bounds();
        VesselSites.validate(sites, config, origin);
        var departure = project(origin, current, currentPoint, from, fromPoint);
        var arrival = project(origin, current, currentPoint, to, toPoint);
        if (VesselInspection.overlaps(departure, arrival)) {
            throw new IllegalStateException("The departure and arrival berths overlap for this ship.");
        }
        var danger = check.danger() == null ? null : new RouteDanger(check.danger(), 100, false);
        var transit = JourneyTransit.footprint(departure, arrival, danger);
        var footprints = new ArrayList<AreaBounds>();
        footprints.add(origin);
        if (!departure.equals(origin)) footprints.add(departure);
        if (!arrival.equals(origin)) footprints.add(arrival);
        if (transit != null) {
            footprints.add(transit);
            if (danger.level() == RouteDanger.Level.PIRATES) footprints.add(JourneyTransit.PIRATE_BERTH);
        }
        try {
            for (var footprint : footprints) VesselInspection.loadedWorld(server, footprint);
        } catch (VesselInspection.UnloadedFootprint unloaded) {
            DockChunks.tryRequest(server, footprints);
            return false;
        }

        var players = server.getPlayerManager().getPlayerList().stream()
                .map(player -> player.getUuid()).collect(Collectors.toSet());
        if (!departure.equals(origin) && !arrival.equals(origin)) inspect(server, origin, departure, from.label(), players);
        var evidence = arrival.equals(origin) ? inspect(server, origin, departure, from.label(), players)
                : inspect(server, origin, arrival, to.label(), players);
        VesselReadiness.requireReady(VesselReadiness.evaluate(evidence.source(), config.requiredComponents()));
        if (transit != null) JourneyTransit.plan(server, danger, evidence);
        return true;
    }

    private static JourneyConfig.Destination destination(JourneyUi.RouteEndpoint endpoint) {
        if (endpoint == null || endpoint.point() == null || endpoint.revision() < 1
                || !AuthoringSite.ID.matcher(endpoint.point()).matches()) {
            throw new IllegalArgumentException("Assign a Core landing Point at both ends of the route.");
        }
        if (endpoint.id() == null || !AuthoringSite.ID.matcher(endpoint.id()).matches()
                || endpoint.label() == null || endpoint.label().isBlank() || endpoint.label().length() > 80
                || endpoint.dimension() == null) {
            throw new IllegalArgumentException("Set up the route's two islands before checking it.");
        }
        return new JourneyConfig.Destination(endpoint.id(), endpoint.label(), endpoint.dimension(), endpoint.point(), endpoint.revision());
    }

    private static AreaBounds project(AreaBounds origin, String current, AuthoringSite.Location currentPoint,
                                      JourneyConfig.Destination island, AuthoringSite.Location point) {
        if (island.id().equals(current)) {
            if (!point.dimension().equals(origin.dimension())) {
                throw new IllegalStateException("The current dock's Point must be in the registered ship's world.");
            }
            return origin;
        }
        return VesselInspection.translate(origin, currentPoint, point);
    }

    private static VesselInspection.Result inspect(MinecraftServer server, AreaBounds origin, AreaBounds berth, String label,
                                                     Set<UUID> players) {
        try {
            var evidence = VesselInspection.inspect(server, origin, berth, players);
            VesselTransfer.validateSupported(server, evidence.source(), evidence.landingBefore(), evidence.landingAfter());
            return evidence;
        } catch (IllegalArgumentException | IllegalStateException failure) {
            throw new IllegalStateException(label + " · " + failure.getMessage(), failure);
        }
    }
}
