package io.github.chronicle.journey;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.areas.AreaCell;
import io.github.chronicle.core.areas.AreaSnapshot;
import io.github.chronicle.core.areas.AreaSnapshotCodec;
import io.github.chronicle.core.authoring.AuthoringSite;
import io.github.chronicle.core.authoring.BlockPosition;
import io.github.chronicle.core.persistence.AtomicDataFile;
import io.github.chronicle.core.server.AreaWorldPolicies;
import io.github.chronicle.core.server.AuthoringRuntime;
import io.github.chronicle.core.server.GameSetupTools;
import io.github.chronicle.core.server.RuntimeHolds;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.Identifier;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

/**
 * Portable, authored ship blueprints. A blueprint deliberately contains no voyage journal,
 * player, cargo, discovery, or role progress. The surrounding expedition decides its new IDs.
 */
public final class ShipTemplates {
    public static final int SCHEMA = 1;
    public static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final Gson JSON = new Gson();

    private ShipTemplates() { }

    /** A ship snapshot plus ship-relative fixtures, suitable for a standalone file or scenario export. */
    public record Template(String id, String label, AreaSnapshot snapshot, Layout layout) {
        public Template {
            if (id == null || !AuthoringSite.ID.matcher(id).matches()) throw new IllegalArgumentException("Template ID is invalid.");
            if (label == null || label.isBlank() || label.length() > 80) throw new IllegalArgumentException("Template label is invalid.");
            if (snapshot == null || layout == null) throw new IllegalArgumentException("Template snapshot and layout are required.");
            var hull = snapshot.bounds();
            if (!hull.min().equals(new BlockPosition(0, 0, 0)) || hull.cells() > VesselInspection.MAX_CELLS) {
                throw new IllegalArgumentException("Ship template must use a relative hull of up to 4,096 cells.");
            }
            if (layout.stores().size() + layout.chests().size() > JourneyConfig.Vessel.MAX_STORES
                    || layout.respawns().size() > JourneyConfig.Vessel.MAX_RESPAWN_POINTS || layout.components().size() > 16) {
                throw new IllegalArgumentException("Ship template has too many fixtures.");
            }
            layout.stores().forEach(position -> requireLocal(hull, position));
            if (layout.aircraftDock() != null) {
                requireLocal(hull, layout.aircraftDock().min());
                requireLocal(hull, layout.aircraftDock().max());
            }
            for (var chest : layout.chests()) {
                requireLocal(hull, chest.min());
                if (chest.kind() != Kind.CONTAINER || !List.of("minecraft:chest", "minecraft:barrel").contains(chest.expectedBlock())) {
                    throw new IllegalArgumentException("A ship store must mark a chest or barrel.");
                }
            }
            for (var respawn : layout.respawns()) {
                var location = new AuthoringSite.Location(respawn.sourceId(), hull.dimension(), 1, respawn.x(), respawn.y(), respawn.z(),
                        respawn.yaw(), respawn.pitch());
                requireLocal(hull, new BlockPosition((int) Math.floor(location.x()), (int) Math.floor(location.y()), (int) Math.floor(location.z())));
                if (respawn.kind() != Kind.RESPAWN) throw new IllegalArgumentException("Invalid ship respawn Point.");
            }
            for (var component : layout.components()) {
                if (component.sourceId() != null) {
                    requireLocal(hull, component.min());
                    requireLocal(hull, component.max());
                }
                for (var block : component.blocks()) requireLocal(hull, block.offset());
            }
        }
    }

