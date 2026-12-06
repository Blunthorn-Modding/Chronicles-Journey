package io.github.chronicle.journey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chronicle.core.play.EventConfiguration;
import io.github.chronicle.core.play.EventDefinition;
import io.github.chronicle.core.play.EventExecution;
import io.github.chronicle.core.play.EventOccurrencePolicy;
import io.github.chronicle.core.play.EventSource;
import io.github.chronicle.core.play.ObservationCatalog;
import io.github.chronicle.core.play.PlayState;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

final class RouteDiscoveryTest {
    private static final String EVENT = "journey:chart_found";
    private static final String BOOK = "journey:chart";
    private static final String FOUND = "chronicle_core:book_found";
    private static final String OPENED = "chronicle_core:book_opened";
    private static final UUID SAILOR = new UUID(0, 1);
    private static final JourneyConfig.Route START = new JourneyConfig.Route("dock", "isles", "dock", Map.of(), null);
    private static final JourneyConfig.Route HIDDEN = new JourneyConfig.Route("secret", "dock", "ruins", Map.of(),
            new JourneyConfig.Discovery(EVENT, BOOK));

    @Test
    void chartProjectsOnlyStartingRoutesAndRoutesRevealedByTheBoundClue() {
        var graph = new JourneyConfig(Map.of(), List.of(START, HIDDEN), List.of(), null);
        assertEquals(List.of(START), RouteDiscovery.knownRoutes(graph, Map.of()));
        for (String source : List.of(FOUND, OPENED)) {
            var event = execution(source, BOOK, EventOccurrencePolicy.ONCE, PlayState.DeliverySource.SYSTEM, SAILOR);
            assertEquals(List.of(START, HIDDEN), RouteDiscovery.knownRoutes(graph, Map.of(EVENT, event)));
        }
    }

    @Test
    void refusesManualIncompleteAndUnrelatedExecutions() {
        var valid = execution(FOUND, BOOK, EventOccurrencePolicy.ONCE, PlayState.DeliverySource.SYSTEM, SAILOR);
        assertTrue(RouteDiscovery.known(HIDDEN, Map.of(EVENT, valid)));
        assertFalse(RouteDiscovery.known(HIDDEN, Map.of(EVENT, valid.with(EventExecution.Phase.EVENT_OUTCOME, ""))));
        assertFalse(RouteDiscovery.known(HIDDEN, Map.of(EVENT, execution(FOUND, BOOK, EventOccurrencePolicy.ONCE,
                PlayState.DeliverySource.MANUAL, SAILOR))));
        assertFalse(RouteDiscovery.known(HIDDEN, Map.of(EVENT, execution(FOUND, "*", EventOccurrencePolicy.ONCE,
                PlayState.DeliverySource.SYSTEM, SAILOR))));
        assertFalse(RouteDiscovery.known(HIDDEN, Map.of(EVENT, execution(FOUND, "journey:other", EventOccurrencePolicy.ONCE,
                PlayState.DeliverySource.SYSTEM, SAILOR))));
        assertFalse(RouteDiscovery.known(HIDDEN, Map.of(EVENT, execution("chronicle_core:block_opened", BOOK,
                EventOccurrencePolicy.ONCE, PlayState.DeliverySource.SYSTEM, SAILOR))));
        assertFalse(RouteDiscovery.known(HIDDEN, Map.of(EVENT, execution(OPENED, BOOK, EventOccurrencePolicy.ONCE_PER_ACTOR,
                PlayState.DeliverySource.SYSTEM, SAILOR))));
    }

    private static EventExecution execution(String type, String book, EventOccurrencePolicy policy,
                                            PlayState.DeliverySource source, UUID actor) {
        var audience = policy == EventOccurrencePolicy.ONCE_PER_ACTOR
                ? ObservationCatalog.Audience.SOURCE_ACTOR : ObservationCatalog.Audience.PARTICIPANTS;
        var definition = new EventDefinition(EVENT, 1, "Chart discovery", "", "You found a route.", "",
                audience, Optional.empty(), List.of(), Map.of(), List.of(), 4);
        var configuration = new EventConfiguration(definition, PlayState.Mode.SYSTEM, Optional.empty(), 0, 0,
                List.of(), true, new EventSource(type, book, ""), policy);
        return new EventExecution(EVENT, new UUID(0, 2), configuration, EventExecution.Phase.COMPLETE, source, actor, 1, 0,
                List.of(SAILOR), "", "");
    }
}
