package io.github.chronicle.journey;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.authoring.AuthoringSite;
import io.github.chronicle.core.menu.CoreMenuModel.Fact;
import io.github.chronicle.core.persistence.AtomicDataFile;
import io.github.chronicle.core.play.EventExecution;
import io.github.chronicle.core.server.AuthoringRuntime;
import io.github.chronicle.core.server.CampaignRuntimeLifecycle;
import io.github.chronicle.core.server.Departures;
import io.github.chronicle.core.server.GameSetupTools;
import io.github.chronicle.core.server.PackagedScenarios;
import io.github.chronicle.core.server.PlayRuntime;
import io.github.chronicle.core.server.RuntimeHolds;
import java.io.IOException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.command.CommandSource;
import net.minecraft.command.argument.BlockPosArgumentType;
import net.minecraft.command.argument.UuidArgumentType;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

public final class Journey implements ModInitializer {
    private static final String SCENARIO = "chronicle_journey:scenario";
    private static final Logger LOGGER = LoggerFactory.getLogger("chronicle_journey");
    private static final Map<MinecraftServer, Setup> SETUPS = new IdentityHashMap<>();
    private static final Map<MinecraftServer, TransferJournal> JOURNALS = new IdentityHashMap<>();
    private static final Map<MinecraftServer, Admission> ADMISSION_HOLDS = new ConcurrentHashMap<>();

    @Override
    public void onInitialize() {
        if (PackagedScenarios.selected().filter(SCENARIO::equals).isEmpty()) return;
        CampaignRuntimeLifecycle.onLoad(Journey::load);
        CampaignRuntimeLifecycle.onClose(server -> {
            SETUPS.remove(server);
            JOURNALS.remove(server);
            ADMISSION_HOLDS.remove(server);
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            var transfer = literal("transfer").requires(Journey::operator)
                    .then(literal("prepare").then(captureArguments(Capture.TRANSFER)))
                    .then(literal("status").executes(context -> transferStatus(context.getSource())))
                    .then(literal("verify").then(argument("id", UuidArgumentType.uuid()).executes(context ->
                            verify(context.getSource(), UuidArgumentType.getUuid(context, "id")))))
                    .then(literal("commit").requires(Journey::consoleOperator)
                            .then(argument("id", UuidArgumentType.uuid()).executes(context ->
                                    commit(context.getSource(), UuidArgumentType.getUuid(context, "id")))))
                    .then(literal("resume").requires(Journey::consoleOperator)
                            .then(argument("id", UuidArgumentType.uuid()).executes(context ->
                                    resume(context.getSource(), UuidArgumentType.getUuid(context, "id")))))
                    .then(literal("discard").then(argument("id", UuidArgumentType.uuid()).executes(context ->
                            discard(context.getSource(), UuidArgumentType.getUuid(context, "id")))));
            dispatcher.register(literal("chronicle").then(literal("journey")
                    .then(literal("routes").executes(context -> showRoutes(context.getSource())))
                    .then(literal("boarding").requires(Journey::operator).executes(context -> boarding(context.getSource(), null))
                            .then(argument("region", StringArgumentType.string()).executes(context ->
                            boarding(context.getSource(), StringArgumentType.getString(context, "region")))))
                    .then(literal("inspect").requires(Journey::operator).then(captureArguments(Capture.INSPECT)))
                    .then(literal("passage").requires(Journey::operator).then(literal("prepare").then(captureArguments(Capture.PASSAGE)))
                            .then(literal("confirm").then(argument("id", UuidArgumentType.uuid()).executes(context ->
                                    confirmPassage(context.getSource(), UuidArgumentType.getUuid(context, "id"))))))
                    .then(transfer)));
        });
        GameSetupTools.register(new GameSetupTools.Tool("chronicle_journey:expedition", "Journey expedition",
                "Review configured routes, landing Points and loaded destination worlds.", List.of(),
                Journey::status, (source, verb) -> { throw new IllegalArgumentException("Unknown Journey action."); }));
    }

