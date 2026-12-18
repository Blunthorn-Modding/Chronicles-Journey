package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.authoring.AuthoringSite;
import io.github.chronicle.core.server.AuthoringRuntime;
import io.github.chronicle.core.server.BookRuntime;
import io.github.chronicle.core.server.EventRuntime;
import io.github.chronicle.core.server.GameSetupTools;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;

/** Organizer-only setup using Core authoring sites and a revision-checked campaign file. */
final class JourneyExpeditionEditor {
    private static final Map<ServerPlayNetworkHandler, JourneyUi.Editor> EDITORS = new HashMap<>();
    private static final Map<ServerPlayNetworkHandler, Integer> LAST_ROUTE_CHECK = new HashMap<>();

    private JourneyExpeditionEditor() {}

    static void register(java.util.function.Function<ServerCommandSource, GameSetupTools.Status> expeditionStatus) {
        for (var section : JourneyUi.Section.values()) {
            GameSetupTools.register(new GameSetupTools.Tool("chronicle_journey:" + section.id, section.label, section.description,
                    List.of(new GameSetupTools.Verb("editor", "Edit " + section.label.toLowerCase(java.util.Locale.ROOT), GameSetupTools.Guard.EDIT, false)),
                    section == JourneyUi.Section.EXPEDITION ? expeditionStatus
                            : source -> new GameSetupTools.Status(0, List.of(), Map.of()),
                    (source, verb) -> open(source, section)));
        }
    }

    private static String open(ServerCommandSource source, JourneyUi.Section section) throws IOException {
        requireEditing(source);
        var player = source.getPlayer();
        if (player == null || !ServerPlayNetworking.canSend(player, JourneyUi.View.ID)) {
            throw new IllegalStateException("Open the editor in game with the matching Journey client.");
        }
        var server = source.getServer();
        var view = view(server, UUID.randomUUID(), Journey.editorSetup(server), "", section);
        JourneyNavigation.close(player.networkHandler);
        EDITORS.put(player.networkHandler, view);
        ServerPlayNetworking.send(player, JourneyUi.View.editor(view, true));
        return "Opened " + section.label + ".";
    }

    static void close(ServerPlayNetworkHandler handler) {
        EDITORS.remove(handler);
        LAST_ROUTE_CHECK.remove(handler);
    }

    static boolean request(MinecraftServer server, ServerPlayerEntity player, JourneyUi.Request request) {
        var state = EDITORS.get(player.networkHandler);
        if (state == null || !state.token().equals(request.token())) return false;
        if (request.action() == JourneyUi.Action.CLOSE_EDITOR) {
            close(player.networkHandler);
            return true;
        }
        var source = player.getCommandSource();
        var denied = GameSetupTools.guardReason(source, GameSetupTools.Guard.EDIT);
        if (denied != null) {
            close(player.networkHandler);
            ServerPlayNetworking.send(player, JourneyUi.View.editor(new JourneyUi.Editor(state.token(), "", "", List.of(), denied, false,
                    List.of(), List.of(), state.section(), null, List.of()), false));
            return true;
        }
        if (request.action() == JourneyUi.Action.CHECK_ROUTE) {
            if (state.section() == JourneyUi.Section.EXPEDITION) checkRoute(server, player, state, request.value());
            return true;
        }
        JourneyUi.Editor view;
        try {
            var setup = Journey.editorSetup(server);
            if (!state.revision().equals(setup.configHash())) {
                throw new IllegalStateException("Another editor saved the expedition. Reopen to review that version.");
            }
            view = switch (request.action()) {
                case SAVE -> save(server, state, setup, request.value());
                case REFRESH -> view(server, state.token(), setup, "", state.section());
                case CAPTURE_SHIP, PREVIEW_SHIP, PLACE_SHIP -> editTemplate(source, state, setup, request);
                case BIND_LOOT, CLEAR_LOOT -> {
                    if (state.section() != JourneyUi.Section.PIRATES || setup.config() == null) {
                        throw new IllegalStateException("Open Pirate ship setup to edit pirate loot.");
                    }
                    Journey.requireJournal(server).requireEmpty();
                    String notice = PirateFixtures.edit(source, setup.config().pirateShip(), request.action(), request.value());
                    yield view(server, state.token(), setup, notice, state.section());
                }
                default -> throw new IllegalArgumentException("Unknown setup action.");
            };
            EDITORS.put(player.networkHandler, view);
        } catch (IllegalArgumentException | IllegalStateException | IOException failure) {
            view = new JourneyUi.Editor(state.token(), state.revision(), state.config(), state.sites(), JourneyNavigation.message(failure), true,
                    state.discoveryChoices(), state.books(), state.section(), state.pirates(), state.shipTemplates());
        }
        ServerPlayNetworking.send(player, JourneyUi.View.editor(view, false));
        return true;
    }

