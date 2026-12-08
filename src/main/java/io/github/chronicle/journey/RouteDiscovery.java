package io.github.chronicle.journey;

import io.github.chronicle.core.play.EventConfiguration;
import io.github.chronicle.core.play.EventExecution;
import io.github.chronicle.core.play.EventOccurrencePolicy;
import io.github.chronicle.core.play.PlayState;
import java.util.List;
import java.util.Map;

/** Projects the crew's chart from Core's durable, once-only in-world Event completions. */
final class RouteDiscovery {
    private RouteDiscovery() {}

    static List<JourneyConfig.Route> knownRoutes(JourneyConfig config, Map<String, EventExecution> executions) {
        return config.routes().stream().filter(route -> known(route, executions)).toList();
    }

    static boolean known(JourneyConfig.Route route, Map<String, EventExecution> executions) {
        var discovery = route.discovery();
        if (discovery == null) return true;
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