    private static int showRoutes(ServerCommandSource source) {
        var server = source.getServer();
        try {
            var player = source.getPlayer();
            if (!operator(source) && (player == null
                    || !PlayRuntime.service(server).state().participants().contains(player.getUuid())
                    || Departures.departed(server, player.getUuid()))) {
                throw new IllegalStateException("The Journey chart is available to enrolled crew.");
            }
            var config = requireSetup(server).config();
            if (config.vessel() != null) {
                var journal = requireJournal(server);
                if (journal.pendingCommit()) feedback(source, config.vessel().name() + " is in passage.");
                else {
                    var dock = registeredDock(server, config);
                    feedback(source, config.vessel().name() + " is docked at " + config.destinations().get(dock.destination()).label() + ".");
                }
            }
            var routes = RouteDiscovery.knownRoutes(config, executions(server));
            if (routes.isEmpty()) return feedback(source, "The crew has no known Journey routes.");
            var destinations = config.destinations();
            feedback(source, "Known Journey routes");
            for (var route : routes) {
                feedback(source, destinations.get(route.from()).label() + " → " + destinations.get(route.to()).label()
                        + " (" + route.id() + ")");
            }
            return 1;
        } catch (IOException | IllegalArgumentException | IllegalStateException failure) {
            return failure(source, failure);
        }
    }

    private static int boarding(ServerCommandSource source, String regionId) {
        try {
            var server = source.getServer();
            var setup = regionId == null ? requireSetup(server) : SETUPS.get(server);
            var config = setup == null ? null : setup.config();
            var vessel = config == null ? null : config.vessel();
            if (vessel != null && regionId != null) throw new IllegalArgumentException("Use boarding without a Region for the registered vessel.");
            var bounds = vessel == null ? AreaBounds.from(vesselRegion(server, regionId)) : registeredDock(server, config).bounds();
            var roster = CrewBoarding.review(server, bounds);
            String name = vessel == null ? bounds.regionId() : vessel.name();
            source.sendFeedback(() -> Text.literal("Journey boarding preview for " + name + "."), false);
            for (String line : CrewBoarding.summary(roster)) source.sendFeedback(() -> Text.literal(line), false);
            return 1;
        } catch (IOException | IllegalArgumentException | IllegalStateException failure) {
            return failure(source, failure);
        }
    }

    private static RequiredArgumentBuilder<ServerCommandSource, String> captureArguments(Capture action) {
        var region = argument("region", StringArgumentType.string()).executes(context -> capture(
                context.getSource(), StringArgumentType.getString(context, "route"),
                StringArgumentType.getString(context, "region"), action, null));
        if (action != Capture.INSPECT) region.then(argument("fuel", BlockPosArgumentType.blockPos()).executes(context -> capture(
                context.getSource(), StringArgumentType.getString(context, "route"),
                StringArgumentType.getString(context, "region"), action, BlockPosArgumentType.getBlockPos(context, "fuel"))));
        return argument("route", StringArgumentType.string()).executes(context -> capture(context.getSource(),
                StringArgumentType.getString(context, "route"), null, action, null)).suggests((context, builder) -> {
            var server = context.getSource().getServer();
            Setup setup = SETUPS.get(server);
            var routes = setup == null || setup.config() == null ? List.<JourneyConfig.Route>of()
                    : RouteDiscovery.knownRoutes(setup.config(), executions(server));
            return CommandSource.suggestMatching(routes.stream().map(JourneyConfig.Route::id)
                    .map(StringArgumentType::escapeIfRequired), builder);
        }).then(region);
    }

