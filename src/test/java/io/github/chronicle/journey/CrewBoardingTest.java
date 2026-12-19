package io.github.chronicle.journey;

import java.util.List;
import java.util.UUID;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import org.junit.jupiter.api.Test;

import static io.github.chronicle.journey.CrewBoarding.Position.ABOARD;
import static io.github.chronicle.journey.CrewBoarding.Position.ASHORE;
import static io.github.chronicle.journey.CrewBoarding.Position.CANNOT_BOARD;
import static io.github.chronicle.journey.CrewBoarding.Position.OFFLINE_ABOARD;
import static io.github.chronicle.journey.CrewBoarding.Position.UNKNOWN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

final class CrewBoardingTest {
    private static final Box HULL = new Box(0, 100, 0, 10, 106, 10);

    @Test
    void showsTheSplitWithoutMakingAshoreCrewBlockDeparture() {
        var sailor = CrewBoarding.onlinePosition(true, HULL, new Box(4, 101, 4, 4.6, 102.8, 4.6), true);
        var dockhand = CrewBoarding.onlinePosition(true, HULL, new Box(15, 101, 4, 15.6, 102.8, 4.6), true);
        assertEquals(ABOARD, sailor);
        assertEquals(ASHORE, dockhand);
        assertEquals(List.of("Travels: Sailor", "Stays ashore: Dockhand"), CrewBoarding.summary(List.of(
                new CrewBoarding.Entry(new UUID(0, 1), "Sailor", sailor),
                new CrewBoarding.Entry(new UUID(0, 2), "Dockhand", dockhand))));
    }

    @Test
    void partialOccupancyAndUnavailablePassengersCannotSilentlyBecomeAshore() {
        var partlyAboard = new Box(9.8, 101, 4, 10.4, 102.8, 4.6);
        assertEquals(CANNOT_BOARD, CrewBoarding.onlinePosition(true, HULL, partlyAboard, true));
        assertEquals(ASHORE, CrewBoarding.onlinePosition(false, HULL, partlyAboard, true));
        assertEquals(OFFLINE_ABOARD, CrewBoarding.offlinePosition(true, HULL, 2, 101, 2));
        assertEquals(ASHORE, CrewBoarding.offlinePosition(true, HULL, 20, 101, 2));
        assertEquals(UNKNOWN, CrewBoarding.offlinePosition(false, HULL, Double.NaN, 101, 2));
    }

    @Test
    void organizerCanRequireTheAshoreCrewToBoard() {
        var sailor = new PassengerManifest.Traveler(new UUID(0, 1), new Vec3d(1.5, 1, 1.5));
        var split = new PassengerManifest(List.of(sailor), List.of(new UUID(0, 2)));
        split.requireBoardingPolicy(true);
        assertThrows(IllegalStateException.class, () -> split.requireBoardingPolicy(false));
        new PassengerManifest(List.of(sailor), List.of()).requireBoardingPolicy(false);
    }
}
