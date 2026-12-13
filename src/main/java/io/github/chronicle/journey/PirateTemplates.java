package io.github.chronicle.journey;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.areas.AreaCell;
import io.github.chronicle.core.areas.AreaSnapshot;
import io.github.chronicle.core.areas.SnapshotRef;
import io.github.chronicle.core.authoring.AuthoringSite;
import io.github.chronicle.core.persistence.AtomicDataFile;
import io.github.chronicle.core.server.AreaChanges;
import io.github.chronicle.core.server.GameSetupTools;
import io.github.chronicle.core.server.RuntimeHolds;
import io.github.chronicle.core.server.SiteSubtypes;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.util.WorldSavePath;

/** Publishes a single blueprint reference per authoring Region. Captures never apply terrain. */
final class PirateTemplates {
    static final String SUBTYPE = "chronicle_journey:pirate_ship_template";
    private static final Gson JSON = new Gson();
    private static final int MAX_REF_BYTES = 4096;

    private PirateTemplates() {}

    static void register() {
        SiteSubtypes.register(new SiteSubtypes.Definition(SUBTYPE, "Pirate ship template",
                "Capture a reusable raider from this Region.", Set.of(SiteSubtypes.Kind.REGION), new SiteSubtypes.Handler() {
                    @Override public boolean assigned(MinecraftServer server, AuthoringSite site) {
                        try {
                            return reference(server, site.id()) != null || selected(server, site.id()) != null;
                        } catch (IOException corrupt) {
                            return true;
                        }
                    }

                    @Override public String refusal(MinecraftServer server, AuthoringSite site, boolean enabling) {
                        return !enabling && selected(server, site.id()) != null
                                ? "Choose another Region or the built-in ship before removing this template." : "";
                    }

                    @Override public SiteSubtypes.Change change(ServerCommandSource source, AuthoringSite site, boolean enabled) throws IOException {
                        if (enabled) update(source, site);
                        else {
                            var storage = storage(source.getServer(), site.id());
                            if (storage.load() != null) storage.save("null".getBytes(StandardCharsets.UTF_8));
                        }
                        return SiteSubtypes.Change.APPLIED;
                    }

                    @Override public String updateLabel() { return "Update pirate ship template"; }

                    @Override public String update(ServerCommandSource source, AuthoringSite site) throws IOException {
                        if (GameSetupTools.guardReason(source, GameSetupTools.Guard.EDIT) != null || RuntimeHolds.reason(source.getServer()) != null) {
                            throw new IllegalStateException("Enable Editing and finish pending operations before updating the pirate ship.");
                        }
                        var region = (AuthoringSite.Region) site;
                        var server = source.getServer();
                        Journey.requireJournal(server).requireEmpty();
                        var config = selected(server, region.id());
                        var design = new PirateShip.Design(new JourneyConfig.Attachment(region.id(), region.revision()),
                                config == null ? List.of() : config.guards(), List.of(), null);
                        capture(server, region, design);
                        return "Pirate ship template updated.";
                    }
                }));
    }

    static SnapshotRef reference(MinecraftServer server, String region) throws IOException {
        var data = storage(server, region).load();
        if (data == null) return null;
        try {
            var value = JSON.fromJson(new String(data, StandardCharsets.UTF_8), SnapshotRef.class);
            if (value != null && (!value.bounds().regionId().equals(region) || value.cells() > VesselInspection.MAX_CELLS
                    || value.encodedBytes() > PirateShip.MAX_TEMPLATE_BYTES)) {
                throw new IOException("The pirate ship blueprint reference does not match its Region.");
            }
            return value;
        } catch (JsonParseException | IllegalArgumentException malformed) {
            throw new IOException("The pirate ship blueprint reference is invalid.", malformed);
        }
    }

    static AreaSnapshot capture(MinecraftServer server, AuthoringSite.Region region, PirateShip.Design design) throws IOException {
        var bounds = AreaBounds.from(region);
        if (bounds.cells() > VesselInspection.MAX_CELLS) throw new IllegalArgumentException("The pirate ship Region may cover up to 4,096 cells.");
        var world = VesselInspection.loadedWorld(server, bounds);
        var palette = new LinkedHashMap<String, Integer>();
        var entities = new LinkedHashMap<Integer, String>();
        var indices = new int[bounds.cells()];
        var captured = new ArrayList<AreaCell>(bounds.cells());
        var cells = new java.util.HashMap<net.minecraft.block.BlockState, AreaCell>();
        for (int i = 0; i < bounds.cells(); i++) {
            var pos = VesselTransfer.position(bounds, i);
            var state = world.getBlockState(pos);
            var cell = !state.isAir() ? AreaChanges.captureCell(server, world, pos, bounds, true)
                    : cells.computeIfAbsent(state, ignored -> AreaChanges.captureCell(server, world, pos, bounds, true));
            indices[i] = palette.computeIfAbsent(cell.blockStateJson(), ignored -> palette.size());
            if (cell.blockEntityNbt() != null) entities.put(i, cell.blockEntityNbt());
            captured.add(cell);
        }
        var snapshot = new AreaSnapshot(bounds, List.copyOf(palette.keySet()), indices, entities);
        PirateShip.validateBlueprint(server, design, snapshot);
        for (int i = 0; i < bounds.cells(); i++) {
            var pos = VesselTransfer.position(bounds, i);
            var current = AreaChanges.captureCell(server, world, pos, bounds, true);
            if (!captured.get(i).equals(current)) throw new IllegalStateException("Pirate ship changed during capture at " + pos.toShortString() + ".");
        }
        publish(server, snapshot);
        return snapshot;
    }

    static void publish(MinecraftServer server, AreaSnapshot snapshot) throws IOException {
        var ref = AreaChanges.snapshots(server).put(snapshot);
        var storage = storage(server, ref.bounds().regionId());
        storage.load();
        storage.save(JSON.toJson(ref).getBytes(StandardCharsets.UTF_8));
    }

    private static AtomicDataFile storage(MinecraftServer server, String region) {
        String key = TransferJournal.fingerprint(region.getBytes(StandardCharsets.UTF_8));
        return new AtomicDataFile(server.getSavePath(WorldSavePath.ROOT).resolve("chronicle").resolve("journey-pirate-regions")
                .resolve(key + ".json"), MAX_REF_BYTES);
    }

    private static PirateShip.Design selected(MinecraftServer server, String region) {
        var design = Journey.pirateDesign(server);
        return design != null && design.region().id().equals(region) ? design : null;
    }
}
