package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.authoring.BlockPosition;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import org.junit.jupiter.api.Test;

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
}
