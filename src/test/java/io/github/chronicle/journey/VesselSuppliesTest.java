package io.github.chronicle.journey;

import org.junit.jupiter.api.Test;

import static io.github.chronicle.journey.JourneyConfig.Basis.DISTANCE;
import static io.github.chronicle.journey.JourneyConfig.Basis.DISTANCE_TRAVELER;
import static io.github.chronicle.journey.JourneyConfig.Basis.FIXED;
import static io.github.chronicle.journey.JourneyConfig.Basis.TRAVELER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

final class VesselSuppliesTest {
    @Test
    void singleFactorPricingStillUsesTheConfiguredBasis() {
        var coal = new JourneyConfig.Cost("minecraft:coal", 4, false, DISTANCE);
        var apples = new JourneyConfig.Cost("minecraft:apple", 2, false, TRAVELER);
        assertEquals(12, VesselSupplies.amount(coal, 64, 3, 1));
        assertEquals(12, VesselSupplies.amount(coal, 64, 3, 4));
        assertEquals(2, VesselSupplies.amount(apples, 64, 3, 1));
        assertEquals(8, VesselSupplies.amount(apples, 64, 3, 4));
        assertEquals(8, VesselSupplies.amount(apples, 64, 33, 4));
    }

    @Test
    void rationCostMultipliesTheSingleTravelerRouteCostByCrewAboard() {
        var bread = new JourneyConfig.Cost("minecraft:bread", 1, false, DISTANCE_TRAVELER);
        assertEquals(5, VesselSupplies.amount(bread, 64, 5, 1));
        assertEquals(10, VesselSupplies.amount(bread, 64, 5, 2));
        assertEquals(15, VesselSupplies.amount(bread, 64, 5, 3));
        assertEquals(21, VesselSupplies.amount(bread, 64, 7, 3));

        var stacks = new JourneyConfig.Cost("minecraft:bread", 1, true, DISTANCE_TRAVELER);
        assertEquals(384, VesselSupplies.amount(stacks, 64, 3, 2));

        var route = new JourneyConfig.Route("outbound", "dock", "island", 5, java.util.List.of(bread), null);
        assertThrows(IllegalStateException.class, () -> VesselSupplies.costs(route, null));
    }

    @Test
    void stacksUseTheItemLimitAndRejectUnrepresentableTotals() {
        var pearls = new JourneyConfig.Cost("minecraft:ender_pearl", 2, true, FIXED);
        assertEquals(32, VesselSupplies.amount(pearls, 16, 9, 3));
        assertThrows(IllegalArgumentException.class, () -> VesselSupplies.amount(
                new JourneyConfig.Cost("minecraft:coal", 65_536, true, DISTANCE), 64, 1000, 1));
    }
}