    private static int capture(ServerCommandSource source, String route, String region, Capture action, BlockPos fuel) {
        MinecraftServer server = source.getServer();
        try {
            Setup setup = requireSetup(server);
            var config = setup.config();
            var selectedRoute = knownRoute(server, config, route);
            TransferJournal journal = action == Capture.INSPECT ? null : requireJournal(server);
            if (journal != null) journal.requireEmpty();
            var bounds = sourceBounds(server, config, selectedRoute, region);
            List<CrewBoarding.Entry> roster = List.of();
            PassengerManifest passengers = null;
            if (action == Capture.PASSAGE) {
                VesselTransfer.requirePassengerPilot(server);
                roster = CrewBoarding.review(server, bounds);
                passengers = CrewBoarding.manifest(server, bounds, roster);
            }
            var evidence = inspect(server, config, selectedRoute, bounds, passengers);
            var components = config.requiredComponents();
            if (journal == null) {
                feedback(source, evidence.summary());
                if (!components.isEmpty()) {
                    var problems = VesselReadiness.problems(evidence.source(), components);
                    if (problems.isEmpty()) feedback(source, "All " + components.size() + " required components are ready.");
                    for (String problem : problems) feedback(source, "Vessel readiness blocked. " + problem);
                }
                return 1;
            }
            VesselReadiness.requireReady(evidence.source(), components);
            var costs = selectedRoute.costs();
            var stores = stores(config, bounds, fuel, costs.isEmpty());
            var supplies = VesselSupplies.quote(server, evidence, costs, stores);
            var leg = config.vessel() == null ? null : new TransferJournal.Leg(selectedRoute.from(), selectedRoute.to());
            var draft = journal.prepare(route, setup.configHash(), supplies.evidence(), stores, passengers, leg);
            String quote = costs.isEmpty() ? "Free route." : "Arrival cost: " + costs.entrySet().stream()
                    .map(item -> item.getValue() + " " + item.getKey()).collect(Collectors.joining(", ")) + ".";
            feedback(source, "Prepared Journey " + (passengers == null ? "transfer " : "passage ") + draft.id() + ". " + quote
                    + (passengers == null ? " The vessel stays in place." : ""));
            for (var total : supplies.totals()) {
                feedback(source, total.item() + " • " + total.aboard() + " aboard, " + total.remaining() + " after arrival.");
            }
            if (passengers == null) return 1;
            for (String line : CrewBoarding.summary(roster)) feedback(source, line);
            return feedback(source, "Hold your deck positions. To approve this split, use /chronicle journey passage confirm " + draft.id() + ".");
        } catch (IOException | IllegalArgumentException | IllegalStateException failure) {
            return failure(source, failure);
        }
    }

    private static AuthoringSite.Region vesselRegion(MinecraftServer server, String id) {
        if (id == null) throw new IllegalArgumentException("Specify a vessel Region or configure a registered vessel.");
        var site = AuthoringRuntime.get(server).service().state().sites().get(id);
        if (!(site instanceof AuthoringSite.Region hull)) throw new IllegalArgumentException("Choose a vessel Region.");
        return hull;
    }

    private static VesselRegistration.Dock registeredDock(MinecraftServer server, JourneyConfig config) throws IOException {
        return VesselRegistration.current(config, AuthoringRuntime.get(server).service().state().sites(), requireJournal(server).current());
    }

    private static AreaBounds sourceBounds(MinecraftServer server, JourneyConfig config, JourneyConfig.Route route, String region)
            throws IOException {
        if (config.vessel() == null) return AreaBounds.from(vesselRegion(server, region));
        if (region != null) throw new IllegalArgumentException("Use the registered vessel without a Region or fuel coordinates.");
        return registeredDock(server, config).sourceFor(route);
    }

    private static List<Integer> stores(JourneyConfig config, AreaBounds bounds, BlockPos fuel, boolean free) {
        if (config.vessel() == null) return fuel == null ? List.of() : List.of(VesselSupplies.cell(bounds, fuel));
        if (free) return List.of();
        return config.vessel().stores().stream().map(offset -> VesselSupplies.offsetCell(bounds, offset)).toList();
    }

    private static VesselInspection.Result inspect(MinecraftServer server, JourneyConfig config, JourneyConfig.Route route, AreaBounds bounds,
                                                    PassengerManifest passengers) {
        String hold = RuntimeHolds.reason(server);
        if (hold != null) throw new IllegalStateException("Resolve the Chronicle hold before inspecting: " + hold);
        return VesselInspection.inspect(server, config, AuthoringRuntime.get(server).service().state().sites(), route, bounds,
                passengers == null ? Set.of() : passengers.travelerIds());
    }

    private static int verify(ServerCommandSource source, UUID id) {
        var server = source.getServer();
        try {
            var draft = requireJournal(server).requirePrepared(id);
            verifyDraft(server, draft);
            return feedback(source, "Prepared Journey transfer " + id + " matches both live footprints"
                    + (draft.passengers() == null ? "." : " and the reviewed boarding split."));
        } catch (IOException | IllegalArgumentException | IllegalStateException failure) {
            return failure(source, failure);
        }
    }

