package io.github.chronicle.journey;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class AircraftReviewTest {
    @Test
    void settlingOnTheDeckKeepsTheReviewButChangingFuelOrParkingCellDoesNot() {
        var id = UUID.randomUUID();
        var first = new DeckCargo(id, "immersive_aircraft:biplane", 4.5, 1, 4.5,
                "{Fuel0:200,VehicleHealth:12.0f,Pos:[4.5d,1.0d,4.5d],Rotation:[0.0f,0.0f],OnGround:0b}");
        var settled = new DeckCargo(id, first.type(), 4.502, 1, 4.501,
                "{Fuel0:200,VehicleHealth:12.0f,Pos:[4.502d,1.0d,4.501d],Rotation:[0.1f,-4.0f],OnGround:1b}");
        assertEquals(DeckTransfer.forReview(first), DeckTransfer.forReview(settled));
        assertNotEquals(DeckTransfer.forReview(first), DeckTransfer.forReview(
                new DeckCargo(id, first.type(), 4.5, 1, 4.5, first.nbt().replace("200", "199"))));
        assertNotEquals(DeckTransfer.forReview(first), DeckTransfer.forReview(
                new DeckCargo(id, first.type(), 5.5, 1, 4.5, first.nbt())));
    }
}