    /** Coordinates here are relative to the minimum corner of the hull Region. */
    public record Layout(List<BlockPosition> stores, List<Fixture> chests, List<Fixture> respawns,
                         List<Component> components, AircraftDock aircraftDock) {
        public Layout(List<BlockPosition> stores, List<Fixture> chests, List<Fixture> respawns, List<Component> components) {
            this(stores, chests, respawns, components, null);
        }
        public Layout { stores = List.copyOf(stores); chests = List.copyOf(chests); respawns = List.copyOf(respawns); components = List.copyOf(components); }
    }
    public record AircraftDock(BlockPosition min, BlockPosition max) {
        public AircraftDock {
            if (min == null || max == null || min.x() > max.x() || min.y() > max.y() || min.z() > max.z()) {
                throw new IllegalArgumentException("Invalid aircraft dock Region.");
            }
        }
    }
    public record Fixture(String sourceId, Kind kind, BlockPosition min, BlockPosition max, String expectedBlock,
                          double x, double y, double z, float yaw, float pitch) {
        public Fixture { if (sourceId == null || !AuthoringSite.ID.matcher(sourceId).matches()) throw new IllegalArgumentException("Fixture ID is invalid."); }
    }
    public enum Kind { CONTAINER, RESPAWN }
    public record Component(String label, String sourceId, BlockPosition min, BlockPosition max,
                            int minimumPercent, String replacementTag, List<JourneyConfig.RequiredBlock> blocks) {
        public Component { blocks = List.copyOf(blocks); }
    }
    /** A dry-run result for the editor. It never writes authoring sites or expedition configuration. */
    public record Preview(String templateId, AreaBounds dock, int cells, Layout layout) { }
    /** The new expedition configuration and sites created by {@link #install}. */
    public record Installation(Preview preview, JourneyConfig config, List<AuthoringSite> sites) { }

    /** Captures the configured crew hull, stripping all mutable container inventories before encoding. */
    public static Template capture(MinecraftServer server, JourneyConfig config, String id, String label) throws IOException {
        if (config == null || config.vessel() == null) throw new IllegalStateException("Register a ship Region before capturing a template.");
        var journal = Journey.requireJournal(server);
        journal.requireEmpty();
        var sites = VesselSites.sites(server);
        var bounds = VesselRegistration.current(config, sites, journal.current()).bounds();
        if (bounds.cells() > VesselInspection.MAX_CELLS) throw new IllegalArgumentException("Ship templates may cover up to 4,096 blocks.");
        VesselSites.validate(sites, config, bounds);
        return new Template(id, label, captureHull(server, bounds), layout(config, sites, bounds));
    }

    /** Checks a template against an existing empty dock Region without changing the world. */
    public static Preview preview(MinecraftServer server, Template template, AuthoringSite.Region dock) {
        var target = AreaBounds.from(dock);
        prepareWrites(server, template, target, false);
        return new Preview(template.id(), target, template.snapshot().cells(), template.layout());
    }

