package io.github.chronicle.journey;

import com.google.gson.Gson;
import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.areas.AreaSnapshot;
import io.github.chronicle.core.areas.AreaSnapshotCodec;
import io.github.chronicle.core.authoring.AuthoringSite;
import io.github.chronicle.core.authoring.BlockPosition;
import io.github.chronicle.core.loot.LootCatalog;
import io.github.chronicle.core.loot.LootType;
import io.github.chronicle.core.persistence.AtomicDataFile;
import io.github.chronicle.core.server.AreaWorldPolicies;
import io.github.chronicle.core.server.AuthoringRuntime;
import io.github.chronicle.core.server.TypedChestLoot;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import net.minecraft.block.AbstractSignBlock;
import net.minecraft.block.BarrelBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.ShulkerBoxBlock;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.util.WorldSavePath;

/** Portable copies of the published pirate design, including Core loot definitions. */
final class PiratePortableTemplates {
    private static final Gson JSON = new Gson();
    private static final int SCHEMA = 1;
    private static final String RESOURCES = "journey/pirate_ships";

    private PiratePortableTemplates() {}

    record Guard(double x, double y, double z, float yaw, float pitch) {}
    record Loot(int cell, String table) {}
    record Template(String id, AreaSnapshot snapshot, List<Guard> guards, List<Loot> loot, List<LootType> tables) {
        Template {
            if (id == null || !AuthoringSite.ID.matcher(id).matches() || snapshot == null) {
                throw new IllegalArgumentException("Choose a valid pirate template ID and hull.");
            }
            var bounds = snapshot.bounds();
            if (!bounds.min().equals(new BlockPosition(0, 0, 0)) || bounds.cells() > VesselInspection.MAX_CELLS) {
                throw new IllegalArgumentException("Pirate templates must have a relative hull of up to 4,096 cells.");
            }
            guards = List.copyOf(guards);
            loot = List.copyOf(loot);
            tables = List.copyOf(tables);
            if (guards.size() > PirateShip.MAX_GUARDS || loot.size() > bounds.cells() || tables.size() > LootCatalog.MAX_TYPES) {
                throw new IllegalArgumentException("Too many pirate template fixtures or loot tables.");
            }
            var tableIds = new HashSet<String>();
            for (var table : tables) {
                if (!table.books().isEmpty() || !tableIds.add(table.id())) throw new IllegalArgumentException("Pirate loot tables must be distinct and contain ordinary items.");
            }
            var cells = new HashSet<Integer>();
            for (var binding : loot) {
                if (binding.cell() < 0 || binding.cell() >= bounds.cells() || !cells.add(binding.cell()) || !tableIds.contains(binding.table())) {
                    throw new IllegalArgumentException("Invalid pirate loot binding.");
                }
            }
            if (!tableIds.equals(loot.stream().map(Loot::table).collect(java.util.stream.Collectors.toSet()))) {
                throw new IllegalArgumentException("Each pirate loot table must be used by a bound container.");
            }
            for (var guard : guards) {
                new AuthoringSite.Location("guard", bounds.dimension(), 1, guard.x(), guard.y(), guard.z(), guard.yaw(), guard.pitch());
                if (guard.x() < 0 || guard.x() >= bounds.sizeX() || guard.y() < 0 || guard.y() >= bounds.sizeY()
                        || guard.z() < 0 || guard.z() >= bounds.sizeZ()) throw new IllegalArgumentException("Guard Point is outside the pirate hull.");
            }
        }
    }

    static Template capture(MinecraftServer server, PirateShip.Design design, String id) throws IOException {
        if (design == null) throw new IllegalStateException("Choose and save a pirate ship Region first.");
        Journey.requireJournal(server).requireEmpty();
        var source = PirateShip.blueprint(server, design);
        var bounds = source.bounds();
        var sites = VesselSites.sites(server);
        if (!(sites.get(design.region().id()) instanceof AuthoringSite.Region region) || !bounds.matches(region)) {
            throw new IllegalStateException("Update the pirate ship template in Core Regions before exporting it.");
        }
        PirateShip.validateBlueprint(server, design, source);
        var guards = new ArrayList<Guard>();
        for (var reference : design.guards()) {
            var point = (AuthoringSite.Location) sites.get(reference.id());
            guards.add(new Guard(point.x() - bounds.min().x(), point.y() - bounds.min().y(), point.z() - bounds.min().z(), point.yaw(), point.pitch()));
        }
        var loot = new ArrayList<Loot>();
        var tables = new LinkedHashMap<String, LootType>();
        var bindings = PirateFixtures.bindings(server, bounds.dimension());
        for (int index = 0; index < source.cells(); index++) {
            var binding = bindings.get(VesselTransfer.position(bounds, index));
            if (binding == null) continue;
            var target = PirateFixtures.target(server, source, index);
            var table = TypedChestLoot.types(server).get(binding.lootType());
            if (!target.expectedBlock().equals(binding.directTarget().expectedBlock()) || binding.directBook() != null || table == null || !table.books().isEmpty()) {
                throw new IllegalStateException("Resolve the pirate loot binding at " + target.x() + " " + target.y() + " " + target.z() + " before exporting.");
            }
            loot.add(new Loot(index, table.id()));
            tables.putIfAbsent(table.id(), table);
        }
        var entities = new LinkedHashMap<Integer,String>();
        for (int index : source.blockEntities().keySet()) entities.put(index, ShipTemplates.sanitize(source.cell(index)).blockEntityNbt());
        var relative = new AreaBounds("pirate_template", "minecraft:overworld", 1, new BlockPosition(0,0,0),
                new BlockPosition(bounds.sizeX()-1, bounds.sizeY()-1, bounds.sizeZ()-1));
        return new Template(id, new AreaSnapshot(relative, source.palette(), source.paletteIndices(), entities), guards, loot, List.copyOf(tables.values()));
    }

