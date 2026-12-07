package io.github.chronicle.journey;

import org.junit.jupiter.api.Test;

import static io.github.chronicle.journey.JourneyConfig.Basis.DISTANCE;
import static io.github.chronicle.journey.JourneyConfig.Basis.FIXED;
import static io.github.chronicle.journey.JourneyConfig.Basis.TRAVELER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

final class VesselSuppliesTest {
    @Test
    void distanceFuelAndRationsChangeIndependently() {
        var coal = new JourneyConfig.Cost("minecraft:coal", 4, false, DISTANCE);
        var bread = new JourneyConfig.Cost("minecraft:bread", 2, false, TRAVELER);
        assertEquals(12, VesselSupplies.amount(coal, 64, 3, 1));
        assertEquals(12, VesselSupplies.amount(coal, 64, 3, 4));
        assertEquals(2, VesselSupplies.amount(bread, 64, 3, 1));
        assertEquals(8, VesselSupplies.amount(bread, 64, 3, 4));
        assertEquals(8, VesselSupplies.amount(bread, 64, 33, 4));
    }

    @Test
    void stacksUseTheItemLimitAndRejectUnrepresentableTotals() {
        var pearls = new JourneyConfig.Cost("minecraft:ender_pearl", 2, true, FIXED);
        assertEquals(32, VesselSupplies.amount(pearls, 16, 9, 3));
        assertThrows(IllegalArgumentException.class, () -> VesselSupplies.amount(
                new JourneyConfig.Cost("minecraft:coal", 65_536, true, DISTANCE), 64, 1000, 1));
    }
}