    /** Publishes fixtures, terrain and registration in recoverable order for a fresh expedition. */
    static Installation install(MinecraftServer server, Template template, AuthoringSite.Region dock,
                                String destination, String sitePrefix) throws IOException {
        var setup = Journey.requireSetup(server);
        var existing = setup.config();
        var target = AreaBounds.from(dock);
        var resultView = new Preview(template.id(), target, template.snapshot().cells(), template.layout());
        var storage = intentStorage(server);
        var record = storage.load();
        InstallIntent intent = record == null ? null : JSON.fromJson(new String(record, StandardCharsets.UTF_8), InstallIntent.class);
        String templateHash = TransferJournal.fingerprint(encode(template));
        boolean resume = intent != null;
        if (resume && !intent.matches(templateHash, dock, destination, sitePrefix)) {
            throw new IllegalStateException("Another ship install is incomplete. Repeat its place command with the original arguments.");
        }
        if (resume && setup.configHash().equals(intent.installedConfigHash())) {
            storage.save("null".getBytes(StandardCharsets.UTF_8));
            return new Installation(resultView, existing, List.of());
        }
        if (existing.vessel() != null || Journey.requireJournal(server).current() != null) {
            throw new IllegalStateException("Choose an expedition with no registered ship or saved voyages.");
        }
        if (resume && !setup.configHash().equals(intent.priorConfigHash())) {
            throw new IllegalStateException("Journey settings changed during ship placement. Restore the original settings before retrying.");
        }
        var island = existing.destinations().get(destination);
        if (island == null || !island.dimension().equals(dock.dimension()) || existing.bookClues().containsValue(destination)) {
            throw new IllegalArgumentException("Choose a visible starting destination in the dock Region's world.");
        }
        VesselInspection.point(island, VesselSites.sites(server));
        if (!sitePrefix.matches("[a-z][a-z0-9_]{0,40}")) throw new IllegalArgumentException("Choose a fixture prefix using up to 41 lowercase letters, digits or underscores.");
        var service = AuthoringRuntime.get(server).service();
        var proposed = fixtureSites(template, dock, sitePrefix);
        for (var site : proposed) {
            var present = service.state().sites().get(site.id());
            if (present != null && (!resume || !sameFixture(present, site))) {
                throw new IllegalStateException("Core site already exists or changed: " + site.id() + ".");
            }
        }
        var prospective = registered(existing, template, dock, destination, proposed);
        VesselReadiness.validateConfiguration(prospective.requiredComponents());
        if (prospective.finale() != null && (RouteDiscovery.clueFreePath(prospective).isEmpty()
                || prospective.returnRequired() && RouteDiscovery.clueFreeReturn(prospective).isEmpty())) {
            throw new IllegalArgumentException("Choose an initial dock with the required clue-free route to the finale and back if required.");
        }
        JourneyConfig.decode(prospective.encode());
        var writes = prepareWrites(server, template, target, resume);
        if (!resume) {
            intent = new InstallIntent(templateHash, dock.id(), dock.revision(), destination, sitePrefix, setup.configHash(), null);
            storage.save(JSON.toJson(intent).getBytes(StandardCharsets.UTF_8));
        }
        var registeredSites = new ArrayList<AuthoringSite>();
        for (var site : proposed) {
            var present = service.state().sites().get(site.id());
            registeredSites.add(present == null ? service.put(site, false) : present);
        }
        var config = registered(existing, template, dock, destination, registeredSites);
        var completed = intent.withInstalledHash(TransferJournal.fingerprint(config.encode()));
        storage.save(JSON.toJson(completed).getBytes(StandardCharsets.UTF_8));
        var world = VesselInspection.loadedWorld(server, target);
        for (var write : writes) {
            try {
                VesselTransfer.write(server, world, write.position(), write.cell());
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException malformed) {
                throw new IOException("Ship block entity could not be placed at " + write.position().toShortString(), malformed);
            }
        }
        if (!prepareWrites(server, template, target, true).isEmpty()) throw new IllegalStateException("The ship footprint was not fully placed.");
        AreaWorldPolicies.durable(server, target);
        world.save(null, true, false);
        Journey.saveSetup(server, setup.configHash(), config);
        storage.save("null".getBytes(StandardCharsets.UTF_8));
        return new Installation(resultView, config, List.copyOf(registeredSites));
    }

    /** Serializes a portable template. The Core Area snapshot codec remains the source of truth for hull bytes. */
    public static byte[] encode(Template template) {
        var encoded = AreaSnapshotCodec.encode(template.snapshot());
        var document = new Document(SCHEMA, template.id(), template.label(), Base64.getEncoder().encodeToString(encoded.bytes()), template.layout());
        byte[] bytes = JSON.toJson(document).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw new IllegalArgumentException("Ship template exceeds 8 MiB.");
        return bytes;
    }

