package io.github.chronicle.journey;

import com.google.gson.JsonObject;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.github.chronicle.core.books.BookConfig;
import io.github.chronicle.core.persistence.AtomicDataFile;
import io.github.chronicle.core.scenario.ScenarioContentJson;
import io.github.chronicle.core.scenario.ScenarioDraftStore;
import io.github.chronicle.core.scenario.ScenarioProfile;
import io.github.chronicle.core.scenario.ScenarioProfileStore;
import io.github.chronicle.core.server.GameSetupTools;
import io.github.chronicle.core.server.ScenarioAuthoringProfiles;
import io.github.chronicle.core.server.ScenarioContentRuntime;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.text.Text;

import static net.minecraft.server.command.CommandManager.literal;

/** Adds authored Journey settings and the optional starting ship to Core scenario exports. */
final class JourneyScenarioContent {
    static final String MECHANICS = "chronicle_journey:mechanics";
    static final String SHIP_ID = "expedition_ship";
    static final String PIRATE_ID = "expedition_pirate_ship";
    private static final String SECTION = "chronicle_journey:expedition";
    private static final String FILE = "journey-expedition.json";
    private static final int MAX_BYTES = 2 * 1024 * 1024;

    private JourneyScenarioContent() {}

    static LiteralArgumentBuilder<ServerCommandSource> commands(String scenario) {
        return literal("expedition-profile").requires(Journey::operator)
                .then(literal("export").executes(context -> exportProfile(context.getSource(), scenario)));
    }

    private static int exportProfile(ServerCommandSource source, String scenario) {
        String denied = GameSetupTools.guardReason(source, GameSetupTools.Guard.EDIT);
        if (denied != null) {
            source.sendError(Text.literal(denied));
            return 0;
        }
        try {
            var root = ScenarioAuthoringProfiles.chronicleConfig();
            var content = new ScenarioDraftStore(root, scenario).load()
                    .orElseThrow(() -> new IllegalStateException("Export Chronicle Journey in Core's Scenario content first."));
            if (!content.extensions().containsKey(SECTION)) throw new IllegalStateException("Export a configured Journey expedition first.");
            decode(content.extensions().get(SECTION));
            var identity = UUID.nameUUIDFromBytes(ScenarioContentJson.encode(content).getBytes(StandardCharsets.UTF_8));
            var profile = new ScenarioProfile(identity, "Chronicle Journey", Set.of(MECHANICS), content);
            var path = new ScenarioProfileStore(root).export(profile);
            source.sendFeedback(() -> Text.literal("Exported the Journey server profile to " + path + "."), false);
            return 1;
        } catch (IOException | IllegalArgumentException | IllegalStateException failure) {
            source.sendError(Text.literal("Could not export the Journey profile. " + failure.getMessage()));
            return 0;
        }
    }