    private static JourneyUi.Editor editTemplate(ServerCommandSource source, JourneyUi.Editor state, Journey.Setup setup,
                                                 JourneyUi.Request request) throws IOException {
        if (state.section() == JourneyUi.Section.PIRATES) return editPirateTemplate(source,state,setup,request);
        if (state.section() != JourneyUi.Section.VESSEL) throw new IllegalStateException("Open Ship setup to manage templates.");
        ShipTemplates.editing(source);
        var server = source.getServer();
        if (request.action() == JourneyUi.Action.CAPTURE_SHIP) {
            var config = Journey.requireSetup(server).config();
            if (config.vessel() == null) throw new IllegalStateException("Save a registered ship before capturing a template.");
            String id = request.value();
            if (ShipTemplates.catalog(server).contains(id)) throw new IllegalArgumentException("Choose a new template ID. That ID already exists.");
            var template = ShipTemplates.capture(server, config, id, config.vessel().name());
            ShipTemplates.save(server, template);
            return view(server, state.token(), setup, "Captured ship template " + id + ".", state.section());
        }
        var placement = JourneyUi.ShipPlacement.decode(request.value());
        var site = VesselSites.sites(server).get(placement.dock());
        if (!(site instanceof AuthoringSite.Region dock) || dock.revision() != placement.revision()) {
            throw new IllegalArgumentException("Choose a current Core dock Region. Refresh templates if the Region changed.");
        }
        var template = ShipTemplates.load(server, placement.template());
        if (request.action() == JourneyUi.Action.PREVIEW_SHIP) {
            var preview = ShipTemplates.preview(server, template, dock);
            var size = template.snapshot().bounds();
            String message = template.label() + " fits " + dock.id() + " (" + size.sizeX() + " x " + size.sizeY() + " x " + size.sizeZ()
                    + "). Stores: " + (preview.layout().stores().size() + preview.layout().chests().size()) + ", respawn Points: "
                    + preview.layout().respawns().size() + ", components: " + preview.layout().components().size() + ".";
            return view(server, state.token(), setup, message, state.section());
        }
        ShipTemplates.install(server, template, dock, placement.destination(), placement.prefix());
        return view(server, state.token(), Journey.editorSetup(server), "Placed and registered ship template " + placement.template() + ".", state.section());
    }

    private static JourneyUi.Editor editPirateTemplate(ServerCommandSource source, JourneyUi.Editor state, Journey.Setup setup,
                                                       JourneyUi.Request request) throws IOException {
        ShipTemplates.editing(source);
        var server = source.getServer();
        String notice;
        if (request.action() == JourneyUi.Action.CAPTURE_SHIP) {
            String id = request.value();
            if (PiratePortableTemplates.catalog(server).contains(id)) throw new IllegalArgumentException("Choose a new pirate template ID. That ID already exists.");
            var design = setup.config() == null ? null : setup.config().pirateShip();
            PiratePortableTemplates.save(server,PiratePortableTemplates.capture(server,design,id));
            notice = "Captured pirate ship template " + id + ".";
        } else {
            var placement = JourneyUi.ShipPlacement.decode(request.value());
            var site = VesselSites.sites(server).get(placement.dock());
            if (!(site instanceof AuthoringSite.Region region) || region.revision() != placement.revision()) {
                throw new IllegalArgumentException("Choose a current Core pirate build Region. Refresh templates if the Region changed.");
            }
            var template = PiratePortableTemplates.load(server,placement.template());
            if (request.action() == JourneyUi.Action.PREVIEW_SHIP) notice = PiratePortableTemplates.preview(server,template,region,placement.prefix());
            else {
                PiratePortableTemplates.install(source,template,region,placement.prefix());
                notice = "Placed and registered pirate ship template " + placement.template() + ".";
            }
        }
        return view(server,state.token(),Journey.editorSetup(server),notice,state.section());
    }

