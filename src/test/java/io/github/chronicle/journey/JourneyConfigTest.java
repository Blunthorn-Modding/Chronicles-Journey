package io.github.chronicle.journey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chronicle.core.authoring.AuthoringSite;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class JourneyConfigTest {
    private static final String VALID = """
            {"schema":1,"destinations":[
              {"id":"sky_dock","label":"Sky Dock","dimension":"minecraft:overworld","landingPoint":"dock","pointRevision":1},
              {"id":"isles","label":"Verdant Isles","dimension":"journey:isles","landingPoint":"isles_dock","pointRevision":2}
            ],"routes":[
              {"id":"outbound","from":"sky_dock","to":"isles","costs":[{"item":"minecraft:coal","count":16}]},
              {"id":"return","from":"isles","to":"sky_dock","costs":[{"item":"minecraft:coal","count":12}]}
            ]}
            """;

    @Test
    void keepsDirectionAndExactPhysicalCostsIndependentOfSession() {
        JourneyConfig config = decode(VALID);
        assertEquals(2, config.destinations().size());
        assertEquals("journey:isles", config.destinations().get("isles").dimension());
        assertEquals("sky_dock", config.routes().get(0).from());
        assertEquals("sky_dock", config.routes().get(1).to());
        assertEquals(Map.of("minecraft:coal", 16), config.routes().get(0).costs());
        assertEquals(Map.of("minecraft:coal", 12), config.routes().get(1).costs());
    }

    @Test
    void refusesInvalidRoutesAndAmbiguousCosts() {
        assertThrows(IllegalArgumentException.class, () -> decode(VALID.replace("\"to\":\"isles\"", "\"to\":\"missing\"")));
        assertThrows(IllegalArgumentException.class, () -> decode(VALID.replace("\"to\":\"isles\"", "\"to\":\"sky_dock\"")));
        assertThrows(IllegalArgumentException.class, () -> decode(VALID.replace("\"count\":16", "\"count\":1.6")));
        assertThrows(IllegalArgumentException.class, () -> decode(VALID.replace("\"count\":16", "\"count\":0")));
        assertThrows(IllegalArgumentException.class, () -> decode(VALID.replace("{\"item\":\"minecraft:coal\",\"count\":16}",
                "{\"item\":\"minecraft:coal\",\"count\":16},{\"item\":\"minecraft:coal\",\"count\":12}")));
        assertThrows(IllegalArgumentException.class, () -> decode(VALID.replace("\"id\":\"return\"", "\"id\":\"outbound\"")));
    }

    @Test
    void refusesDuplicateOrUnknownFieldsAndUnsupportedSchema() {
        assertThrows(IllegalArgumentException.class, () -> decode(VALID.replace("\"schema\":1", "\"schema\":1,\"schema\":1")));
        assertThrows(IllegalArgumentException.class, () -> decode(VALID.replace("\"schema\":1", "\"schema\":2")));
        assertThrows(IllegalArgumentException.class, () -> decode(VALID.replace("\"schema\":1", "\"schema\":1,\"session\":3")));
        assertThrows(IllegalArgumentException.class, () -> JourneyConfig.decode(new byte[] {(byte) 0xc3}));
        assertThrows(IllegalArgumentException.class, () -> JourneyConfig.decode(new byte[JourneyConfig.MAX_BYTES + 1]));
    }

    @Test
    void distinguishesMissingMovedAndCrossWorldLandingPoints() {
        var destination = decode(VALID).destinations().get("isles");
        assertTrue(Journey.landingStatus(destination, null).startsWith("Missing"));
        var stale = new AuthoringSite.Location("isles_dock", "journey:isles", 3, 0, 100, 0, 0, 0);
        assertTrue(Journey.landingStatus(destination, stale).startsWith("Landing Point changed"));
        var otherWorld = new AuthoringSite.Location("isles_dock", "minecraft:overworld", 2, 0, 100, 0, 0, 0);
        assertTrue(Journey.landingStatus(destination, otherWorld).contains("another world"));
        var current = new AuthoringSite.Location("isles_dock", "journey:isles", 2, 0, 100, 0, 0, 0);
        assertTrue(Journey.landingStatus(destination, current).startsWith("Landing Point matches"));
    }

    private static JourneyConfig decode(String content) {
        return JourneyConfig.decode(content.getBytes(StandardCharsets.UTF_8));
    }
}