    static void register(String scenario) {
        ScenarioContentRuntime.registerScenario(scenario, "Chronicle Journey", MECHANICS);
        ScenarioContentRuntime.registerExtension(SECTION, new ScenarioContentRuntime.ExtensionAdapter() {
            @Override
            public void validate(String json) throws IOException {
                decode(json);
            }

            @Override
            public String capture(MinecraftServer server) throws IOException {
                if (!Journey.mechanicsEnabled()) return null;
                var config = Journey.editorSetup(server).config();
                if (config == null) return null;
                var template = config.vessel() == null ? null : ShipTemplates.capture(server, config, SHIP_ID, config.vessel().name());
                var pirate = config.pirateShip() == null ? null : PiratePortableTemplates.capture(server, config.pirateShip(), PIRATE_ID);
                var portable = new JourneyConfig(config.destinations(), config.routes(), List.of(), null, config.allowAshore(),
                        config.crewCanDepart(), config.shipRespawns(), config.bookClues(), null, config.finiteResources(),
                        config.finale(), config.returnRequired(), config.harvestPlots());
                var content = new JsonObject();
                content.addProperty("schema", 2);
                // Core's profile envelope omits JSON nulls. Keep Journey's exact settings schema in a string.
                content.addProperty("settings", new String(portable.encode(), StandardCharsets.UTF_8));
                content.addProperty("ship", template == null ? "" : Base64.getEncoder().encodeToString(ShipTemplates.encode(template)));
                content.addProperty("pirateShip", pirate == null ? "" : Base64.getEncoder().encodeToString(PiratePortableTemplates.encode(pirate)));
                String json = content.toString();
                if (json.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
                    throw new IOException("The Journey scenario export exceeds Core's 2 MiB limit. Export the ship template separately.");
                }
                return json;
            }

            @Override
            public void initialize(Path directory, String initial, boolean legacy) throws IOException {
                if (initial == null) return;
                decode(initial);
                var storage = new AtomicDataFile(directory.resolve(FILE), MAX_BYTES);
                if (storage.load() == null) storage.save(initial.getBytes(StandardCharsets.UTF_8));
            }

            @Override
            public void verify(Path directory) throws IOException {
                byte[] bytes = new AtomicDataFile(directory.resolve(FILE), MAX_BYTES).load();
                if (bytes != null) decode(new String(bytes, StandardCharsets.UTF_8));
                else if (ScenarioAuthoringProfiles.active().map(profile -> profile.content().extensions().containsKey(SECTION)).orElse(false)) {
                    throw new IOException("The installed Journey expedition settings are missing from the scenario profile catalogs.");
                }
            }
        });
    }

    static JourneyConfig initialSettings() throws IOException {
        var section = profileSection();
        return section == null ? null : section.settings();
    }

    static ShipTemplates.Template profileTemplate() throws IOException {
        var section = profileSection();
        return section == null ? null : section.ship();
    }

    static PiratePortableTemplates.Template profilePirate() throws IOException {
        var section = profileSection();
        return section == null ? null : section.pirate();
    }

    private static Section profileSection() throws IOException {
        if (ScenarioAuthoringProfiles.active().isEmpty()) return null;
        var path = ScenarioAuthoringProfiles.chronicleConfig().resolve("profile-content").resolve(FILE);
        byte[] bytes = new AtomicDataFile(path, MAX_BYTES).load();
        return bytes == null ? null : decode(new String(bytes, StandardCharsets.UTF_8));
    }

    private static Section decode(String text) throws IOException {
        try {
            var object = BookConfig.strictObject(text);
            boolean legacy = object.keySet().equals(Set.of("schema", "settings", "ship")) && object.get("schema").toString().equals("1");
            if (!legacy && (!object.keySet().equals(Set.of("schema", "settings", "ship", "pirateShip"))
                    || !object.get("schema").toString().equals("2"))) {
                throw new IllegalArgumentException("Unknown Journey expedition format.");
            }
            var settings = JourneyConfig.decode(object.get("settings").getAsString().getBytes(StandardCharsets.UTF_8));
            if (settings.vessel() != null || !settings.requiredComponents().isEmpty() || !legacy && settings.pirateShip() != null) {
                throw new IllegalArgumentException("Portable Journey settings must store ship fixtures with the template.");
            }
            String blueprint = object.get("ship").getAsString();
            var ship = blueprint.isEmpty() ? null : ShipTemplates.decode(Base64.getDecoder().decode(blueprint));
            if (ship != null && !ship.id().equals(SHIP_ID)) throw new IllegalArgumentException("Unknown expedition ship template ID.");
            String pirateBlueprint = legacy ? "" : object.get("pirateShip").getAsString();
            var pirate = pirateBlueprint.isEmpty() ? null : PiratePortableTemplates.decode(Base64.getDecoder().decode(pirateBlueprint));
            if (pirate != null && !pirate.id().equals(PIRATE_ID)) throw new IllegalArgumentException("Unknown expedition pirate ship template ID.");
            return new Section(settings, ship, pirate);
        } catch (RuntimeException invalid) {
            throw new IOException("The Journey scenario settings or ship are invalid.", invalid);
        }
    }

    private record Section(JourneyConfig settings, ShipTemplates.Template ship, PiratePortableTemplates.Template pirate) {}
}