    private static void verifyDraft(MinecraftServer server, TransferJournal.Prepared draft) throws IOException {
        if (draft.stage() != TransferJournal.Stage.PREPARED) throw new IllegalStateException("Only a prepared draft can be verified.");
        var setup = requireSetup(server);
        if (!setup.configHash().equals(draft.configHash())) throw new IllegalStateException("Journey configuration changed since preparation.");
        var route = knownRoute(server, setup.config(), draft.route());
        var passengers = draft.passengers();
        var bounds = sourceBounds(server, setup.config(), route, draft.leg() == null ? draft.source().bounds().regionId() : null);
        if (passengers != null) {
            if (!passengers.equals(CrewBoarding.manifest(server, bounds, CrewBoarding.review(server, bounds)))) {
                throw new IllegalStateException("The crew split or deck positions changed. Discard this draft and review a new passage.");
            }
        }
        var live = inspect(server, setup.config(), route, bounds, passengers);
        VesselReadiness.requireReady(live.source(), setup.config().requiredComponents());
        if (!draft.source().equals(live.source())) throw new IllegalStateException("Source vessel or cargo changed since preparation.");
        draft.verify(VesselSupplies.quote(server, live, route.costs(), draft.stores()).evidence());
    }

    private static JourneyConfig.Route knownRoute(MinecraftServer server, JourneyConfig config, String id) {
        return config.routes().stream().filter(route -> route.id().equals(id) && RouteDiscovery.known(route, executions(server)))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("No known Journey route matches that ID."));
    }

    private static Map<String, EventExecution> executions(MinecraftServer server) {
        var state = PlayRuntime.available(server);
        return state == null ? Map.of() : state.executions();
    }

    private static boolean operator(ServerCommandSource source) {
        return source.hasPermissionLevel(2);
    }

    private static boolean consoleOperator(ServerCommandSource source) {
        return source.getEntity() == null && source.hasPermissionLevel(4);
    }

    private static int commit(ServerCommandSource source, UUID id) {
        var server = source.getServer();
        try {
            VesselTransfer.requirePilot(server);
            var journal = requireJournal(server);
            var draft = journal.requirePrepared(id);
            if (draft.passengers() != null) throw new IllegalStateException("Use passage confirm to approve the reviewed boarding split.");
            verifyDraft(server, draft);
            VesselTransfer.validateSupported(server, draft);
            journal.advance(id, TransferJournal.Stage.PREPARED, TransferJournal.Stage.PLACING);
            VesselTransfer.reserve(server);
            return feedback(source, "Journey transfer " + id + " is committed. Resume to save the destination.");
        } catch (IOException | IllegalArgumentException | IllegalStateException failure) {
            return failure(source, failure);
        }
    }

    private static int confirmPassage(ServerCommandSource source, UUID id) {
        var server = source.getServer();
        try {
            VesselTransfer.requirePassengerPilot(server);
            var journal = requireJournal(server);
            var draft = journal.requirePrepared(id);
            var passengers = draft.passengers();
            if (passengers == null) throw new IllegalStateException("Prepare a Journey passage with a boarding split first.");
            var operator = source.getPlayer();
            if (!consoleOperator(source) && (operator == null || !passengers.travelerIds().contains(operator.getUuid()))) {
                throw new IllegalStateException("A traveling crew operator must confirm from aboard.");
            }
            verifyDraft(server, draft);
            VesselTransfer.validateSupported(server, draft);
            server.getPlayerManager().saveAllPlayerData();
            PassengerTravel.requireSaved(server, passengers, draft.source().bounds());
            draft = journal.advance(id, TransferJournal.Stage.PREPARED, TransferJournal.Stage.PLACING);
            VesselTransfer.reserve(server, draft);
            while (draft.stage().committed()) draft = VesselTransfer.resume(server, journal, id);
            return feedback(source, "Journey passage complete: " + id + ". Aboard: " + passengers.travelers().size()
                    + ". Stayed ashore: " + passengers.ashore().size() + ".");
        } catch (IOException | IllegalArgumentException | IllegalStateException | CommandSyntaxException failure) {
            return failure(source, failure);
        }
    }

    private static int resume(ServerCommandSource source, UUID id) {
        try {
            var server = source.getServer();
            var updated = VesselTransfer.resume(server, requireJournal(server), id);
            return switch (updated.stage()) {
                case ARRIVING -> feedback(source, "Journey destination saved: " + id + ". Travelers may reconnect. Resume to move them aboard.");
                case RETIRING -> feedback(source, (updated.passengers() == null ? "Journey destination saved: " : "Journey passengers saved: ")
                        + id + ". Resume to retire the source.");
                case COMPLETE -> feedback(source, "Journey vessel transfer complete: " + id + ".");
                default -> throw new IllegalStateException("Unexpected Journey checkpoint: " + updated.stage() + ".");
            };
        } catch (IOException | IllegalArgumentException | IllegalStateException | CommandSyntaxException failure) {
            return failure(source, failure);
        }
    }

    public static boolean blocksAdmission(MinecraftServer server, UUID id) {
        var hold = ADMISSION_HOLDS.get(server);
        return hold != null && !hold.reconnecting().contains(id);
    }

    public static boolean holdsPassenger(MinecraftServer server, UUID id) {
        var hold = ADMISSION_HOLDS.get(server);
        return hold != null && hold.travelers().contains(id);
    }

    static void holdAdmission(MinecraftServer server, TransferJournal.Prepared draft) {
        Set<UUID> travelers = draft == null || draft.passengers() == null ? Set.of() : draft.passengers().travelerIds();
        ADMISSION_HOLDS.put(server, new Admission(travelers,
                draft != null && draft.stage() == TransferJournal.Stage.ARRIVING ? travelers : Set.of()));
    }

    static void releaseAdmission(MinecraftServer server) {
        ADMISSION_HOLDS.remove(server);
    }

    private static int transferStatus(ServerCommandSource source) {
        try {
            var draft = requireJournal(source.getServer()).current();
            if (draft == null) return feedback(source, "No Journey transfer is prepared.");
            if (draft.stage() == TransferJournal.Stage.COMPLETE || draft.stage() == TransferJournal.Stage.DISCARDED) {
                var location = draft.stage() == TransferJournal.Stage.COMPLETE ? draft.landingAfter().bounds() : draft.source().bounds();
                return feedback(source, "Journey vessel is docked in " + location.dimension() + " at " + location.min() + ".");
            }
            if (draft.stage().committed()) {
                return feedback(source, "Journey transfer " + draft.id() + " is awaiting recovery at " + draft.stage() + ".");
            }
            return feedback(source, "Prepared Journey transfer " + draft.id() + " for route " + draft.route()
                    + " from " + draft.source().bounds().dimension() + " to " + draft.landingBefore().bounds().dimension() + ".");
        } catch (IOException | IllegalStateException failure) {
            return failure(source, failure);
        }
    }

    private static int discard(ServerCommandSource source, UUID id) {
        try {
            requireJournal(source.getServer()).discard(id);
            return feedback(source, "Discarded prepared Journey transfer " + id + ".");
        } catch (IOException | IllegalStateException failure) {
            return failure(source, failure);
        }
    }

    private static Setup requireSetup(MinecraftServer server) {
        Setup setup = SETUPS.get(server);
        if (setup == null) throw new IllegalStateException("Journey configuration has not been loaded.");
        if (setup.config() == null) throw new IllegalStateException(setup.problem());
        return setup;
    }

    private static TransferJournal requireJournal(MinecraftServer server) {
        TransferJournal journal = JOURNALS.get(server);
        if (journal == null) throw new IllegalStateException("Journey transfer journal is unavailable. Check the server log.");
        return journal;
    }

    private static int feedback(ServerCommandSource source, String message) {
        source.sendFeedback(() -> Text.literal(message), false);
        return 1;
    }

    private static int failure(ServerCommandSource source, Exception failure) {
        source.sendError(Text.literal(failure.getMessage()));
        return 0;
    }

    private static void load(MinecraftServer server) {
        var directory = server.getSavePath(WorldSavePath.ROOT).resolve("chronicle");
        try {
            var journal = TransferJournal.open(directory.resolve("journey-transfer.bin"));
            JOURNALS.put(server, journal);
            if (journal.pendingCommit()) VesselTransfer.reserve(server, journal.current());
        } catch (IOException failure) {
            VesselTransfer.reserve(server);
            LOGGER.error("Unable to load Journey transfer journal. Existing evidence was preserved.", failure);
        }
        var path = directory.resolve("journey.json");
        try {
            byte[] data = new AtomicDataFile(path, JourneyConfig.MAX_BYTES).load();
            if (data == null) {
                SETUPS.put(server, new Setup(null, null, "Add chronicle/journey.json to the campaign save while the server is stopped."));
                return;
            }
            JourneyConfig config = JourneyConfig.decode(data);
            VesselReadiness.validateConfiguration(config.requiredComponents());
            SETUPS.put(server, new Setup(config, TransferJournal.fingerprint(data), ""));
            LOGGER.info("Loaded Journey configuration with {} destinations and {} routes", config.destinations().size(), config.routes().size());
        } catch (IOException | IllegalArgumentException failure) {
            LOGGER.error("Unable to load Journey configuration at {}", path, failure);
            SETUPS.put(server, new Setup(null, null, "Journey configuration is invalid. Check the server log and correct chronicle/journey.json while stopped."));
        }
    }

    private static GameSetupTools.Status status(ServerCommandSource source) {
        if (!source.hasPermissionLevel(2)) throw new IllegalStateException("Operator permission is required.");
        MinecraftServer server = source.getServer();
        Setup setup = SETUPS.get(server);
        if (setup == null) return status("Setup", "Journey configuration has not been loaded.");
        if (setup.config() == null) return status("Setup", setup.problem());

        var config = setup.config();
        var facts = new ArrayList<Fact>();
        facts.add(new Fact("Route network", config.destinations().size() + " destinations, " + config.routes().size() + " directed routes"));
        facts.add(new Fact("Vessel inspection", "/chronicle journey inspect <route> <region>"));
        if (!config.requiredComponents().isEmpty()) {
            facts.add(new Fact("Required vessel components", Integer.toString(config.requiredComponents().size())));
        }
        facts.add(new Fact("Boarding review", "/chronicle journey boarding <region>"));
        facts.add(new Fact("Prepared transfer", "/chronicle journey transfer status"));
        List<String> invalidItems = config.routes().stream().flatMap(route -> route.costs().keySet().stream()).distinct()
                .filter(id -> id.equals("minecraft:air") || !Registries.ITEM.containsId(Identifier.of(id))).toList();
        if (!invalidItems.isEmpty()) {
            String sample = invalidItems.stream().limit(8).collect(Collectors.joining(", "));
            facts.add(new Fact("Unknown cost items", invalidItems.size() + " invalid item IDs: " + sample));
        }
        try {
            var sites = AuthoringRuntime.get(server).service().state().sites();
            for (var destination : config.destinations().values()) {
                var worldKey = RegistryKey.of(RegistryKeys.WORLD, Identifier.of(destination.dimension()));
                String world = server.getWorld(worldKey) == null ? "World unavailable" : "World available";
                String point = landingStatus(destination, sites.get(destination.landingPoint()));
                facts.add(new Fact(destination.label(), destination.id() + " — " + world + ". " + point));
            }
        } catch (IllegalStateException unavailable) {
            facts.add(new Fact("Landing Points", "Core authoring is unavailable. Check the server log."));
        }
        return new GameSetupTools.Status(0, facts, Map.of());
    }

    static String landingStatus(JourneyConfig.Destination destination, AuthoringSite site) {
        if (!(site instanceof AuthoringSite.Location point)) return "Missing landing Point: " + destination.landingPoint();
        if (!point.dimension().equals(destination.dimension())) return "Landing Point belongs to another world.";
        if (point.revision() != destination.pointRevision()) return "Landing Point changed. Review it and update the configured revision.";
        return "Landing Point matches its configured revision.";
    }

    private static GameSetupTools.Status status(String label, String message) {
        return new GameSetupTools.Status(0, List.of(new Fact(label, message)), Map.of());
    }

    private record Setup(JourneyConfig config, String configHash, String problem) {}

    private record Admission(Set<UUID> travelers, Set<UUID> reconnecting) {}

    private enum Capture { INSPECT, TRANSFER, PASSAGE }
}