    private static void checkRoute(MinecraftServer server, ServerPlayerEntity player, JourneyUi.Editor state, String value) {
        int now = server.getTicks();
        var handler = player.networkHandler;
        Integer previous = LAST_ROUTE_CHECK.get(handler);
        if (previous != null && now - previous < 10) return;
        LAST_ROUTE_CHECK.put(handler, now);
        JourneyUi.RouteCheckRequest request;
        try {
            request = JourneyUi.RouteCheckRequest.decode(value);
        } catch (com.google.gson.JsonParseException invalid) {
            return;
        }
        if (request == null || request.id() == null || request.check() == null) return;
        JourneyUi.RouteCheckStatus status;
        String message;
        try {
            var setup = Journey.editorSetup(server);
            if (!state.revision().equals(setup.configHash())) {
                throw new IllegalStateException("Another editor saved the expedition. Reopen to check against that version.");
            }
            boolean ready = JourneyRouteCheck.ready(server, setup.config(), request.check());
            status = ready ? JourneyUi.RouteCheckStatus.PASSED : JourneyUi.RouteCheckStatus.WAITING;
            message = ready ? "Both berths fit the registered ship." : "Checking the route…";
        } catch (IllegalArgumentException | IllegalStateException | IOException failure) {
            status = JourneyUi.RouteCheckStatus.BLOCKED;
            message = JourneyNavigation.message(failure);
        }
        ServerPlayNetworking.send(player, new JourneyUi.RouteCheckView(state.token(), request.id(), status, message));
    }

    private static JourneyUi.Editor save(MinecraftServer server, JourneyUi.Editor state, Journey.Setup setup, String value) throws IOException {
        var previous = setup.config() == null ? JourneyConfig.empty() : setup.config();
        var draft = scope(state.section(), JourneyConfig.decode(value.getBytes(StandardCharsets.UTF_8)), previous);
        if (state.section() == JourneyUi.Section.EXPEDITION) {
            validateNoteClues(server, draft, previous);
            validateBookClues(server, draft, previous);
        }
        if (draft.finale() != null && (state.section() == JourneyUi.Section.EXPEDITION || state.section() == JourneyUi.Section.VESSEL)) {
            if (draft.bookClues().containsValue(draft.finale())) {
                throw new IllegalArgumentException("Keep the final destination visible from the start. Assign its book clue to an optional island.");
            }
            if (draft.vessel() != null && RouteDiscovery.clueFreePath(draft).isEmpty()) {
                throw new IllegalArgumentException("Add a route from the initial dock to the final destination that the crew can follow without clues.");
            }
            if (draft.returnRequired() && draft.vessel() != null) {
                if (draft.returnVoyage() == null) throw new IllegalArgumentException("Choose a final destination separate from the initial dock for a return voyage.");
                if (RouteDiscovery.clueFreeReturn(draft).isEmpty()) {
                    throw new IllegalArgumentException("Add a route back to the initial dock that the crew can follow without clues.");
                }
            }
        }
        var sites = AuthoringRuntime.get(server).service().state().sites();
        var journal = Journey.requireJournal(server);
        journal.requireEmpty();
        var evidence = journal.current();
        var captured = VesselSites.capture(server, draft, setup.config(), evidence);
        validate(captured, sites, evidence, Journey.openedClues(server));
        if (state.section() == JourneyUi.Section.PIRATES) {
            if (io.github.chronicle.core.server.RuntimeHolds.reason(server) != null) {
                throw new IllegalStateException("Finish pending operations before updating the pirate ship.");
            }
            var pirate = PirateShip.validateDesign(server, captured.pirateShip(), previous.pirateShip(), sites);
            captured = new JourneyConfig(captured.destinations(), captured.routes(), captured.requiredComponents(), captured.vessel(),
                    captured.allowAshore(), captured.crewCanDepart(), captured.shipRespawns(), captured.bookClues(), pirate,
                    captured.finiteResources(), captured.finale(), captured.returnRequired(), captured.harvestPlots());
        }
        var saved = Journey.saveSetup(server, state.revision(), captured);
        return view(server, state.token(), saved, state.section().savedNotice(), state.section());
    }