    static byte[] encode(Template template) {
        byte[] hull = AreaSnapshotCodec.encode(template.snapshot()).bytes();
        if (hull.length > PirateShip.MAX_TEMPLATE_BYTES) throw new IllegalArgumentException("Pirate template hull exceeds 1 MiB.");
        var document = new Document(SCHEMA, template.id(), Base64.getEncoder().encodeToString(hull), template.guards(), template.loot(), template.tables());
        byte[] bytes = JSON.toJson(document).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > ShipTemplates.MAX_BYTES) throw new IllegalArgumentException("Pirate template exceeds 8 MiB.");
        return bytes;
    }

    static Template decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > ShipTemplates.MAX_BYTES) throw new IllegalArgumentException("Pirate template size is outside limits.");
        try {
            var doc = JSON.fromJson(new String(bytes, StandardCharsets.UTF_8), Document.class);
            if (doc == null || doc.schema() != SCHEMA) throw new IllegalArgumentException("Unsupported pirate template schema.");
            byte[] hull = Base64.getDecoder().decode(doc.snapshot());
            if (hull.length > PirateShip.MAX_TEMPLATE_BYTES) throw new IllegalArgumentException("Pirate template hull exceeds 1 MiB.");
            return new Template(doc.id(), AreaSnapshotCodec.decode(hull, null),doc.guards(),doc.loot(),doc.tables());
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("Pirate ship template is invalid.", invalid);
        }
    }

    static List<String> catalog(MinecraftServer server) throws IOException {
        return ShipTemplates.catalog(server, folder(server), RESOURCES, JourneyScenarioContent.profilePirate() == null ? null : JourneyScenarioContent.PIRATE_ID);
    }

    static void save(MinecraftServer server, Template template) throws IOException {
        var storage = storage(server, template.id());
        if (storage.load() != null) throw new IllegalArgumentException("Choose a new pirate template ID. That ID already exists.");
        storage.save(encode(template));
    }

    static Template load(MinecraftServer server, String id) throws IOException {
        byte[] bytes = storage(server,id).load();
        if (bytes != null) {
            var template = decode(bytes);
            if (!template.id().equals(id)) throw new IllegalArgumentException("Pirate template ID does not match the file name.");
            return template;
        }
        if (id.equals(JourneyScenarioContent.PIRATE_ID)) {
            var embedded = JourneyScenarioContent.profilePirate();
            if (embedded != null) return embedded;
        }
        var resourceId = ShipTemplates.templateIdentifier(id);
        var resource = server.getResourceManager().getResource(resourceId.withPath(path -> RESOURCES + "/" + path + ".json"));
        if (resource.isEmpty()) throw new IllegalArgumentException("No pirate ship template named " + id + ".");
        try (var stream = resource.get().getInputStream()) {
            var template = decode(stream.readNBytes(ShipTemplates.MAX_BYTES + 1));
            if (!resourceId.equals(ShipTemplates.templateIdentifier(template.id()))) throw new IllegalArgumentException("Pirate template ID does not match the requested ID.");
            return template;
        }
    }

    static String preview(MinecraftServer server, Template template, AuthoringSite.Region region, String prefix) throws IOException {
        var config = Journey.editorSetup(server).config();
        if (config == null) config = JourneyConfig.empty();
        plan(server,config,template,region,prefix,false);
        var size = template.snapshot().bounds();
        long cannons = java.util.stream.IntStream.range(0,template.snapshot().cells())
                .filter(index -> PirateCannon.isCannon(VesselTransfer.decode(server,template.snapshot().cell(index)))).count();
        return template.id() + " fits " + region.id() + " (" + size.sizeX() + " x " + size.sizeY() + " x " + size.sizeZ()
                + "). Cannons: " + cannons + ", loot bindings: " + template.loot().size() + ", guard Points: " + template.guards().size() + ".";
    }

    static void install(ServerCommandSource source, Template template, AuthoringSite.Region region, String prefix) throws IOException {
        ShipTemplates.editing(source);
        var server = source.getServer();
        var setup = Journey.editorSetup(server);
        var config = setup.config() == null ? JourneyConfig.empty() : setup.config();
        var storage = new AtomicDataFile(server.getSavePath(WorldSavePath.ROOT).resolve("chronicle/journey-pirate-install.json"),4096);
        byte[] bytes = storage.load();
        Intent intent = bytes == null ? null : JSON.fromJson(new String(bytes,StandardCharsets.UTF_8),Intent.class);
        String hash = TransferJournal.fingerprint(encode(template));
        boolean resume = intent != null;
        if (resume && !intent.matches(hash,region,prefix)) throw new IllegalStateException("Another pirate template placement is incomplete. Retry it with the original selections.");
        if (resume && setup.configHash().equals(intent.installedHash())) { storage.save("null".getBytes(StandardCharsets.UTF_8)); return; }
        if (resume && !setup.configHash().equals(intent.previousHash())) throw new IllegalStateException("Journey setup changed during pirate placement. Restore the original settings before retrying.");
        var plan = plan(server,config,template,region,prefix,resume);
        if (!resume) {
            intent = new Intent(hash,region.id(),region.revision(),prefix,setup.configHash(),null);
            storage.save(JSON.toJson(intent).getBytes(StandardCharsets.UTF_8));
        }
        for (var table : template.tables()) if (!TypedChestLoot.types(server).containsKey(table.id())) TypedChestLoot.createType(source,table);
        var service = AuthoringRuntime.get(server).service();
        var guards = new ArrayList<AuthoringSite>();
        for (var point : plan.guards()) {
            var existing = service.state().sites().get(point.id());
            guards.add(existing == null ? service.put(point,false) : existing);
        }
        var design = design(region,guards);
        var installed = new JourneyConfig(config.destinations(),config.routes(),config.requiredComponents(),config.vessel(),config.allowAshore(),
                config.crewCanDepart(),config.shipRespawns(),config.bookClues(),design,config.finiteResources(),config.finale(),config.returnRequired(),config.harvestPlots());
        JourneyConfig.decode(installed.encode());
        storage.save(JSON.toJson(intent.withInstalledHash(TransferJournal.fingerprint(installed.encode()))).getBytes(StandardCharsets.UTF_8));
        var target = plan.snapshot().bounds();
        var world = VesselInspection.loadedWorld(server,target);
        for (var write : plan.writes()) {
            try { VesselTransfer.write(server,world,write.position(),write.cell()); }
            catch (com.mojang.brigadier.exceptions.CommandSyntaxException invalid) { throw new IOException("Pirate block entity could not be placed at " + write.position().toShortString(),invalid); }
        }
        if (!ShipTemplates.prepareWrites(server,plan.snapshot(),target,true,false).isEmpty()) throw new IllegalStateException("Pirate template was not fully placed.");
        AreaWorldPolicies.durable(server,target);
        world.save(null,true,false);
        for (var loot : template.loot()) {
            var fixture = PirateFixtures.target(server,plan.snapshot(),loot.cell());
            var pos = VesselTransfer.position(target,loot.cell());
            if (!PirateFixtures.bindings(server,target.dimension()).containsKey(pos)) TypedChestLoot.bindAt(source,loot.table(),fixture,0);
        }
        PirateTemplates.capture(server,region,design);
        Journey.saveSetup(server,setup.configHash(),installed);
        storage.save("null".getBytes(StandardCharsets.UTF_8));
    }

    private static Plan plan(MinecraftServer server, JourneyConfig config, Template template, AuthoringSite.Region region, String prefix, boolean resume) throws IOException {
        Journey.requireJournal(server).requireEmpty();
        if (!prefix.matches("[a-z][a-z0-9_]{0,40}")) throw new IllegalArgumentException("Choose a fixture prefix using up to 41 lowercase letters, digits or underscores.");
        var target = AreaBounds.from(region);
        ShipTemplates.requireShape(template.snapshot().bounds(),target);
        if (JourneyTransit.WORLD.equals(target.dimension())) throw new IllegalArgumentException("Choose a permanent authoring Region outside the transit world.");
        if (config.vessel() != null && VesselInspection.overlaps(Journey.registeredDock(server,config).bounds(),target)) throw new IllegalStateException("Pirate Region overlaps the crew ship.");
        if (!resume && PirateTemplates.reference(server,region.id()) != null) throw new IllegalStateException("Choose a Region without an existing pirate template.");
        var snapshot = new AreaSnapshot(target,template.snapshot().palette(),template.snapshot().paletteIndices(),template.snapshot().blockEntities());
        var tables = TypedChestLoot.types(server);
        long missing = template.tables().stream().filter(table -> !tables.containsKey(table.id())).count();
        if (tables.size() + missing > LootCatalog.MAX_TYPES) throw new IllegalStateException("The imported loot tables exceed Core's table limit.");
        for (var table : template.tables()) {
            if (tables.containsKey(table.id()) && !tables.get(table.id()).equals(table)) {
                throw new IllegalStateException("Loot table " + table.id() + " already exists with different settings. Resolve its definition in Core before placing this template.");
            }
            PirateLoot.validateTable(server, table);
        }
        var allowedBindings = new HashSet<String>();
        var bindings = PirateFixtures.bindings(server,target.dimension());
        for (var loot : template.loot()) {
            var fixture = PirateFixtures.target(server,snapshot,loot.cell());
            var present = bindings.get(VesselTransfer.position(target,loot.cell()));
            // Core assigns its own persistent binding ID. The position and expected block identify the recovered fixture.
            if (present != null && resume && present.directTarget().expectedBlock().equals(fixture.expectedBlock())
                    && present.lootType().equals(loot.table()) && present.directBook() == null) {
                allowedBindings.add(present.id());
            }
        }
        VesselTransfer.requireUnbound(server,target,target,allowedBindings);
        var sites = new LinkedHashMap<>(VesselSites.sites(server));
        var guards = new ArrayList<AuthoringSite>();
        for (var guard : template.guards()) {
            var point = new AuthoringSite.Location(prefix + "_guard_" + (guards.size()+1),region.dimension(),1,
                    region.min().x()+guard.x(),region.min().y()+guard.y(),region.min().z()+guard.z(),guard.yaw(),guard.pitch());
            var present = sites.get(point.id());
            if (present != null && (!resume || !ShipTemplates.sameFixture(present,point))) throw new IllegalStateException("Core site already exists or changed: " + point.id() + ".");
            var resolved = present == null ? point : present;
            guards.add(resolved);
            sites.put(resolved.id(),resolved);
        }
        PirateShip.validateBlueprint(server,design(region,guards),snapshot,sites);
        var writes = ShipTemplates.prepareWrites(server,snapshot,target,resume,false);
        return new Plan(snapshot,guards,writes);
    }

    private static PirateShip.Design design(AuthoringSite.Region region, List<AuthoringSite> guards) {
        return new PirateShip.Design(new JourneyConfig.Attachment(region.id(),region.revision()),
                guards.stream().map(point -> new JourneyConfig.Attachment(point.id(),point.revision())).toList(),List.of());
    }

    static boolean supported(BlockState state) {
        if (!state.getFluidState().isEmpty()) return false;
        if (PirateCannon.isCannon(state)) return true;
        if (!Registries.BLOCK.getId(state.getBlock()).getNamespace().equals("minecraft")) return false;
        return !state.hasBlockEntity() || state.getBlock() instanceof ChestBlock || state.getBlock() instanceof BarrelBlock
                || state.getBlock() instanceof ShulkerBoxBlock || state.getBlock() instanceof AbstractSignBlock;
    }

    private static Path folder(MinecraftServer server) { return server.getSavePath(WorldSavePath.ROOT).resolve("chronicle/journey-pirate-templates"); }
    private static AtomicDataFile storage(MinecraftServer server,String id) {
        if (id == null || !AuthoringSite.ID.matcher(id).matches()) throw new IllegalArgumentException("Pirate template ID is invalid.");
        return new AtomicDataFile(folder(server).resolve(id.replace(':','/')+".json"),ShipTemplates.MAX_BYTES);
    }
    private record Document(int schema,String id,String snapshot,List<Guard> guards,List<Loot> loot,List<LootType> tables) {}
    private record Plan(AreaSnapshot snapshot,List<AuthoringSite> guards,List<ShipTemplates.CellWrite> writes) {}
    private record Intent(String templateHash,String region,long revision,String prefix,String previousHash,String installedHash) {
        boolean matches(String hash,AuthoringSite.Region target,String fixturePrefix) { return templateHash.equals(hash) && region.equals(target.id()) && revision == target.revision() && prefix.equals(fixturePrefix); }
        Intent withInstalledHash(String hash) { return new Intent(templateHash,region,revision,prefix,previousHash,hash); }
    }
}
