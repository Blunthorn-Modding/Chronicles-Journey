package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.authoring.AuthoringSite;
import java.util.Map;
import java.util.Set;

/** Resolves the ship's initial authored Region or its journal-owned position after travel. */
final class VesselRegistration {
    private VesselRegistration() {}

    static Dock current(JourneyConfig config, Map<String, AuthoringSite> sites, TransferJournal.Prepared evidence) {
        var vessel = config.vessel();
        boolean hasKnownFootprint = evidence != null && (evidence.knownOrigin() || evidence.stage() == TransferJournal.Stage.COMPLETE);
        Set<String> visited = evidence == null ? Set.of() : Set.copyOf(evidence.visited());
        if (hasKnownFootprint && evidence.leg() != null) {
            String destination = evidence.dockedDestination();
            return checkedDock(config, destination, evidence.dockedBounds(), visited);
        }
        if (!(sites.get(vessel.region()) instanceof AuthoringSite.Region region) || region.revision() != vessel.regionRevision()) {
            throw new IllegalStateException("Review the vessel's initial Region and its configured revision.");
        }
        var bounds = AreaBounds.from(region);
        if (hasKnownFootprint && !VesselInspection.sameFootprint(evidence.dockedBounds(), bounds)) {
            throw new IllegalStateException("Register the vessel at its last saved footprint.");
        }
        return checkedDock(config, vessel.initialDestination(), bounds, visited);
    }

    private static Dock checkedDock(JourneyConfig config, String destination, AreaBounds bounds, Set<String> visited) {
        var entry = config.destinations().get(destination);
        if (entry == null || !entry.dimension().equals(bounds.dimension())) {
            throw new IllegalStateException("The vessel's recorded dock does not match a configured destination in its world.");
        }
        return new Dock(destination, bounds, visited);
    }

    record Dock(String destination, AreaBounds bounds, Set<String> visited) {
        AreaBounds sourceFor(JourneyConfig.Route route) {
            if (!destination.equals(route.from())) throw new IllegalStateException("Choose a route from the vessel's current destination.");
            return bounds;
        }
    }
}
