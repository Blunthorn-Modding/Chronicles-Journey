package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.authoring.BlockPosition;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Random;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class StormDebrisTest {
    @Test
    void rockCountScalesWithBuiltBlocks() {
        assertEquals(0, StormDebris.countForBlocks(0));
        assertEquals(1, StormDebris.countForBlocks(39));
        assertEquals(2, StormDebris.countForBlocks(78));
        assertEquals(4, StormDebris.countForBlocks(156));
        assertEquals(102, StormDebris.countForBlocks(VesselInspection.MAX_CELLS));
    }

    @Test
    void largeShipImpactsKeepDistinctTimesAndLeaveTimeForRepairs() {
        var random = new Random(9);
        long start = 10_000;
        long previous = start;
        for (int i = 0; i < StormDebris.MAX_IMPACTS; i++) {
            long impact = StormDebris.impactAt(start, i, StormDebris.MAX_IMPACTS, random);
            assertTrue(impact > previous);
            assertTrue(impact < start + 130 * 20);
            previous = impact;
        }
    }

    @Test
    void flightStartsPastTheSurveyedHullAndUsesTheSavedContactColumn() {
        var hull = new AreaBounds("hull", JourneyTransit.WORLD, 1, new BlockPosition(0, 120, 0), new BlockPosition(17, 127, 9));
        var target = new BlockPos(7, 122, 3);
        for (Direction side : Direction.Type.HORIZONTAL) {
            var impact = new StormDebris.Impact(1_200, target, side, false);
            var start = StormDebris.position(hull, impact, impact.launchAt());
            var end = StormDebris.position(hull, impact, impact.impactAt());
            assertFalse(StormDebris.contains(hull, BlockPos.ofFloored(start)));
            assertTrue(StormDebris.contains(hull, target));
            assertEquals(Vec3d.ofCenter(target), end);
            assertEquals(start.lerp(end, 0.5), StormDebris.position(hull, impact, (impact.launchAt() + impact.impactAt()) / 2));
        }
    }

    @Test
    void claimedImpactRoundTripsWithoutChangingTheTrajectory() throws IOException {
        var impact = new StormDebris.Impact(1_200, new BlockPos(0, 120, 0), Direction.WEST, false);
        var buffer = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(buffer)) {
            impact.write(out);
            impact.claim().write(out);
        }
        try (var in = new DataInputStream(new ByteArrayInputStream(buffer.toByteArray()))) {
            assertEquals(impact, StormDebris.Impact.read(in));
            assertEquals(impact.claim(), StormDebris.Impact.read(in));
        }
    }
}
