package io.github.chronicle.journey;

import io.github.chronicle.core.play.EventConfiguration;
import io.github.chronicle.core.play.EventExecution;
import io.github.chronicle.core.play.EventOccurrencePolicy;
import io.github.chronicle.core.play.PlayState;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Filters the chart and passages by the crew's trusted book openings and legacy Event completions. */
final class RouteDiscovery {
    private RouteDiscovery() {}

    static List<JourneyConfig.Route> knownRoutes(JourneyConfig config, Map<String, EventExecution> executions,
                                                Set<BookClueProgress.Opening> opened) {
        var hidden = new HashSet<>(config.bookClues().values());
        hidden.removeAll(revealedIslands(config, opened));
        return config.routes().stream().filter(route -> !hidden.contains(route.from()) && !hidden.contains(route.to())
                && known(route, executions)).toList();
    }

    static boolean known(JourneyConfig.Route route, Map<String, EventExecution> executions) {
        return route.discovery() == null || discovered(route.discovery(), executions);
    }

    static List<JourneyUi.Node> chartNodes(JourneyConfig config, String dock, Set<String> visited, List<JourneyConfig.Route> knownRoutes,
                                           Map<String, EventExecution> executions, Set<BookClueProgress.Opening> opened) {
        var known = revealedIslands(config, opened);
        known.add(dock);
        for (var route : knownRoutes) {
            known.add(route.from());
            known.add(route.to());
        }
        return config.destinations().values().stream().filter(destination -> known.contains(destination.id())).map(destination -> {
            var notes = destination.notes().stream().filter(note -> discovered(note.discovery(), executions))
                    .map(note -> new JourneyUi.ChartNote(note.kind().label, note.title(), note.text())).toList();
            return new JourneyUi.Node(destination.id(), destination.label(), destination.x(), destination.y(),
                    destination.id().equals(dock) || visited.contains(destination.id()), notes);
        }).toList();
    }

    private static HashSet<String> revealedIslands(JourneyConfig config, Set<BookClueProgress.Opening> opened) {
        var revealed = new HashSet<String>();
        for (var opening : opened) {
            if (opening.destination().equals(config.bookClues().get(opening.book()))) revealed.add(opening.destination());
        }
        return revealed;
    }

    private static boolean discovered(JourneyConfig.Discovery discovery, Map<String, EventExecution> executions) {
        var execution = executions.get(discovery.event());
        if (execution == null || execution.phase() != EventExecution.Phase.COMPLETE
                || execution.source() != PlayState.DeliverySource.SYSTEM || execution.actor() == null) return false;
        var config = execution.configuration();
        return isBookEvent(config) && config.source().target().equals(discovery.book());
    }

    static boolean isBookEvent(EventConfiguration config) {
        var source = config.source();
        return config.occurrencePolicy() == EventOccurrencePolicy.ONCE
                && config.mode() == PlayState.Mode.SYSTEM
                && (source.type().equals("chronicle_core:book_found") || source.type().equals("chronicle_core:book_opened"));
    }
}