    private static JourneyConfig scope(JourneyUi.Section section, JourneyConfig edited, JourneyConfig previous) {
        var chart = section == JourneyUi.Section.EXPEDITION ? edited : previous;
        var rules = section == JourneyUi.Section.RULES ? edited : previous;
        return new JourneyConfig(chart.destinations(), chart.routes(),
                section == JourneyUi.Section.VESSEL ? edited.requiredComponents() : previous.requiredComponents(),
                section == JourneyUi.Section.VESSEL ? edited.vessel() : previous.vessel(),
                rules.allowAshore(), rules.crewCanDepart(), rules.shipRespawns(), chart.bookClues(),
                section == JourneyUi.Section.PIRATES ? edited.pirateShip() : previous.pirateShip(),
                rules.finiteResources(), chart.finale(), chart.returnRequired(), rules.harvestPlots());
    }

    private static void validate(JourneyConfig config, Map<String, AuthoringSite> sites, TransferJournal.Prepared evidence,
                                 Set<BookClueProgress.Opening> openedClues) {
        for (var destination : config.destinations().values()) {
            var site = sites.get(destination.landingPoint());
            if (!(site instanceof AuthoringSite.Location point) || !point.dimension().equals(destination.dimension())
                    || point.revision() != destination.pointRevision()) {
                throw new IllegalArgumentException(destination.label() + " needs a current Core landing Point. "
                        + Journey.landingStatus(destination, site));
            }
        }
        for (var route : config.routes()) {
            for (var supply : route.supplies()) {
                VesselSupplies.pricedAmount(supply, route.distance(), PassengerManifest.MAX_CREW);
            }
        }
        VesselReadiness.validateConfiguration(config.requiredComponents());
        ReturnHarvest.validate(config, sites);
        if (config.vessel() == null) {
            if (evidence != null && evidence.leg() != null) throw new IllegalStateException("Keep the traveled vessel registered in this expedition.");
            return;
        }
        var dock = VesselRegistration.current(config, sites, evidence);
        var clues = config.bookClues().entrySet().stream().filter(entry -> entry.getValue().equals(dock.destination())).toList();
        if (!clues.isEmpty() && clues.stream().noneMatch(entry -> openedClues.contains(
                new BookClueProgress.Opening(entry.getKey(), entry.getValue())))) {
            throw new IllegalArgumentException("The ship's current dock needs to stay visible.");
        }
        var bounds = dock.bounds();
        if (config.pirateShip() != null && sites.get(config.pirateShip().region().id()) instanceof AuthoringSite.Region pirateRegion
                && VesselInspection.overlaps(bounds, AreaBounds.from(pirateRegion))) {
            throw new IllegalArgumentException("The pirate ship Region overlaps the crew ship. Choose a separate Region.");
        }
        if (bounds.cells() > VesselInspection.MAX_CELLS) throw new IllegalArgumentException("The ship Region may cover up to 4,096 blocks.");
        for (var store : config.vessel().stores()) requireInside(bounds, store.x(), store.y(), store.z(), "Supply store");
        for (var component : config.requiredComponents()) {
            for (var block : component.blocks()) {
                var offset = block.offset();
                requireInside(bounds, offset.x(), offset.y(), offset.z(), component.label());
            }
        }
    }

    private static void validateNoteClues(MinecraftServer server, JourneyConfig draft, JourneyConfig previous) {
        var known = new HashSet<JourneyConfig.Discovery>();
        if (previous != null) {
            for (var destination : previous.destinations().values()) {
                for (var note : destination.notes()) known.add(note.discovery());
            }
        }
        // Existing notes can keep their clue after the organizer archives a Core Event or book.
        for (var choice : discoveryChoices(server)) known.add(new JourneyConfig.Discovery(choice.event(), choice.book()));
        for (var destination : draft.destinations().values()) {
            for (var note : destination.notes()) {
                if (!known.contains(note.discovery())) {
                    throw new IllegalArgumentException(destination.label() + " has a note whose book clue is unavailable.");
                }
            }
        }
    }