    public static Template decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES) throw new IllegalArgumentException("Ship template size is outside limits.");
        try {
            var document = JSON.fromJson(new String(bytes, StandardCharsets.UTF_8), Document.class);
            if (document == null || document.schema != SCHEMA) throw new IllegalArgumentException("Unsupported ship template schema.");
            var snapshot = AreaSnapshotCodec.decode(Base64.getDecoder().decode(document.snapshot), null);
            return new Template(document.id, document.label, snapshot, document.layout);
        } catch (JsonParseException | IllegalArgumentException | NullPointerException malformed) {
            throw new IllegalArgumentException("Ship template is invalid.", malformed);
        }
    }

    public static void save(MinecraftServer server, Template template) throws IOException {
        var file = storage(server, template.id());
        file.load();
        file.save(encode(template));
    }

    /** Lists portable files, bundled data-pack templates and a scenario's embedded ship. */
    static List<String> catalog(MinecraftServer server) throws IOException {
        return catalog(server, templateFolder(server), "journey/ships", JourneyScenarioContent.profileTemplate() == null ? null : JourneyScenarioContent.SHIP_ID);
    }

    static List<String> catalog(MinecraftServer server, Path folder, String resourceFolder, String embeddedId) throws IOException {
        var ids = new TreeSet<String>();
        if (Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) {
            try (var files = Files.find(folder, 2, (path, attributes) -> attributes.isRegularFile()
                    && path.getFileName().toString().endsWith(".json"))) {
                files.forEach(path -> {
                    String relative = folder.relativize(path).toString();
                    String id = relative.substring(0, relative.length() - 5).replace(java.io.File.separatorChar, ':');
                    if (AuthoringSite.ID.matcher(id).matches()) ids.add(id);
                });
            } catch (java.io.UncheckedIOException unavailable) {
                throw unavailable.getCause();
            }
        }
        String directory = resourceFolder + "/";
        for (var resource : server.getResourceManager().findResources(resourceFolder, id -> id.getPath().endsWith(".json")).keySet()) {
            String path = resource.getPath();
            String id = resource.getNamespace() + ":" + path.substring(directory.length(), path.length() - 5);
            if (AuthoringSite.ID.matcher(id).matches()) ids.add(id);
        }
        if (embeddedId != null) ids.add(embeddedId);
        return List.copyOf(ids);
    }

    public static Template load(MinecraftServer server, String id) throws IOException {
        byte[] bytes = storage(server, id).load();
        Identifier resourceId = null;
        if (bytes == null && id.equals(JourneyScenarioContent.SHIP_ID)) {
            var embedded = JourneyScenarioContent.profileTemplate();
            if (embedded != null) return embedded;
        }
        if (bytes == null) {
            resourceId = templateIdentifier(id);
            var resource = server.getResourceManager().getResource(resourceId.withPath(path -> "journey/ships/" + path + ".json"));
            if (resource.isEmpty()) throw new IllegalArgumentException("No local, bundled or profile ship template named " + id + ".");
            try (var stream = resource.get().getInputStream()) {
                bytes = stream.readNBytes(MAX_BYTES + 1);
            }
        }
        var template = decode(bytes);
        if (!template.id().equals(id) && (resourceId == null || !resourceId.equals(templateIdentifier(template.id())))) {
            throw new IllegalArgumentException("The ship template ID does not match the requested ID.");
        }
        return template;
    }

    static Identifier templateIdentifier(String id) {
        return Identifier.of(id.contains(":") ? id : "chronicle_journey:" + id);
    }

    static LiteralArgumentBuilder<ServerCommandSource> commands() {
        return literal("ship-template").requires(Journey::operator)
                .then(literal("capture").then(argument("id", StringArgumentType.string()).executes(context ->
                        captureCommand(context.getSource(), StringArgumentType.getString(context, "id")))))
                .then(literal("preview").then(argument("id", StringArgumentType.string()).then(argument("dock", StringArgumentType.string())
                        .executes(context -> previewCommand(context.getSource(), StringArgumentType.getString(context, "id"), StringArgumentType.getString(context, "dock"))))))
                .then(literal("place").then(argument("id", StringArgumentType.string()).then(argument("dock", StringArgumentType.string())
                        .then(argument("destination", StringArgumentType.string()).then(argument("prefix", StringArgumentType.word())
                        .executes(context -> placeCommand(context.getSource(), StringArgumentType.getString(context, "id"),
                                StringArgumentType.getString(context, "dock"), StringArgumentType.getString(context, "destination"),
                                StringArgumentType.getString(context, "prefix"))))))));
    }

    private static int captureCommand(ServerCommandSource source, String id) {
        try {
            editing(source);
            var config = Journey.requireSetup(source.getServer()).config();
            var template = capture(source.getServer(), config, id, config.vessel() == null ? id : config.vessel().name());
            save(source.getServer(), template);
            source.sendFeedback(() -> Text.literal("Captured ship template " + id + " with " + template.snapshot().cells() + " blocks. Find it under world/chronicle/journey-ship-templates."), false);
            return 1;
        } catch (IOException | IllegalArgumentException | IllegalStateException failure) {
            source.sendError(Text.literal(JourneyNavigation.message(failure)));
            return 0;
        }
    }

    private static int previewCommand(ServerCommandSource source, String id, String dock) {
        try {
            editing(source);
            var preview = preview(source.getServer(), load(source.getServer(), id), dock(source, dock));
            source.sendFeedback(() -> Text.literal("Ship template " + id + " fits empty dock " + dock + " with " + preview.cells() + " blocks."), false);
            return 1;
        } catch (IOException | IllegalArgumentException | IllegalStateException failure) {
            source.sendError(Text.literal(JourneyNavigation.message(failure)));
            return 0;
        }
    }

    private static int placeCommand(ServerCommandSource source, String id, String dock, String destination, String prefix) {
        try {
            editing(source);
            var server = source.getServer();
            install(server, load(server, id), dock(source, dock), destination, prefix);
            source.sendFeedback(() -> Text.literal("Placed and registered ship template " + id + " at " + destination + "."), false);
            return 1;
        } catch (IOException | IllegalArgumentException | IllegalStateException failure) {
            source.sendError(Text.literal(JourneyNavigation.message(failure)));
            return 0;
        }
    }

    private static AuthoringSite.Region dock(ServerCommandSource source, String id) {
        var site = VesselSites.sites(source.getServer()).get(id);
        if (!(site instanceof AuthoringSite.Region region)) throw new IllegalArgumentException("Dock must name an existing Core Region.");
        return region;
    }
    static void editing(ServerCommandSource source) {
        String denied = GameSetupTools.guardReason(source, GameSetupTools.Guard.EDIT);
        if (denied != null) throw new IllegalStateException(denied);
        if (RuntimeHolds.reason(source.getServer()) != null) throw new IllegalStateException("Finish the active Chronicle operation before changing a ship template.");
    }

    private static AreaSnapshot captureHull(MinecraftServer server, AreaBounds bounds) {
        var world = VesselInspection.loadedWorld(server, bounds);
        var palette = new LinkedHashMap<String, Integer>();
        var entities = new LinkedHashMap<Integer, String>();
        var indices = new int[bounds.cells()];
        for (int i = 0; i < bounds.cells(); i++) {
            var pos = VesselTransfer.position(bounds, i);
            if (!VesselTransfer.supported(world.getBlockState(pos))) throw new IllegalArgumentException("Ship template contains an unsupported block at " + pos.toShortString() + ".");
            var state = world.getBlockState(pos);
            var cell = sanitize(VesselInspection.captureCell(server, world, bounds, pos, state));
            if (VesselTransfer.isVanillaSmelter(state) && state.get(net.minecraft.state.property.Properties.LIT)) {
                var json = com.google.gson.JsonParser.parseString(cell.blockStateJson()).getAsJsonObject();
                json.getAsJsonObject("Properties").addProperty("lit", "false");
                cell = new AreaCell(json.toString(), cell.blockEntityNbt());
            }
            indices[i] = palette.computeIfAbsent(cell.blockStateJson(), ignored -> palette.size());
            if (cell.blockEntityNbt() != null) entities.put(i, cell.blockEntityNbt());
        }
        var normalized = new AreaBounds("template_hull", "minecraft:overworld", 1, new BlockPosition(0, 0, 0),
                new BlockPosition(bounds.sizeX() - 1, bounds.sizeY() - 1, bounds.sizeZ() - 1));
        return new AreaSnapshot(normalized, List.copyOf(palette.keySet()), indices, entities);
    }
    static AreaCell sanitize(AreaCell cell) {
        if (cell.blockEntityNbt() == null) return cell;
        var nbt = VesselInspection.readBlockEntity(cell, BlockPos.ORIGIN);
        for (String key : List.of("Items", "LootTable", "LootTableSeed", "Book", "BookItem", "Page",
                "cooking_time_spent", "cooking_total_time", "lit_time_remaining", "lit_total_time", "RecipesUsed", "x", "y", "z")) nbt.remove(key);
        return new AreaCell(cell.blockStateJson(), nbt.toString());
    }
    private static Layout layout(JourneyConfig config, Map<String, AuthoringSite> sites, AreaBounds hull) {
        var chests = new ArrayList<Fixture>();
        for (var attachment : config.vessel().chests()) {
            var anchor = (AuthoringSite.Anchor) sites.get(attachment.id());
            chests.add(new Fixture(attachment.id(), Kind.CONTAINER, relative(anchor.position(), attachment.origin(), hull), null, anchor.expectedBlock(), 0, 0, 0, 0, 0));
        }
        var respawns = new ArrayList<Fixture>();
        for (var attachment : config.vessel().respawnPoints()) {
            var point = (AuthoringSite.Location) sites.get(attachment.id());
            var at = relative(new BlockPosition((int) Math.floor(point.x()), (int) Math.floor(point.y()), (int) Math.floor(point.z())), attachment.origin(), hull);
            respawns.add(new Fixture(attachment.id(), Kind.RESPAWN, at, null, null, point.x() - attachment.origin().x(), point.y() - attachment.origin().y(), point.z() - attachment.origin().z(), point.yaw(), point.pitch()));
        }
        var components = new ArrayList<Component>();
        for (var component : config.requiredComponents()) {
            if (component.region() == null) {
                components.add(new Component(component.label(), null, null, null, component.minimumPercent(),
                        component.replacementTag(), component.blocks()));
            } else {
                var region = (AuthoringSite.Region) sites.get(component.region().id());
                components.add(new Component(component.label(), component.region().id(), relative(region.min(), component.region().origin(), hull),
                        relative(region.max(), component.region().origin(), hull), component.minimumPercent(), component.replacementTag(), component.blocks()));
            }
        }
        var attachment = config.vessel().aircraftDock();
        AircraftDock dock = null;
        if (attachment != null) {
            var region = (AuthoringSite.Region) sites.get(attachment.id());
            dock = new AircraftDock(relative(region.min(), attachment.origin(), hull), relative(region.max(), attachment.origin(), hull));
        }
        return new Layout(config.vessel().stores(), chests, respawns, components, dock);
    }
    private static BlockPosition relative(BlockPosition position, BlockPosition origin, AreaBounds hull) {
        if (origin == null) throw new IllegalStateException("Register ship fixtures in the expedition editor before exporting the ship.");
        var result = new BlockPosition(position.x() - origin.x(), position.y() - origin.y(), position.z() - origin.z());
        requireLocal(hull, result);
        return result;
    }

    private static void requireLocal(AreaBounds hull, BlockPosition position) {
        if (position == null || position.x() < 0 || position.y() < 0 || position.z() < 0
                || position.x() >= hull.sizeX() || position.y() >= hull.sizeY() || position.z() >= hull.sizeZ()) {
            throw new IllegalArgumentException("A ship fixture is outside the hull Region.");
        }
    }
    private static List<AuthoringSite> fixtureSites(Template template, AuthoringSite.Region dock, String prefix) {
        var result = new ArrayList<AuthoringSite>();
        int serial = 1;
        for (var fixture : template.layout().chests()) result.add(new AuthoringSite.Anchor(prefix + "_store_" + serial++, dock.dimension(), 1,
                absolute(dock.min(), fixture.min()), fixture.expectedBlock()));
        serial = 1;
        for (var fixture : template.layout().respawns()) result.add(new AuthoringSite.Location(prefix + "_respawn_" + serial++, dock.dimension(), 1,
                dock.min().x() + fixture.x(), dock.min().y() + fixture.y(), dock.min().z() + fixture.z(), fixture.yaw(), fixture.pitch()));
        serial = 1;
        for (var component : template.layout().components()) {
            if (component.sourceId() != null) result.add(new AuthoringSite.Region(prefix + "_component_" + serial++, dock.dimension(), 1,
                    absolute(dock.min(), component.min()), absolute(dock.min(), component.max())));
        }
        var aircraftDock = template.layout().aircraftDock();
        if (aircraftDock != null) {
            result.add(new AuthoringSite.Region(prefix + "_aircraft", dock.dimension(), 1,
                    absolute(dock.min(), aircraftDock.min()), absolute(dock.min(), aircraftDock.max())));
        }
        return List.copyOf(result);
    }
    private static JourneyConfig registered(JourneyConfig existing, Template template, AuthoringSite.Region dock, String destination, List<AuthoringSite> sites) {
        int chestCount = template.layout().chests().size(), respawnCount = template.layout().respawns().size();
        var chests = new ArrayList<JourneyConfig.Attachment>();
        var respawns = new ArrayList<JourneyConfig.Attachment>();
        var components = new ArrayList<JourneyConfig.Component>();
        for (int i = 0; i < chestCount; i++) chests.add(new JourneyConfig.Attachment(sites.get(i).id(), sites.get(i).revision(), dock.min()));
        for (int i = 0; i < respawnCount; i++) { var site = sites.get(chestCount + i); respawns.add(new JourneyConfig.Attachment(site.id(), site.revision(), dock.min())); }
        int nextRegion = chestCount + respawnCount;
        for (var source : template.layout().components()) {
            JourneyConfig.Attachment region = null;
            if (source.sourceId() != null) {
                var site = sites.get(nextRegion++);
                region = new JourneyConfig.Attachment(site.id(), site.revision(), dock.min());
            }
            components.add(new JourneyConfig.Component(source.label(), source.blocks(), region, source.minimumPercent(), source.replacementTag()));
        }
        JourneyConfig.Attachment aircraftDock = null;
        if (template.layout().aircraftDock() != null) {
            var site = sites.get(nextRegion);
            aircraftDock = new JourneyConfig.Attachment(site.id(), site.revision(), dock.min());
        }
        var vessel = new JourneyConfig.Vessel(template.label(), destination, dock.id(), dock.revision(),
                template.layout().stores(), chests, respawns, aircraftDock);
        return new JourneyConfig(existing.destinations(), existing.routes(), components, vessel, existing.allowAshore(), existing.crewCanDepart(),
                existing.shipRespawns(), existing.bookClues(), existing.pirateShip(), existing.finiteResources(), existing.finale(), existing.returnRequired(), existing.harvestPlots());
    }
    private static BlockPosition absolute(BlockPosition origin, BlockPosition relative) {
        return new BlockPosition(origin.x() + relative.x(), origin.y() + relative.y(), origin.z() + relative.z());
    }
    static void requireShape(AreaBounds source, AreaBounds target) {
        if (source.sizeX() != target.sizeX() || source.sizeY() != target.sizeY() || source.sizeZ() != target.sizeZ()) {
            throw new IllegalArgumentException("Choose a dock Region measuring " + source.sizeX() + " x " + source.sizeY() + " x " + source.sizeZ() + " blocks (X, Y, Z).");
        }
    }
    private static List<CellWrite> prepareWrites(MinecraftServer server, Template template, AreaBounds target, boolean resume) {
        VesselTransfer.requireUnbound(server, target, target);
        return prepareWrites(server, template.snapshot(), target, resume, true);
    }
    static List<CellWrite> prepareWrites(MinecraftServer server, AreaSnapshot snapshot, AreaBounds target, boolean resume, boolean crew) {
        requireShape(snapshot.bounds(), target);
        var world = VesselInspection.loadedWorld(server, target);
        VesselInspection.requireVacantOfEntities(world, target, "Dock Region");
        AreaWorldPolicies.validate(server, target);
        var writes = new ArrayList<CellWrite>();
        boolean hasTable = false;
        for (int i = 0; i < target.cells(); i++) {
            BlockPos pos = VesselTransfer.position(target, i);
            var cell = snapshot.cell(i);
            var expected = VesselTransfer.decode(server, cell);
            hasTable |= expected.isOf(Blocks.CARTOGRAPHY_TABLE);
            if (!(crew ? VesselTransfer.supported(expected) : PiratePortableTemplates.supported(expected))
                    || expected.hasBlockEntity() != (cell.blockEntityNbt() != null)) {
                throw new IllegalArgumentException("Unsupported ship block at " + pos.toShortString() + ".");
            }
            var live = world.getBlockState(pos);
            var liveNbt = world.getBlockEntity(pos);
            var normalized = canonicalCell(server, pos, cell);
            boolean empty = live.isAir() && liveNbt == null;
            if (empty && expected.isAir()) continue;
            if (!empty) {
                if (resume && live.equals(expected) && sameEntity(server, pos, liveNbt, normalized)) continue;
                throw new IllegalStateException("Dock Region is occupied at " + pos.toShortString() + ".");
            }
            var before = VesselInspection.captureCell(server, world, target, pos, live);
            AreaWorldPolicies.validateCell(world, pos, before, normalized);
            writes.add(new CellWrite(pos, normalized));
        }
        if (crew && !hasTable) throw new IllegalArgumentException("Place a navigation table in the ship before capturing a reusable template.");
        return writes;
    }

    private static AreaCell canonicalCell(MinecraftServer server, BlockPos pos, AreaCell cell) {
        if (cell.blockEntityNbt() == null) return cell;
        var data = VesselInspection.readBlockEntity(sanitize(cell), pos);
        var entity = BlockEntity.createFromNbt(pos, VesselTransfer.decode(server, cell), data, server.getRegistryManager());
        if (entity == null) throw new IllegalArgumentException("Ship template has an incompatible block entity at " + pos.toShortString() + ".");
        return new AreaCell(cell.blockStateJson(), entity.createNbtWithIdentifyingData(server.getRegistryManager()).toString());
    }

    private static boolean sameEntity(MinecraftServer server, BlockPos pos, BlockEntity live, AreaCell expected) {
        var data = VesselInspection.readBlockEntity(expected, pos);
        return live == null ? data == null : live.createNbtWithIdentifyingData(server.getRegistryManager()).equals(data);
    }

    record CellWrite(BlockPos position, AreaCell cell) {}

    private static AtomicDataFile storage(MinecraftServer server, String id) {
        if (!AuthoringSite.ID.matcher(id).matches()) throw new IllegalArgumentException("Template ID is invalid.");
        return new AtomicDataFile(templateFolder(server).resolve(id.replace(':', '/') + ".json"), MAX_BYTES);
    }
    private static Path templateFolder(MinecraftServer server) {
        return server.getSavePath(WorldSavePath.ROOT).resolve("chronicle").resolve("journey-ship-templates");
    }
    private static AtomicDataFile intentStorage(MinecraftServer server) {
        return new AtomicDataFile(server.getSavePath(WorldSavePath.ROOT).resolve("chronicle").resolve("journey-ship-install.json"), 4096);
    }
    static boolean sameFixture(AuthoringSite actual, AuthoringSite intended) {
        return switch (actual) {
            case AuthoringSite.Anchor anchor -> intended instanceof AuthoringSite.Anchor target && anchor.dimension().equals(target.dimension()) && anchor.position().equals(target.position()) && anchor.expectedBlock().equals(target.expectedBlock());
            case AuthoringSite.Location point -> intended instanceof AuthoringSite.Location target && point.dimension().equals(target.dimension()) && point.x() == target.x() && point.y() == target.y() && point.z() == target.z() && point.yaw() == target.yaw() && point.pitch() == target.pitch();
            case AuthoringSite.Region region -> intended instanceof AuthoringSite.Region target && region.dimension().equals(target.dimension()) && region.min().equals(target.min()) && region.max().equals(target.max());
        };
    }
    private record Document(int schema, String id, String label, String snapshot, Layout layout) { }
    private record InstallIntent(String templateHash, String dock, long dockRevision, String destination, String prefix,
                                 String priorConfigHash, String installedConfigHash) {
        boolean matches(String hash, AuthoringSite.Region region, String island, String fixturePrefix) {
            return templateHash.equals(hash) && dock.equals(region.id()) && dockRevision == region.revision()
                    && destination.equals(island) && prefix.equals(fixturePrefix);
        }

        InstallIntent withInstalledHash(String hash) {
            return new InstallIntent(templateHash, dock, dockRevision, destination, prefix, priorConfigHash, hash);
        }
    }
}
