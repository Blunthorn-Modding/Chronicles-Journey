package io.github.chronicle.journey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.chronicle.core.authoring.AuthoringSite;
import io.github.chronicle.core.authoring.BlockPosition;
import java.nio.charset.StandardCharsets;
import java.util.List;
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
    private static final String COMPONENT = """
            {"label":"Engine","blocks":[{"x":0,"y":1,"z":2,"block":"minecraft:iron_block"}]}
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
        assertTrue(config.requiredComponents().isEmpty());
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
        assertThrows(IllegalArgumentException.class, () -> decode(VALID.replace("\"schema\":1", "\"schema\":3")));
        assertThrows(IllegalArgumentException.class, () -> decode("{\"destinations\":[],\"routes\":[]}"));
        assertThrows(IllegalArgumentException.class, () -> decode(VALID.replace("\"schema\":1", "\"schema\":1,\"session\":3")));
        assertThrows(IllegalArgumentException.class, () -> JourneyConfig.decode(new byte[] {(byte) 0xc3}));
        assertThrows(IllegalArgumentException.class, () -> JourneyConfig.decode(new byte[JourneyConfig.MAX_BYTES + 1]));
    }

    @Test
    void decodesRequiredBlocksRelativeToTheVesselRegion() {
        var config = decode(withComponents(COMPONENT));
        var component = config.requiredComponents().getFirst();
        assertEquals("Engine", component.label());
        assertEquals(new JourneyConfig.RequiredBlock(new BlockPosition(0, 1, 2), "minecraft:iron_block"),
                component.blocks().getFirst());
        assertEquals(config.routes(), decode(VALID).routes());
    }

    @Test
    void refusesEmptyComponentsAndAmbiguousOrInvalidOffsets() {
        assertThrows(IllegalArgumentException.class, () -> decode(withComponents(COMPONENT + "," + COMPONENT)));
        assertThrows(IllegalArgumentException.class, () -> decode(withComponents(COMPONENT.replace("\"x\":0", "\"x\":-1"))));
        assertThrows(IllegalArgumentException.class, () -> decode(withComponents(COMPONENT.replace("\"z\":2", "\"z\":512"))));
        assertThrows(IllegalArgumentException.class, () -> decode(withComponents(COMPONENT.replace(
                "\"blocks\":[{\"x\":0,\"y\":1,\"z\":2,\"block\":\"minecraft:iron_block\"}]", "\"blocks\":[]"))));
        assertThrows(IllegalArgumentException.class, () -> decode(withComponents(COMPONENT.replace("}]}",
                "},{\"x\":0,\"y\":1,\"z\":2,\"block\":\"minecraft:stone\"}]}"))));
    }

    @Test
    void schemaThreeBindsSelectedRoutesToAnExactEventAndBook() {
        String basic = withComponents(COMPONENT).replace("\"schema\":2", "\"schema\":3");
        String known = basic.replace("\"id\":\"outbound\"", """
                "id":"outbound","discovery":{"event":"journey:chart_found","book":"journey:chart"}
                """.strip());
        var routes = decode(known).routes();
        assertEquals(new JourneyConfig.Discovery("journey:chart_found", "journey:chart"), routes.getFirst().discovery());
        assertNull(routes.getLast().discovery());
        assertThrows(IllegalArgumentException.class, () -> decode(known.replace("\"schema\":3", "\"schema\":2")));
        assertThrows(IllegalArgumentException.class, () -> decode(known.replace("\"journey:chart\"", "\"*\"")));
        assertThrows(IllegalArgumentException.class, () -> decode(known.replace(",\"book\":\"journey:chart\"", "")));
    }

    @Test
    void schemaFourRegistersAnInitialRegionAndOrderedSupplyStores() {
        String config = withComponents(COMPONENT).replace("\"schema\":2", """
                "schema":4,"vessel":{"name":"Wayfarer","initialDestination":"sky_dock","region":"hull",
                  "regionRevision":2,"stores":[{"x":3,"y":1,"z":0},{"x":0,"y":1,"z":0}]}
                """.strip());
        var vessel = decode(config).vessel();
        assertEquals("sky_dock", vessel.initialDestination());
        assertEquals(2, vessel.regionRevision());
        assertEquals(java.util.List.of(new BlockPosition(3, 1, 0), new BlockPosition(0, 1, 0)), vessel.stores());
        assertThrows(IllegalArgumentException.class, () -> decode(config.replace("\"x\":3", "\"x\":0")));
        assertThrows(IllegalArgumentException.class, () -> decode(config.replace("\"initialDestination\":\"sky_dock\"",
                "\"initialDestination\":\"missing\"")));
    }

    @Test
    void schemaSevenPersistsFoodPoolPlacementPricingAndDeparturePolicy() {
        String config = """
                {"schema":7,"destinations":[
                  {"id":"sky_dock","label":"Sky Dock","dimension":"minecraft:overworld","landingPoint":"dock","pointRevision":1,"x":100,"y":200},
                  {"id":"isles","label":"Verdant Isles","dimension":"journey:isles","landingPoint":"isles_dock","pointRevision":2,"x":900,"y":700}
                ],"routes":[
                  {"id":"outbound","from":"sky_dock","to":"isles","distance":12,"costs":[
                    {"item":"minecraft:coal","count":2,"unit":"stacks","basis":"distance"},
                    {"item":"#c:foods","count":3,"unit":"items","basis":"distance_traveler"}
                  ]}
                ],"requiredComponents":[],"vessel":null,"allowAshore":false,"crewCanDepart":true}
                """;
        var decoded = decode(config);
        assertEquals(100, decoded.destinations().get("sky_dock").x());
        assertEquals(700, decoded.destinations().get("isles").y());
        assertEquals(12, decoded.routes().getFirst().distance());
        assertEquals(List.of(new JourneyConfig.Cost("minecraft:coal", 2, true, JourneyConfig.Basis.DISTANCE),
                new JourneyConfig.Cost(JourneyConfig.FOOD_POOL, 3, false, JourneyConfig.Basis.DISTANCE_TRAVELER)), decoded.routes().getFirst().supplies());
        assertEquals(Map.of("minecraft:coal", 2, JourneyConfig.FOOD_POOL, 3), decoded.routes().getFirst().costs());
        assertTrue(!decoded.allowAshore());
        assertTrue(decoded.crewCanDepart());
        assertTrue(!decoded.shipRespawns());
        assertNull(decoded.vessel());
        assertEquals(decoded, JourneyConfig.decode(decoded.encode()));
        String old = config.replace("\"schema\":7", "\"schema\":5").replace("\"#c:foods\"", "\"minecraft:bread\"").replace("\"distance_traveler\"", "\"traveler\"");
        assertEquals(decoded, decode(old));
        assertEquals(JourneyConfig.Basis.TRAVELER, decode(old.replace("minecraft:bread", "minecraft:apple"))
                .routes().getFirst().supplies().get(1).basis());
        assertEquals(JourneyConfig.Basis.TRAVELER, decode(config.replace("\"#c:foods\"", "\"minecraft:bread\"").replace("\"distance_traveler\"", "\"traveler\""))
                .routes().getFirst().supplies().get(1).basis());
        var schemaSixBread = decode(config.replace("\"schema\":7", "\"schema\":6").replace("\"#c:foods\"", "\"minecraft:bread\""));
        assertEquals(JourneyConfig.FOOD_POOL, schemaSixBread.routes().getFirst().supplies().get(1).item());
        var legacyFixedBread = decode(config.replace("\"schema\":7", "\"schema\":6").replace("\"#c:foods\"", "\"minecraft:bread\"")
                .replace("\"distance_traveler\"", "\"fixed\""));
        assertEquals("minecraft:bread", legacyFixedBread.routes().getFirst().supplies().get(1).item());
        var legacyApple = decode(config.replace("\"schema\":7", "\"schema\":6").replace("\"#c:foods\"", "\"minecraft:apple\""));
        assertEquals("minecraft:apple", legacyApple.routes().getFirst().supplies().get(1).item());
        var explicitBread = decode(config.replace("\"#c:foods\"", "\"minecraft:bread\""));
        assertEquals("minecraft:bread", explicitBread.routes().getFirst().supplies().get(1).item());
        assertThrows(IllegalArgumentException.class, () -> decode(config.replace("#c:foods", "#forge:foods")));
        assertThrows(IllegalArgumentException.class, () -> decode(config.replace("\"schema\":7", "\"schema\":6")));
    }

    @Test
    void schemaFiveRejectsInvalidEditorFieldsAndMigratesLegacyPlacement() {
        String config = """
                {"schema":5,"destinations":[
                  {"id":"sky_dock","label":"Sky Dock","dimension":"minecraft:overworld","landingPoint":"dock","pointRevision":1,"x":100,"y":200},
                  {"id":"isles","label":"Verdant Isles","dimension":"journey:isles","landingPoint":"isles_dock","pointRevision":2,"x":900,"y":700}
                ],"routes":[
                  {"id":"outbound","from":"sky_dock","to":"isles","distance":12,"costs":[
                    {"item":"minecraft:coal","count":2,"unit":"items","basis":"distance"}
                  ]}
                ],"requiredComponents":[],"vessel":null,"allowAshore":true,"crewCanDepart":false}
                """;
        assertThrows(IllegalArgumentException.class, () -> decode(config.replace("\"x\":100", "\"x\":1001")));
        assertThrows(IllegalArgumentException.class, () -> decode(config.replace("\"distance\":12", "\"distance\":0")));
        assertThrows(IllegalArgumentException.class, () -> decode(config.replace("\"basis\":\"distance\"", "\"basis\":\"crew\"")));
        assertThrows(IllegalArgumentException.class, () -> decode(config.replace("\"allowAshore\":true", "\"allowAshore\":\"true\"")));
        assertThrows(IllegalArgumentException.class, () -> decode(config.replace("\"vessel\":null", "\"vessel\":{}")));
        var legacy = decode(VALID);
        assertEquals(100, legacy.destinations().get("sky_dock").x());
        assertEquals(125, legacy.destinations().get("sky_dock").y());
        assertEquals(260, legacy.destinations().get("isles").x());
        assertEquals(125, legacy.destinations().get("isles").y());
        assertTrue(legacy.allowAshore());
        assertTrue(!legacy.crewCanDepart());
        assertTrue(new String(legacy.encode(), StandardCharsets.UTF_8).contains("\"schema\":12"));
        assertEquals(1, legacy.routes().getFirst().distance());
        assertEquals(JourneyConfig.Basis.FIXED, legacy.routes().getFirst().supplies().getFirst().basis());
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

    @Test
    void schemaEightPersistsShipFixturesWithResolvedAndDraftAttachments() {
        String config = """
                {"schema":8,"destinations":[
                  {"id":"sky_dock","label":"Sky Dock","dimension":"minecraft:overworld","landingPoint":"dock","pointRevision":1,"x":100,"y":200},
                  {"id":"isles","label":"Verdant Isles","dimension":"journey:isles","landingPoint":"isles_dock","pointRevision":2,"x":900,"y":700}
                ],"routes":[],"requiredComponents":[
                  {"label":"Engine","blocks":[],"region":{"id":"engine","revision":4,"origin":{"x":-12,"y":64,"z":24}}}
                ],"vessel":{"name":"Wayfarer","initialDestination":"sky_dock","region":"hull","regionRevision":2,
                  "stores":[{"x":3,"y":1,"z":0}],
                  "chests":[{"id":"coal_hold","revision":3,"origin":{"x":-10,"y":65,"z":25}}],
                  "respawnPoints":[{"id":"captain_bunk","revision":6,"origin":null}]
                },"allowAshore":false,"crewCanDepart":true,"shipRespawns":true}
                """;
        JourneyConfig decoded = decode(config);
        assertTrue(decoded.shipRespawns());
        assertTrue(decoded.destinations().values().stream().allMatch(destination -> destination.notes().isEmpty()));
        assertEquals(new JourneyConfig.Attachment("engine", 4, new BlockPosition(-12, 64, 24)),
                decoded.requiredComponents().getFirst().region());
        assertEquals(new JourneyConfig.Attachment("coal_hold", 3, new BlockPosition(-10, 65, 25)),
                decoded.vessel().chests().getFirst());
        assertEquals(new JourneyConfig.Attachment("captain_bunk", 6), decoded.vessel().respawnPoints().getFirst());
        assertEquals(decoded, JourneyConfig.decode(decoded.encode()));
    }

    @Test
    void schemaEightRejectsAmbiguousAndInvalidShipFixtures() {
        String config = """
                {"schema":8,"destinations":[
                  {"id":"sky_dock","label":"Sky Dock","dimension":"minecraft:overworld","landingPoint":"dock","pointRevision":1,"x":100,"y":200}
                ],"routes":[],"requiredComponents":[],"vessel":{"name":"Wayfarer","initialDestination":"sky_dock","region":"hull","regionRevision":2,
                  "stores":[],"chests":[{"id":"coal_hold","revision":3,"origin":null}],"respawnPoints":[]
                },"allowAshore":true,"crewCanDepart":false,"shipRespawns":false}
                """;
        assertThrows(IllegalArgumentException.class, () -> decode(config.replace("\"respawnPoints\":[]",
                "\"respawnPoints\":[{\"id\":\"coal_hold\",\"revision\":3,\"origin\":null},{\"id\":\"coal_hold\",\"revision\":4,\"origin\":null}]")));
        assertThrows(IllegalArgumentException.class, () -> decode(config.replace("\"origin\":null", "\"origin\":{\"x\":-0,\"y\":64,\"z\":0}")));
        assertThrows(IllegalArgumentException.class, () -> decode(config.replace("\"requiredComponents\":[]",
                "\"requiredComponents\":[{\"label\":\"Engine\",\"blocks\":[],\"region\":null}]")));
        assertThrows(IllegalArgumentException.class, () -> decode(config.replace("\"stores\":[]", "\"stores\":[{\"x\":0,\"y\":0,\"z\":0}]" )
                .replace("\"chests\":[{\"id\":\"coal_hold\",\"revision\":3,\"origin\":null}]",
                        "\"chests\":" + attachments(16))));
    }

    @Test
    void schemaNineRoundTripsNotesAndRequiresAnExactBookClue() {
        var empty = new String(decode(VALID).encode(), StandardCharsets.UTF_8);
        String note = """
                {"kind":"historical_record","title":"The old observatory","text":"Three beacons marked the passage.",
                 "discovery":{"event":"journey:found_chart","book":"journey:chart"}}
                """.strip();
        String config = empty.replaceFirst("\"notes\":\\[\\]", "\"notes\":[" + note + "]");
        var decoded = decode(config);
        assertEquals(new JourneyConfig.Note(JourneyConfig.NoteKind.HISTORICAL_RECORD, "The old observatory",
                "Three beacons marked the passage.", new JourneyConfig.Discovery("journey:found_chart", "journey:chart")),
                decoded.destinations().get("sky_dock").notes().getFirst());
        assertEquals(decoded, JourneyConfig.decode(decoded.encode()));
        assertThrows(IllegalArgumentException.class, () -> decode(config.replace("historical_record", "unsupported")));
        assertThrows(IllegalArgumentException.class, () -> decode(config.replace("{\"event\":\"journey:found_chart\",\"book\":\"journey:chart\"}", "null")));
        assertThrows(IllegalArgumentException.class, () -> decode(config.replace("Three beacons marked the passage.", "x".repeat(241))));
        assertThrows(IllegalArgumentException.class, () -> decode(config.replace(note,
                (note + ",").repeat(JourneyConfig.MAX_DESTINATION_NOTES) + note)));
    }

    @Test
    void schemaTenMarksAnExistingBookAsAnIslandClueAndRetainsOlderConfigurations() {
        String base = new String(decode(VALID).encode(), StandardCharsets.UTF_8);
        String note = "{\"book\":\"journey:chart\",\"destination\":\"isles\"}";
        String withClue = base.replace("\"bookClues\":[]", "\"bookClues\":[" + note + "]");
        var config = decode(withClue);
        assertEquals(java.util.Map.of("journey:chart", "isles"), config.bookClues());
        assertEquals(config, JourneyConfig.decode(config.encode()));
        assertThrows(IllegalArgumentException.class, () -> decode(withClue.replace("\"destination\":\"isles\"", "\"destination\":\"missing\"")));
        assertThrows(IllegalArgumentException.class, () -> decode(withClue.replace(note, note + "," + note)));
        assertTrue(decode(base.replace(",\"bookClues\":[]", "").replace(",\"danger\":null", "")
                .replace("\"schema\":12", "\"schema\":9")).bookClues().isEmpty());
    }

    @Test
    void persistsAnAuthoredPirateShipAndRejectsBadCaptureReferences() {
        var base = new String(decode(VALID).encode(), StandardCharsets.UTF_8);
        String ship = "{\"region\":{\"id\":\"raider\",\"revision\":3,\"origin\":null},"
                + "\"guards\":[{\"id\":\"guard_one\",\"revision\":4,\"origin\":null}],"
                + "\"cannons\":[{\"id\":\"cannon_one\",\"revision\":5,\"origin\":null}],"
                + "\"capture\":\"" + "a".repeat(64) + "\"}";
        String authored = base.replace("\"schema\":12", "\"schema\":13");
        authored = authored.substring(0, authored.length() - 1) + ",\"pirateShip\":" + ship + "}";
        String authoredConfig = authored;
        var config = decode(authoredConfig);
        assertEquals("raider", config.pirateShip().region().id());
        assertEquals("guard_one", config.pirateShip().guards().getFirst().id());
        assertEquals("cannon_one", config.pirateShip().cannons().getFirst().id());
        assertEquals(config, JourneyConfig.decode(config.encode()));
        var finite = decode(authoredConfig.replace("\"schema\":13", "\"schema\":14,\"finiteResources\":true"));
        assertEquals(config.pirateShip(), JourneyConfig.decode(finite.encode()).pirateShip());
        assertThrows(IllegalArgumentException.class, () -> decode(authoredConfig.replace("\"capture\":\"" + "a".repeat(64) + "\"", "\"capture\":\"bad\"")));
    }

    @Test
    void finiteResourcesKeepExistingCampaignsOptedOutAndCoverExpeditionWorlds() {
        var older = decode(withComponents(COMPONENT));
        assertFalse(older.stopsGrowthIn("minecraft:overworld"));
        assertFalse(older.stopsGrowthIn("journey:transit"));

        String base = new String(older.encode(), StandardCharsets.UTF_8);
        String enabled = base.replace("\"schema\":12", "\"schema\":14,\"pirateShip\":null,\"finiteResources\":true");
        var config = decode(enabled);
        assertEquals(config, JourneyConfig.decode(config.encode()));
        assertTrue(config.stopsGrowthIn("minecraft:overworld"));
        assertTrue(config.stopsGrowthIn("journey:isles"));
        assertTrue(config.stopsGrowthIn("journey:transit"));
        assertFalse(config.stopsGrowthIn("minecraft:the_nether"));
        assertEquals(older, decode(enabled.replace("\"finiteResources\":true", "\"finiteResources\":false")));
        assertThrows(IllegalArgumentException.class, () -> decode(enabled.replace("\"finiteResources\":true", "\"finiteResources\":\"true\"")));
    }

    @Test
    void finaleRoundTripsWithReadinessAndResourceGrowthAndRequiresAnExistingIsland() {
        var older = decode(withComponents(COMPONENT));
        assertNull(older.finale());
        String base = new String(older.encode(), StandardCharsets.UTF_8);
        String withFinale = base.replace("\"schema\":12", "\"schema\":15,\"pirateShip\":null,\"finiteResources\":true,\"finale\":\"isles\"");
        var config = decode(withFinale);
        assertEquals("isles", config.finale());
        assertEquals(older.requiredComponents(), config.requiredComponents());
        assertTrue(config.finiteResources());
        assertEquals(config, JourneyConfig.decode(config.encode()));
        assertFalse(config.returnRequired());
        var roundTrip = decode(withFinale.replace("\"schema\":15", "\"schema\":16,\"returnRequired\":true"));
        assertTrue(roundTrip.returnRequired());
        assertEquals(roundTrip, JourneyConfig.decode(roundTrip.encode()));
        assertThrows(IllegalArgumentException.class, () -> decode(withFinale.replace("\"finale\":\"isles\"", "\"finale\":\"missing\"")));
    }

    @Test
    void returnHarvestPlotsCanBeAuthoredBeforeChoosingAFinalDestination() {
        var old = decode(withComponents(COMPONENT));
        assertTrue(old.harvestPlots().isEmpty());
        String base = new String(old.encode(), StandardCharsets.UTF_8);
        String plot = "{\"region\":\"dock_wheat\",\"revision\":7}";
        String withPlots = base.replace("\"schema\":12", "\"schema\":17,\"pirateShip\":null,\"finiteResources\":true,"
                + "\"finale\":null,\"returnRequired\":false,\"harvestPlots\":[" + plot + "]");
        var configured = decode(withPlots);
        assertEquals(java.util.List.of(new JourneyConfig.HarvestPlot("dock_wheat", 7)), configured.harvestPlots());
        assertNull(configured.finale());
        assertEquals(configured, JourneyConfig.decode(configured.encode()));
        assertThrows(IllegalArgumentException.class, () -> decode(withPlots.replace(plot, plot + "," + plot)));
    }

    @Test
    void readinessSettingsRoundTripAndOlderComponentsRequireExactFullIntegrity() {
        var config = decode(withComponents("{\"label\":\"Deck\",\"blocks\":[{\"x\":0,\"y\":0,\"z\":0,\"block\":\"minecraft:oak_planks\"}]}"));
        var old = config.requiredComponents().getFirst();
        assertEquals(100, old.minimumPercent());
        assertNull(old.replacementTag());
        String encoded = new String(config.encode(), StandardCharsets.UTF_8).replace("\"minimumPercent\":100,\"replacementTag\":null",
                "\"minimumPercent\":75,\"replacementTag\":\"minecraft:planks\"");
        var current = decode(encoded);
        var deck = current.requiredComponents().getFirst();
        assertEquals(75, deck.minimumPercent());
        assertEquals("minecraft:planks", deck.replacementTag());
        assertEquals(current, JourneyConfig.decode(current.encode()));
        assertThrows(IllegalArgumentException.class, () -> decode(encoded.replace("\"minimumPercent\":75", "\"minimumPercent\":0")));
    }

    private static JourneyConfig decode(String content) {
        return JourneyConfig.decode(content.getBytes(StandardCharsets.UTF_8));
    }

    private static String withComponents(String components) {
        return VALID.replace("\"schema\":1", "\"schema\":2,\"requiredComponents\":[" + components + "]");
    }

    private static String attachments(int count) {
        return java.util.stream.IntStream.range(0, count)
                .mapToObj(index -> "{\"id\":\"store_" + index + "\",\"revision\":1,\"origin\":null}")
                .collect(java.util.stream.Collectors.joining(",", "[", "]"));
    }
}