    private static void validateBookClues(MinecraftServer server, JourneyConfig draft, JourneyConfig previous) {
        var oldClues = previous == null ? Map.<String, String>of() : previous.bookClues();
        for (var entry : draft.bookClues().entrySet()) {
            if (!entry.getValue().equals(oldClues.get(entry.getKey())) && !BookRuntime.books(server).containsKey(entry.getKey())) {
                throw new IllegalArgumentException("Choose an existing Books & Lore book for this clue.");
            }
        }
    }

    private static void requireInside(AreaBounds bounds, int x, int y, int z, String label) {
        if (x >= bounds.sizeX() || y >= bounds.sizeY() || z >= bounds.sizeZ()) {
            throw new IllegalArgumentException(label + " offset " + x + ", " + y + ", " + z + " is outside the vessel.");
        }
    }

    private static JourneyUi.Editor view(MinecraftServer server, UUID token, Journey.Setup setup, String notice, JourneyUi.Section section) {
        var config = setup.config() == null ? JourneyConfig.empty() : setup.config();
        var sites = AuthoringRuntime.get(server).service().state().sites().values().stream()
                .filter(site -> !(site instanceof AuthoringSite.Anchor anchor) || VesselSites.container(anchor))
                .filter(site -> site.dimension().length() <= 128)
                .sorted(Comparator.comparing(AuthoringSite::id))
                .map(site -> new JourneyUi.Site(site.id(), site.dimension(), site.revision(), switch (site) {
                    case AuthoringSite.Location ignored -> JourneyUi.SiteKind.POINT;
                    case AuthoringSite.Region ignored -> JourneyUi.SiteKind.REGION;
                    case AuthoringSite.Anchor ignored -> JourneyUi.SiteKind.CONTAINER;
                })).toList();
        var pirates = section == JourneyUi.Section.PIRATES ? PirateFixtures.view(server, config.pirateShip()) : null;
        List<String> templates = List.of();
        if (section == JourneyUi.Section.VESSEL || section == JourneyUi.Section.PIRATES) {
            try {
                templates = section == JourneyUi.Section.PIRATES ? PiratePortableTemplates.catalog(server) : ShipTemplates.catalog(server);
            } catch (IOException | java.io.UncheckedIOException unavailable) {
                if (notice.isBlank()) notice = "Cannot read ship templates: " + JourneyNavigation.message(unavailable);
            }
        }
        return new JourneyUi.Editor(token, setup.configHash(), new String(config.encode(), StandardCharsets.UTF_8), sites, notice, true,
                discoveryChoices(server), books(server), section, pirates, templates);
    }

    private static List<JourneyUi.LoreBook> books(MinecraftServer server) {
        try {
            return BookRuntime.books(server).values().stream()
                    .sorted(Comparator.comparing(io.github.chronicle.core.books.BookDefinition::title, String.CASE_INSENSITIVE_ORDER)
                            .thenComparing(io.github.chronicle.core.books.BookDefinition::id))
                    .map(book -> new JourneyUi.LoreBook(book.id(), book.title(), book.author())).toList();
        } catch (IllegalStateException unavailable) {
            return List.of();
        }
    }
    private static List<JourneyUi.DiscoveryChoice> discoveryChoices(MinecraftServer server) {
        try {
            var books = BookRuntime.books(server);
            return EventRuntime.configurations(server).values().stream()
                    .filter(event -> event.enabled() && RouteDiscovery.isBookEvent(event)
                            && event.definition().id().length() <= 128 && event.source().target().length() <= 128
                            && books.containsKey(event.source().target()))
                    .sorted(Comparator.comparing(event -> event.definition().label(), String.CASE_INSENSITIVE_ORDER))
                    .map(event -> {
                        var book = books.get(event.source().target());
                        return new JourneyUi.DiscoveryChoice(event.definition().id(), event.definition().label(), book.id(), book.title(),
                                event.source().type().equals("chronicle_core:book_opened"));
                    }).toList();
        } catch (IllegalStateException unavailable) {
            return List.of();
        }
    }

    private static void requireEditing(ServerCommandSource source) {
        var denied = GameSetupTools.guardReason(source, GameSetupTools.Guard.EDIT);
        if (denied != null) throw new IllegalStateException(denied);
    }
}
