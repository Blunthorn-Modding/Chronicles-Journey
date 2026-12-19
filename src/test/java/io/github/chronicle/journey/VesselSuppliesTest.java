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

    @Test
    void foodRationsPriceDistanceAndCrewInSaturationPoints() {
        var rations = new JourneyConfig.Cost(JourneyConfig.FOOD_POOL, 1, false, DISTANCE_TRAVELER);
        assertEquals(300, VesselSupplies.pricedAmount(rations, 5, 1));
        assertEquals(600, VesselSupplies.pricedAmount(rations, 5, 2));
        assertEquals(960, VesselSupplies.pricedAmount(rations, 8, 2));
        assertEquals(3840, VesselSupplies.pricedAmount(new JourneyConfig.Cost(JourneyConfig.FOOD_POOL, 1, true, FIXED), 5, 2));
    }

    @Test
    void saturationWeightsSpendWholeItems() {
        assertEquals(60, VesselSupplies.saturationUnits(6.0f));
        assertEquals(128, VesselSupplies.saturationUnits(12.8f));
        assertEquals(0, VesselSupplies.saturationUnits(0.0f));
        assertEquals(5, VesselSupplies.takeCount(300, 60, 16));
        assertEquals(3, VesselSupplies.takeCount(300, 128, 16));
        assertEquals(2, VesselSupplies.takeCount(300, 128, 2));
        assertEquals(0, VesselSupplies.takeCount(-84, 128, 16));
        assertEquals("12.8", VesselSupplies.formatAmount(JourneyConfig.FOOD_POOL, 128));
    }
}
