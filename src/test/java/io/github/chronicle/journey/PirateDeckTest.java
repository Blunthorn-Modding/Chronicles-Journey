package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.areas.AreaSnapshot;
import io.github.chronicle.core.authoring.BlockPosition;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class PirateDeckTest {
    @Test
    void guardStationsAreClearOfTheBarrelAndCannonMuzzles() {
        var hull = new AreaBounds("hull", JourneyTransit.WORLD, 1, new BlockPosition(0, 120, 0), new BlockPosition(6, 123, 4));
        var edge = new BlockPos(6, 120, 2);
        var current = new PirateRaid.State(Direction.EAST, 0, edge, 300, PirateRaid.Phase.OPEN);
        for (var feet : PirateDeck.guardStations(hull, current)) {
            assertTrue(feet.getX() >= edge.getX() + 12);
            assertFalse(feet.equals(PirateDeck.loot(hull, current)));
            assertFalse(feet.equals(PirateDeck.muzzle(hull, current, 0)));
            assertFalse(feet.equals(PirateDeck.muzzle(hull, current, 1)));
        }
    }

    @Test
    void positionsCustomShipAcrossOpenAirWithoutRotatingItsStations() {
        var template = template(List.of(new BlockPos(2, 1, 0), new BlockPos(3, 1, 1), new BlockPos(1, 1, 1)));
        var hull = new AreaBounds("hull", JourneyTransit.WORLD, 1, new BlockPosition(0, 120, 0), new BlockPosition(6, 123, 4));
        var east = new PirateRaid.State(Direction.EAST, 0, new BlockPos(6, 120, 2), 300, PirateRaid.Phase.OPEN, false, template);
        var west = new PirateRaid.State(Direction.WEST, 0, new BlockPos(0, 120, 2), 300, PirateRaid.Phase.OPEN, false, template);

        assertEquals(18.0, PirateDeck.templateBounds(east).minX);
        assertEquals(-11.0, PirateDeck.templateBounds(west).maxX);
        assertEquals(new BlockPos(20, 121, 1), PirateDeck.gunnerStation(hull, east, 0));
        assertEquals(new BlockPos(-13, 122, 2), PirateDeck.muzzle(hull, west, 1));
        assertEquals(List.of(new BlockPos(18, 121, 1)), PirateDeck.guardStations(hull, east));
        assertFalse(east.disable(0).disable(1).disarmed());
        assertTrue(east.disable(0).disable(1).disable(2).disarmed());
    }

    @Test
    void journalsCustomShipBeforeAndDuringTheEncounter() throws IOException {
        var template = template(List.of());
        var pending = PirateRaid.State.pending(180, template);
        var underway = new PirateRaid.State(Direction.SOUTH, 0, new BlockPos(3, 120, 2), 180, PirateRaid.Phase.OPEN, false, template);
        assertEquals(pending, roundTrip(pending));
        assertEquals(underway, roundTrip(underway));
        assertFalse(underway.disarmed());
    }

    @Test
    void randomGuardCountFollowsCrewAndAvailableDeckTiles() {
        var deck = java.util.stream.IntStream.range(0, 30).mapToObj(x -> new BlockPos(x, 1, 0)).toList();
        var guards = PirateShip.randomGuards(deck, 5, new java.util.Random(42));
        assertEquals(5, guards.size());
        assertEquals(5, new java.util.HashSet<>(guards).size());
        assertEquals(guards, PirateShip.randomGuards(deck, 5, new java.util.Random(42)));
        assertEquals(24, PirateShip.randomGuards(deck, 30, new java.util.Random(42)).size());
        assertEquals(2, PirateShip.randomGuards(deck.subList(0, 2), 5, new java.util.Random(42)).size());
    }

    private static PirateShip.Template template(List<BlockPos> cannons) {
        var bounds = new AreaBounds("pirates", "minecraft:overworld", 1, new BlockPosition(100, 80, 200), new BlockPosition(104, 82, 202));
        var indices = new int[bounds.cells()];
        for (int i = 15; i < indices.length; i++) indices[i] = 1;
        var blocks = new AreaSnapshot(bounds, List.of("{\"Name\":\"minecraft:oak_planks\"}", "{\"Name\":\"minecraft:air\"}"), indices, Map.of());
        return new PirateShip.Template(blocks, List.of(new BlockPos(0, 1, 0)), cannons);
    }

    private static PirateRaid.State roundTrip(PirateRaid.State state) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            state.write(out);
        }
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            var restored = PirateRaid.State.read(in, 17);
            assertEquals(-1, in.read());
            return restored;
        }
    }
}
