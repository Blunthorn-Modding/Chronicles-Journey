package io.github.chronicle.journey;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.random.RandomGenerator;
import java.util.stream.IntStream;
import net.minecraft.util.math.Vec3d;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class RouteDangerTest {
    @Test
    void stormRollsOncePerTravelerAndCanScheduleTheWholeCrew() {
        var storm = RouteDanger.Incident.THUNDERSTORM;
        long start = 1_000;
        var crew = IntStream.range(0, PassengerManifest.MAX_CREW)
                .mapToObj(index -> new PassengerManifest.Traveler(new UUID(0, index), Vec3d.ZERO)).toList();
        assertEquals(List.of(), StormLightning.schedule(storm, start, crew, rolls(65, 0)));
        assertEquals(List.of(), StormLightning.schedule(RouteDanger.Incident.QUIET, start, crew, rolls(0, 0)));
        var all = StormLightning.schedule(storm, start, crew, rolls(64, 0));
        assertEquals(crew.stream().map(PassengerManifest.Traveler::id).toList(), all.stream().map(StormLightning.Strike::traveler).toList());
        assertEquals(start + 240, all.getFirst().at());
        for (int i = 1; i < all.size(); i++) {
            assertTrue(all.get(i).at() - all.get(i - 1).at() >= 20);
        }
        assertTrue(all.getLast().at() < start + storm.durationTicks - 400);
        var alternating = new RandomGenerator() {
            private int roll;
            @Override public long nextLong() { throw new AssertionError("Expected a bounded roll"); }
            @Override public int nextInt(int bound) { return bound == 100 && roll++ % 2 == 0 ? 99 : 0; }
        };
        assertEquals(List.of(crew.get(1).id(), crew.get(3).id()), StormLightning.schedule(storm, start,
                crew.subList(0, 4), alternating).stream().map(StormLightning.Strike::traveler).toList());
    }

    @Test
    void strongerStormsProduceMoreNearbySkyBolts() {
        long regular = skyBolts(RouteDanger.Incident.THUNDERSTORM);
        long electrical = skyBolts(RouteDanger.Incident.ELECTRICAL_STORM);
        long severe = skyBolts(RouteDanger.Incident.SEVERE_STORM);
        assertEquals(0, skyBolts(RouteDanger.Incident.QUIET));
        assertTrue(regular > 0 && regular < electrical && electrical < severe);
    }

    private static long skyBolts(RouteDanger.Incident storm) {
        return IntStream.range(0, 80).filter(second -> StormLightning.skyStrikeDue(storm, second * 20L, 23L)).count();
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
        var pirate = new RouteDanger(RouteDanger.Level.PIRATES, 100, true);
        assertEquals(RouteDanger.Incident.PIRATE_RAID, pirate.roll(rolls(99, 0)));
        assertTrue(!RouteDanger.Incident.PIRATE_RAID.storm());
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

    @Test
    void piratesRoundTripTheAuthoredBoardingWindowAndDefaultOlderRoutes() {
        var start = new JourneyConfig.Destination("start", "Start", "minecraft:overworld", "start", 1);
        var finish = new JourneyConfig.Destination("finish", "Finish", "journey:isles", "finish", 2);
        var danger = new RouteDanger(RouteDanger.Level.PIRATES, 100, true, 181);
        var route = new JourneyConfig.Route("cross", "start", "finish", 5, List.of(), null, danger);
        var setup = new JourneyConfig(Map.of("start", start, "finish", finish), List.of(route), List.of(), null);
        assertEquals(danger, JourneyConfig.decode(setup.encode()).routes().getFirst().danger());
        String old = new String(setup.encode(), StandardCharsets.UTF_8).replace(",\"raidSeconds\":181", "");
        assertEquals(300, JourneyConfig.decode(old.getBytes(StandardCharsets.UTF_8)).routes().getFirst().danger().raidSeconds());
        assertThrows(IllegalArgumentException.class, () -> new RouteDanger(RouteDanger.Level.PIRATES, 100, true, 29));
    }

    private static RandomGenerator rolls(int percentile, int poolIndex) {
        return new RandomGenerator() {
            @Override public long nextLong() { throw new AssertionError("Expected a bounded roll"); }
            @Override public int nextInt(int bound) { return bound == 100 ? percentile : poolIndex; }
        };
    }
}
