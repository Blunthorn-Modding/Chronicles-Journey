package io.github.chronicle.journey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.areas.AreaSnapshot;
import io.github.chronicle.core.authoring.BlockPosition;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class VesselReadinessTest {
    private static final List<JourneyConfig.Component> COMPONENTS = List.of(new JourneyConfig.Component("Engine", List.of(
            new JourneyConfig.RequiredBlock(new BlockPosition(1, 0, 0), "minecraft:iron_block"),
            new JourneyConfig.RequiredBlock(new BlockPosition(0, 1, 2), "minecraft:iron_block"))));

    @Test
    void damageBlocksDepartureAndRepairWorksAtEitherDestination() {
        var damaged = deck("minecraft:overworld", 100, 64, 40, false);
        var failure = assertThrows(IllegalStateException.class, () -> VesselReadiness.requireReady(damaged, COMPONENTS));
        assertEquals("Vessel readiness blocked. Engine needs minecraft:iron_block at 100, 65, 42. Found minecraft:air.",
                failure.getMessage());
        VesselReadiness.requireReady(deck("minecraft:overworld", 100, 64, 40, true), COMPONENTS);
        VesselReadiness.requireReady(deck("journey:isles", -500, 140, 800, true), COMPONENTS);
    }

    @Test
    void flagsAnOffsetOutsideTheVesselInsteadOfCheckingAnotherRow() {
        var malformed = List.of(new JourneyConfig.Component("Steering", List.of(
                new JourneyConfig.RequiredBlock(new BlockPosition(2, 0, 0), "minecraft:stone"))));
        var source = deck("minecraft:overworld", 100, 64, 40, true);
        assertEquals(List.of("Steering has a required block outside the vessel Region at offset 2, 0, 0."),
                VesselReadiness.problems(source, malformed));
        assertTrue(VesselReadiness.problems(source, List.of()).isEmpty());
    }

    private static AreaSnapshot deck(String dimension, int x, int y, int z, boolean repaired) {
        var bounds = new AreaBounds("hull", dimension, 1, new BlockPosition(x, y, z), new BlockPosition(x + 1, y + 1, z + 2));
        int[] cells = new int[bounds.cells()];
        cells[1] = 1;
        cells[10] = repaired ? 1 : 0;
        return new AreaSnapshot(bounds, List.of("{\"Name\":\"minecraft:air\"}", "{\"Name\":\"minecraft:iron_block\"}"),
                cells, Map.of());
    }
}
