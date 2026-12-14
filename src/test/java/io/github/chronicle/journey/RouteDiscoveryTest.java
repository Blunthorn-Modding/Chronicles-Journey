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
import java.util.Set;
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
        assertEquals(List.of(START), RouteDiscovery.knownRoutes(graph, Map.of(), Set.of()));
        for (String source : List.of(FOUND, OPENED)) {
            var event = execution(source, BOOK, EventOccurrencePolicy.ONCE, PlayState.DeliverySource.SYSTEM, SAILOR);
            assertEquals(List.of(START, HIDDEN), RouteDiscovery.knownRoutes(graph, Map.of(EVENT, event), Set.of()));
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

    @Test
    void publicChartPayloadContainsOnlyEarnedNotesForVisibleIslands() {
        var clue = new JourneyConfig.Discovery(EVENT, BOOK);
        var earned = new JourneyConfig.Note(JourneyConfig.NoteKind.LEARNED_FACT, "The beacon", "The beacon points north.", clue);
        var wrongBook = new JourneyConfig.Note(JourneyConfig.NoteKind.RUMOUR, "Wrong book", "Wrong book secret.",
                new JourneyConfig.Discovery(EVENT, "journey:other"));
        var hidden = new JourneyConfig.Note(JourneyConfig.NoteKind.HISTORICAL_RECORD, "Hidden island note", "Hidden island secret.", clue);
        var dock = new JourneyConfig.Destination("dock", "Dock", "minecraft:overworld", "landing", 1, 200, 200,
                List.of(earned, wrongBook));
        var ruins = new JourneyConfig.Destination("ruins", "Secret ruins", "journey:ruins", "other", 1, 800, 800, List.of(hidden));
        var graph = new JourneyConfig(Map.of("dock", dock, "ruins", ruins), List.of(), List.of(), null);
        var valid = execution(OPENED, BOOK, EventOccurrencePolicy.ONCE, PlayState.DeliverySource.SYSTEM, SAILOR);
        var manual = execution(OPENED, BOOK, EventOccurrencePolicy.ONCE, PlayState.DeliverySource.MANUAL, SAILOR);
        assertEquals(List.of(), RouteDiscovery.chartNodes(graph, "dock", Set.of(), List.of(), Map.of(), Set.of()).getFirst().notes());
        assertEquals(List.of(), RouteDiscovery.chartNodes(graph, "dock", Set.of(), List.of(), Map.of(EVENT, manual), Set.of()).getFirst().notes());
        var nodes = RouteDiscovery.chartNodes(graph, "dock", Set.of("ruins"), List.of(), Map.of(EVENT, valid), Set.of());
        assertEquals(List.of(new JourneyUi.Node("dock", "Dock", 200, 200, true,
                List.of(new JourneyUi.ChartNote("Learned fact", "The beacon", "The beacon points north.")))), nodes);
        assertFalse(RouteDiscovery.chartNodes(graph, "dock", Set.of(), List.of(HIDDEN), Map.of(), Set.of()).stream()
                .filter(node -> node.id().equals("ruins")).findFirst().orElseThrow().visited());
        assertTrue(RouteDiscovery.chartNodes(graph, "dock", Set.of("ruins"), List.of(HIDDEN), Map.of(), Set.of()).stream()
                .filter(node -> node.id().equals("ruins")).findFirst().orElseThrow().visited());
        var view = JourneyUi.View.chart(new JourneyUi.Chart(UUID.randomUUID(), "Wayfarer", "dock", "",
                nodes, List.of(), List.of(), List.of(), List.of(), List.of(), "", false, false), true);
        assertEquals(nodes, view.chart().nodes());
        for (String secret : List.of(EVENT, BOOK, "Wrong book", "Secret ruins", "Hidden island secret.")) {
            assertFalse(view.data().contains(secret));
        }
    }

    @Test
    void bookClueHidesAnIslandAndBothRouteDirectionsUntilItsBookIsOpened() {
        var dock = new JourneyConfig.Destination("dock", "Dock", "minecraft:overworld", "landing", 1);
        var ruins = new JourneyConfig.Destination("ruins", "Secret ruins", "journey:ruins", "ruins_dock", 1);
        var out = new JourneyConfig.Route("out", "dock", "ruins", Map.of(), null);
        var back = new JourneyConfig.Route("back", "ruins", "dock", Map.of(), null);
        var graph = new JourneyConfig(Map.of("dock", dock, "ruins", ruins), List.of(out, back, HIDDEN), List.of(), null,
                true, false, false, Map.of(BOOK, "ruins", "journey:alternate", "ruins"));
        var openedUnrelated = Set.of(new BookClueProgress.Opening("journey:other", "ruins"),
                new BookClueProgress.Opening(BOOK, "another_island"));
        var openedChart = Set.of(new BookClueProgress.Opening(BOOK, "ruins"));
        var legacyEvent = execution(OPENED, BOOK, EventOccurrencePolicy.ONCE, PlayState.DeliverySource.SYSTEM, SAILOR);
        var before = RouteDiscovery.knownRoutes(graph, Map.of(EVENT, legacyEvent), openedUnrelated);
        assertEquals(List.of(), before);
        var nodes = RouteDiscovery.chartNodes(graph, "dock", Set.of(), before, Map.of(), openedUnrelated);
        assertEquals(List.of("dock"), nodes.stream().map(JourneyUi.Node::id).toList());
        assertEquals(List.of(out, back), RouteDiscovery.knownRoutes(graph, Map.of(), openedChart));
        assertEquals(List.of(out, back, HIDDEN), RouteDiscovery.knownRoutes(graph, Map.of(EVENT, legacyEvent),
                Set.of(new BookClueProgress.Opening("journey:alternate", "ruins"))));
        assertTrue(RouteDiscovery.chartNodes(graph, "dock", Set.of(), List.of(), Map.of(), openedChart).stream()
                .anyMatch(node -> node.id().equals("ruins")));
    }

    @Test
    void finaleCheckUsesOnlyDirectedRoutesAndIslandsVisibleWithZeroClues() {
        var shortcut = new JourneyConfig.Route("shortcut", "dock", "finale", Map.of(), new JourneyConfig.Discovery(EVENT, BOOK));
        var toSupply = new JourneyConfig.Route("to_supply", "dock", "supply", Map.of(), null);
        var fromSupply = new JourneyConfig.Route("from_supply", "supply", "finale", Map.of(), null);
        var wrongDirection = new JourneyConfig.Route("back", "finale", "dock", Map.of(), null);
        var baselineStart = new JourneyConfig.Route("baseline_start", "dock", "harbor", Map.of(), null);
        var baselineFinish = new JourneyConfig.Route("baseline_finish", "harbor", "finale", Map.of(), null);
        var optional = List.of(shortcut, toSupply, fromSupply, wrongDirection);
        assertEquals(List.of(), RouteDiscovery.clueFreePath(finaleChart(optional, "dock")));
        var valid = List.of(shortcut, toSupply, fromSupply, wrongDirection, baselineStart, baselineFinish);
        var chart = finaleChart(valid, "dock");
        assertEquals(List.of("dock", "harbor", "finale"), RouteDiscovery.clueFreePath(chart));
        assertEquals(List.of("harbor", "finale"), RouteDiscovery.clueFreePath(finaleChart(valid, "harbor")));
        assertEquals(List.of(), RouteDiscovery.clueFreePath(finaleChart(valid, "supply")));
        assertEquals(List.of("finale", "dock"), RouteDiscovery.clueFreeReturn(chart));
        assertEquals(List.of(), RouteDiscovery.clueFreeReturn(finaleChart(valid.stream().filter(route -> route != wrongDirection).toList(), "dock")));
        assertEquals(List.of(wrongDirection, baselineStart, baselineFinish), RouteDiscovery.knownRoutes(chart, Map.of(), Set.of()));
    }

    private static JourneyConfig finaleChart(List<JourneyConfig.Route> routes, String start) {
        var islands = new java.util.LinkedHashMap<String, JourneyConfig.Destination>();
        for (String id : List.of("dock", "harbor", "finale", "supply")) {
            islands.put(id, new JourneyConfig.Destination(id, id, "minecraft:overworld", id, 1));
        }
        var ship = new JourneyConfig.Vessel("Wayfarer", start, "hull", 1, List.of());
        return new JourneyConfig(islands, routes, List.of(), ship, true, false, false, Map.of(BOOK, "supply"), null, false, "finale", true);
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
