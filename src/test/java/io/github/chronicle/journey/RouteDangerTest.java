package io.github.chronicle.journey;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

final class RouteDangerTest {
    @Test
    void stormSchedulesOneToFiveSpacedStrikesBeforeTheWeatherClears() {
        var storm = RouteDanger.Incident.SEVERE_STORM;
        long start = 1_000;
        var one = StormLightning.schedule(storm, start, rolls(99, 0));
        var five = StormLightning.schedule(storm, start, rolls(0, 0));
        assertEquals(1, one.size());
        assertEquals(5, five.size());
        assertEquals(start + 240, five.getFirst());
        assertEquals(List.of(), StormLightning.schedule(RouteDanger.Incident.QUIET, start, rolls(0, 0)));
        for (int i = 1; i < five.size(); i++) {
            org.junit.jupiter.api.Assertions.assertTrue(five.get(i) - five.get(i - 1) >= 100);
        }
        org.junit.jupiter.api.Assertions.assertTrue(five.getLast() < start + storm.durationTicks - 400);
    }

    @Test
    void percentileBoundaryAndSeverityControlSeparateChoices() {
        var low = new RouteDanger(RouteDanger.Level.LOW, 5, false);
        assertEquals(RouteDanger.Incident.THUNDERSTORM, low.roll(rolls(4, 0)));
        assertEquals(RouteDanger.Incident.QUIET, low.roll(rolls(5, 0)));
        assertEquals(RouteDanger.Incident.QUIET, new RouteDanger(RouteDanger.Level.LOW, 0, false).roll(rolls(0, 0)));
        var medium = new RouteDanger(RouteDanger.Level.MEDIUM, 100, false);
        assertEquals(RouteDanger.Incident.THUNDERSTORM, medium.roll(rolls(99, 0)));
        assertEquals(RouteDanger.Incident.ELECTRICAL_STORM, medium.roll(rolls(99, 1)));
        var high = new RouteDanger(RouteDanger.Level.HIGH, 100, true);
        assertEquals(RouteDanger.Incident.ELECTRICAL_STORM, high.roll(rolls(99, 0)));
        assertEquals(RouteDanger.Incident.SEVERE_STORM, high.roll(rolls(99, 1)));
        assertEquals("Unknown", high.chartLabel());
        assertEquals("Low", low.chartLabel());
    }

    @Test
    void hiddenDangerRoundTripsAndOldRoutesRemainOff() {
        var start = new JourneyConfig.Destination("start", "Start", "minecraft:overworld", "start", 1);
        var finish = new JourneyConfig.Destination("finish", "Finish", "journey:isles", "finish", 2);
        var danger = new RouteDanger(RouteDanger.Level.HIGH, 35, true);
        var route = new JourneyConfig.Route("cross", "start", "finish", 5, List.of(), null, danger);
        var setup = new JourneyConfig(Map.of("start", start, "finish", finish), List.of(route), List.of(), null);
        assertEquals(danger, JourneyConfig.decode(setup.encode()).routes().getFirst().danger());
        String encoded = new String(setup.encode(), StandardCharsets.UTF_8);
        String legacy = encoded.replace("\"schema\":12", "\"schema\":11")
                .replace(",\"danger\":{\"level\":\"high\",\"chance\":35,\"unknown\":true}", "");
        assertNull(JourneyConfig.decode(legacy.getBytes(StandardCharsets.UTF_8)).routes().getFirst().danger());
        assertThrows(IllegalArgumentException.class, () -> JourneyConfig.decode(encoded.replace("\"chance\":35", "\"chance\":101")
                .getBytes(StandardCharsets.UTF_8)));
    }

    private static RandomGenerator rolls(int percentile, int poolIndex) {
        return new RandomGenerator() {
            @Override public long nextLong() { throw new AssertionError("Expected a bounded roll"); }
            @Override public int nextInt(int bound) { return bound == 100 ? percentile : poolIndex; }
        };
    }
}
