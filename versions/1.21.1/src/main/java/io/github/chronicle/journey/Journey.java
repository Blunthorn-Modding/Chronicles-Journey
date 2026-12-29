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
import io.github.chronicle.core.server.BookDeliveryRuntime;
import io.github.chronicle.core.server.CampaignRuntimeLifecycle;
import io.github.chronicle.core.server.Departures;
import io.github.chronicle.core.server.EventSources;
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
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.ResourcePackActivationType;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
import net.minecraft.command.CommandSource;
import net.minecraft.command.argument.BlockPosArgumentType;
import net.minecraft.command.argument.UuidArgumentType;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.tag.TagKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;

public final class Journey implements ModInitializer {
    private static final String SCENARIO = "chronicle_journey:scenario";
    private static final TagKey<Block> FINITE_GROWTH = TagKey.of(RegistryKeys.BLOCK, Identifier.of("chronicle_journey", "finite_growth"));
    private static final Logger LOGGER = LoggerFactory.getLogger("chronicle_journey");
    private static final Map<MinecraftServer, Setup> SETUPS = new IdentityHashMap<>();
    private static final Map<MinecraftServer, TransferJournal> JOURNALS = new IdentityHashMap<>();
    private static final Map<MinecraftServer, BookClueProgress> CLUE_PROGRESS = new IdentityHashMap<>();
    private static final Map<MinecraftServer, Admission> ADMISSION_HOLDS = new ConcurrentHashMap<>();

    @Override
    public void onInitialize() {
        JourneyUi.register();
        PirateCannon.register();
        JourneyScenarioContent.register(SCENARIO);
        io.github.chronicle.core.death.DeathDefaults.register(SCENARIO, io.github.chronicle.core.death.DeathPolicy.defaults());
        if (!mechanicsEnabled()) return;
        if (!ResourceManagerHelper.registerBuiltinResourcePack(Identifier.of("chronicle_journey", "transit"),
                FabricLoader.getInstance().getModContainer("chronicle_journey").orElseThrow(), ResourcePackActivationType.ALWAYS_ENABLED)) {
            throw new IllegalStateException("The bundled Journey transit datapack is missing.");
        }
        PirateTemplates.register();
        JourneyNavigation.register();
        JourneyTravelEvents.register();
        ReturnHarvest.register();
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents.ENTITY_UNLOAD.register((entity, world) ->
                DeckTransfer.observeRemoval(entity, world, JOURNALS.get(world.getServer())));
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var journal = JOURNALS.get(server);
            JourneyTransit.tick(server, journal);
            ReturnHarvest.tick(server, journal);
        });
        CampaignRuntimeLifecycle.onLoad(Journey::load);
        CampaignRuntimeLifecycle.onClose(server -> {
            SETUPS.remove(server);
            JOURNALS.remove(server);
            CLUE_PROGRESS.remove(server);
            ADMISSION_HOLDS.remove(server);
            DockChunks.close(server);
            ReturnHarvest.close(server);
            JourneyTransit.clear(server);
            StormDebris.clear(server);
            PirateRaid.clear(server);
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
                    .then(ShipTemplates.commands())
                    .then(JourneyScenarioContent.commands(SCENARIO))
                    .then(literal("passage").requires(Journey::operator).then(literal("prepare").then(captureArguments(Capture.PASSAGE)))
                            .then(literal("confirm").then(argument("id", UuidArgumentType.uuid()).executes(context ->
                                    confirmPassage(context.getSource(), UuidArgumentType.getUuid(context, "id"))))))
                    .then(transfer)));
        });
        JourneyExpeditionEditor.register(Journey::status);
    }

    static boolean mechanicsEnabled() {
        return PackagedScenarios.mechanicsFor(SCENARIO, JourneyScenarioContent.MECHANICS);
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
                if (journal.pendingCommit() || journal.inTransit()) feedback(source, config.vessel().name() + " is in passage.");
                else {
                    var dock = registeredDock(server, config);
                    feedback(source, config.vessel().name() + " is docked at " + config.destinations().get(dock.destination()).label() + ".");
                }
            }
            var routes = RouteDiscovery.knownRoutes(config, executions(server), openedClues(server));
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
                    : RouteDiscovery.knownRoutes(setup.config(), executions(server), openedClues(server));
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
                DockChunks.await(server, passageFootprints(server, config, selectedRoute, bounds));
                roster = CrewBoarding.review(server, bounds);
                passengers = CrewBoarding.manifest(server, bounds, roster);
                passengers.requireBoardingPolicy(config.allowAshore());
            }
            var evidence = inspect(server, config, selectedRoute, bounds, passengers);
            if (passengers != null) JourneyTransit.emptyFootprint(server, selectedRoute.danger(), evidence);
            var components = config.requiredComponents();
            if (journal == null) {
                feedback(source, evidence.summary());
                for (var condition : VesselReadiness.evaluate(evidence.source(), components)) {
                    feedback(source, condition.label() + " • " + condition.percent() + "% integrity ("
                            + condition.matching() + "/" + condition.total() + " blocks, minimum " + condition.minimumPercent() + "%).");
                    if (!condition.ready()) feedback(source, "Vessel readiness blocked. " + condition.problem());
                }
                return 1;
            }
            VesselReadiness.requireReady(evidence.source(), components);
            var costs = VesselSupplies.costs(selectedRoute, passengers);
            var stores = stores(server, config, bounds, fuel, costs.isEmpty());
            var supplies = VesselSupplies.quote(server, evidence, costs, stores);
            var draft = prepare(server, journal, setup, selectedRoute, supplies, stores, passengers);
            String quote = costs.isEmpty() ? "Free route." : "Arrival cost: " + costs.entrySet().stream()
                    .map(item -> VesselSupplies.costLabel(item.getKey(), item.getValue())).collect(Collectors.joining(", ")) + ".";
            feedback(source, "Prepared Journey " + (passengers == null ? "transfer " : "passage ") + draft.id() + ". " + quote
                    + (passengers == null ? " The vessel stays in place." : ""));
            for (var total : supplies.totals()) {
                String label = VesselSupplies.isFoodPool(total.item()) ? "Food saturation points" : total.item();
                feedback(source, label + " • " + VesselSupplies.formatAmount(total.item(), total.aboard()) + " aboard, "
                        + VesselSupplies.formatAmount(total.item(), total.remaining()) + " after arrival.");
                for (var debit : total.food()) feedback(source, "Spend " + debit.count() + " " + debit.item() + ".");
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

    static VesselRegistration.Dock registeredDock(MinecraftServer server, JourneyConfig config) throws IOException {
        return registeredDock(server, config, false);
    }

    static VesselRegistration.Dock registeredDock(MinecraftServer server, JourneyConfig config, boolean operator) throws IOException {
        var journal = requireJournal(server);
        var passage = journal.current();
        if (journal.inTransit()) throw new IllegalStateException(JourneyTransit.status(server, passage, operator));
        if (journal.pendingCommit()) throw new IllegalStateException("The ship is completing a Journey transfer checkpoint.");
        return VesselRegistration.current(config, AuthoringRuntime.get(server).service().state().sites(), passage);
    }

    private static AreaBounds sourceBounds(MinecraftServer server, JourneyConfig config, JourneyConfig.Route route, String region)
            throws IOException {
        if (config.vessel() == null) return AreaBounds.from(vesselRegion(server, region));
        if (region != null) throw new IllegalArgumentException("Use the registered vessel without a Region or fuel coordinates.");
        return registeredDock(server, config).sourceFor(route);
    }

    static List<Integer> stores(MinecraftServer server, JourneyConfig config, AreaBounds bounds, BlockPos fuel, boolean free) {
        if (config.vessel() == null) return fuel == null ? List.of() : List.of(VesselSupplies.cell(bounds, fuel));
        if (free) return List.of();
        return VesselSites.storeCells(VesselSites.sites(server), config.vessel(), bounds);
    }

    static VesselInspection.Result inspect(MinecraftServer server, JourneyConfig config, JourneyConfig.Route route, AreaBounds bounds,
                                                    PassengerManifest passengers) {
        String hold = RuntimeHolds.reason(server);
        if (hold != null) throw new IllegalStateException("Resolve the Chronicle hold before inspecting: " + hold);
        var sites = VesselSites.sites(server);
        if (config.vessel() != null) VesselSites.validate(sites, config, bounds);
        return VesselInspection.inspect(server, config, sites, route, bounds,
                passengers == null ? Set.of() : passengers.travelerIds());
    }

    static List<AreaBounds> passageFootprints(MinecraftServer server, JourneyConfig config, JourneyConfig.Route route, AreaBounds source) {
        var sites = VesselSites.sites(server);
        if (config.vessel() != null) VesselSites.validate(sites, config, source);
        var landing = VesselInspection.targetBounds(config, sites, route, source);
        VesselTransfer.requireUnbound(server, source, landing);
        var transit = JourneyTransit.footprint(source, landing, route.danger());
        if (transit == null) return List.of(source, landing);
        VesselTransfer.requireUnbound(server, source, transit);
        if (route.danger().level() == RouteDanger.Level.PIRATES) return List.of(source, landing, transit, JourneyTransit.PIRATE_BERTH);
        return List.of(source, landing, transit);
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

    private record VerifiedDraft(VesselInspection.Result evidence, RouteDanger danger, PirateShip.Design pirateShip) {}

    private static VerifiedDraft verifyDraft(MinecraftServer server, TransferJournal.Prepared draft) throws IOException {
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
            passengers.requireBoardingPolicy(setup.config().allowAshore());
        }
        var live = inspect(server, setup.config(), route, bounds, passengers);
        VesselReadiness.requireReady(live.source(), setup.config().requiredComponents());
        draft.verifySource(live.source());
        var costs = VesselSupplies.costs(route, passengers);
        if (setup.config().vessel() != null && !stores(server, setup.config(), bounds, null, costs.isEmpty()).equals(draft.stores())) {
            throw new IllegalStateException("The ship's supply stores changed. Review a new passage.");
        }
        var priced = VesselSupplies.quote(server, live, costs, draft.stores()).evidence();
        draft.verifyLanding(priced);
        return new VerifiedDraft(priced, route.danger(), setup.config().pirateShip());
    }

    static TransferJournal.Prepared prepare(MinecraftServer server, TransferJournal journal, Setup setup, JourneyConfig.Route route, VesselSupplies.Quote supplies,
                                             List<Integer> stores, PassengerManifest passengers) throws IOException {
        JourneyTravelEvents.publishCompleted(server, journal.current());
        ReturnHarvest.observeArrival(server, journal.current());
        var leg = setup.config().vessel() == null ? null : new TransferJournal.Leg(route.from(), route.to());
        var voyage = passengers == null ? null : setup.config().returnVoyage();
        return journal.prepare(route.id(), setup.configHash(), supplies.evidence(), stores, passengers, leg,
                setup.config().destinations().keySet(), voyage);
    }

    static JourneyConfig.Route knownRoute(MinecraftServer server, JourneyConfig config, String id) {
        return RouteDiscovery.knownRoutes(config, executions(server), openedClues(server)).stream().filter(route -> route.id().equals(id))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("No known Journey route matches that ID."));
    }

    static Map<String, EventExecution> executions(MinecraftServer server) {
        var state = PlayRuntime.available(server);
        return state == null ? Map.of() : state.executions();
    }

    static Set<BookClueProgress.Opening> openedClues(MinecraftServer server) {
        var progress = CLUE_PROGRESS.get(server);
        return progress == null ? Set.of() : progress.opened();
    }

    /** Called only after vanilla successfully opens the item on the server. */
    public static void recordBookClue(ServerPlayerEntity player, ItemStack stack) {
        var server = player.getServerWorld().getServer();
        var config = activeConfig(server);
        if (config == null || config.bookClues().isEmpty() || !EventSources.active(player)) return;
        try {
            String book = BookDeliveryRuntime.authenticBook(server, stack);
            if (book == null) return;
            String destination = config.bookClues().get(book);
            if (destination == null) return;
            var progress = CLUE_PROGRESS.get(server);
            if (progress == null) throw new IllegalStateException("Journey clue progress did not load.");
            if (progress.recordOpening(new BookClueProgress.Opening(book, destination))) {
                player.sendMessage(Text.literal("The crew chart has been updated."), false);
            }
        } catch (IOException | IllegalStateException failure) {
            LOGGER.error("Unable to record a Journey book clue.", failure);
            player.sendMessage(Text.literal("Journey could not save this clue. Ask the organizer to check the server log."), false);
        }
    }

    static boolean operator(ServerCommandSource source) {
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
            var verified = verifyDraft(server, draft);
            var live = verified.evidence();
            VesselTransfer.validateSupported(server, live.source(), live.landingBefore(), live.landingAfter());
            var committed = journal.commit(id, live, verified.danger());
            VesselTransfer.reserve(server, committed);
            return feedback(source, "Journey transfer " + id + " is committed. Resume to save the destination.");
        } catch (IOException | IllegalArgumentException | IllegalStateException failure) {
            return failure(source, failure);
        }
    }

    private static int confirmPassage(ServerCommandSource source, UUID id) {
        var server = source.getServer();
        try {
            var journal = requireJournal(server);
            var draft = journal.requirePrepared(id);
            var completed = completePassage(source, journal, draft);
            var passengers = completed.passengers();
            String result = completed.stage() == TransferJournal.Stage.IN_TRANSIT ? "Journey vessel is underway: " : "Journey passage complete: ";
            return feedback(source, result + id + ". Aboard: " + passengers.travelers().size()
                    + ". Stayed ashore: " + passengers.ashore().size() + ".");
        } catch (IOException | IllegalArgumentException | IllegalStateException | CommandSyntaxException failure) {
            return failure(source, failure);
        }
    }

    static TransferJournal.Prepared completePassage(ServerCommandSource source, TransferJournal journal, TransferJournal.Prepared draft)
            throws IOException, CommandSyntaxException {
        var server = source.getServer();
        VesselTransfer.requirePassengerPilot(server);
        var passengers = draft.passengers();
        if (passengers == null) throw new IllegalStateException("Prepare a Journey passage with a boarding split first.");
        if (!consoleOperator(source)) requireDepartureAuthority(source, requireSetup(server).config(), passengers);
        var verified = verifyDraft(server, draft);
        var live = verified.evidence();
        VesselTransfer.validateSupported(server, live.source(), live.landingBefore(), live.landingAfter());
        var transit = JourneyTransit.plan(server, verified.danger(), live);
        PirateRaid.State raider = null;
        if (transit != null && verified.danger().level() == RouteDanger.Level.PIRATES && verified.pirateShip() != null) {
            raider = PirateRaid.State.pending(verified.danger().raidSeconds(), PirateShip.load(server, verified.pirateShip(),
                    passengers.travelers().size(), new java.util.Random(draft.id().getMostSignificantBits() ^ draft.id().getLeastSignificantBits())));
        }
        server.getPlayerManager().saveAllPlayerData();
        PassengerTravel.requireSaved(server, passengers, draft.source().bounds());
        JourneyTravelEvents.prepare(server, draft);
        ReturnHarvest.prepare(server, requireSetup(server).config(), draft);
        var id = draft.id();
        draft = journal.commit(id, live, verified.danger(), transit, raider);
        VesselTransfer.reserve(server, draft);
        while (draft.stage().committed()) draft = VesselTransfer.resume(server, journal, id);
        return draft;
    }

    static int raidDuration(MinecraftServer server, String route) {
        var setup = SETUPS.get(server);
        if (setup == null || setup.config() == null) return RouteDanger.DEFAULT_RAID_SECONDS;
        return setup.config().routes().stream().filter(candidate -> candidate.id().equals(route)).map(JourneyConfig.Route::danger)
                .filter(java.util.Objects::nonNull).mapToInt(RouteDanger::raidSeconds).findFirst().orElse(RouteDanger.DEFAULT_RAID_SECONDS);
    }

    static void requireDepartureAuthority(ServerCommandSource source, JourneyConfig config, PassengerManifest passengers) {
        var player = source.getPlayer();
        if (player == null || !passengers.travelerIds().contains(player.getUuid())) {
            throw new IllegalStateException("Board the ship before confirming departure.");
        }
        if (!config.crewCanDepart() && !operator(source)) {
            throw new IllegalStateException("An operator aboard must review and confirm under this expedition's departure policy.");
        }
    }

    private static int resume(ServerCommandSource source, UUID id) {
        try {
            var server = source.getServer();
            var journal = requireJournal(server);
            var passage = journal.requirePrepared(id);
            var updated = passage.stage() == TransferJournal.Stage.IN_TRANSIT
                    ? JourneyTransit.finish(server, journal, passage) : VesselTransfer.resume(server, journal, id);
            return switch (updated.stage()) {
                case ARRIVING -> feedback(source, "Journey destination saved: " + id + ". Travelers may reconnect. Resume to move them aboard.");
                case STOWING -> feedback(source, "Journey deck cargo is ready to stow. Resume the transfer to continue.");
                case RETIRING -> feedback(source, (updated.passengers() == null ? "Journey destination saved: " : "Journey passengers saved: ")
                        + id + ". Resume to retire the source.");
                case IN_TRANSIT -> feedback(source, "Journey vessel is underway: " + id + ". " + JourneyTransit.status(server, updated, true));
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

    public static boolean isTransitWorld(ServerWorld world) {
        return JourneyTransit.WORLD.equals(world.getRegistryKey().getValue().toString()) && JOURNALS.containsKey(world.getServer());
    }

    public static boolean isTransitStorm(ServerWorld world) {
        var server = world.getServer();
        return JOURNALS.get(server).transitStormAt(JourneyTransit.now(server));
    }

    public static boolean holdsTransferCell(ServerWorld world, BlockPos pos) {
        var hold = ADMISSION_HOLDS.get(world.getServer());
        if (hold == null) return false;
        if (hold.source() == null) return true;
        String dimension = world.getRegistryKey().getValue().toString();
        return contains(hold.source(), dimension, pos) || contains(hold.landing(), dimension, pos);
    }

    private static boolean contains(AreaBounds bounds, String dimension, BlockPos pos) {
        return bounds.dimension().equals(dimension)
                && pos.getX() >= bounds.min().x() && pos.getX() <= bounds.max().x()
                && pos.getY() >= bounds.min().y() && pos.getY() <= bounds.max().y()
                && pos.getZ() >= bounds.min().z() && pos.getZ() <= bounds.max().z();
    }

    static void holdAdmission(MinecraftServer server, TransferJournal.Prepared draft) {
        Set<UUID> travelers = draft == null || draft.passengers() == null ? Set.of() : draft.passengers().travelerIds();
        ADMISSION_HOLDS.put(server, new Admission(travelers,
                draft != null && draft.stage() == TransferJournal.Stage.ARRIVING ? travelers : Set.of(),
                draft == null ? null : draft.source().bounds(), draft == null ? null : draft.landingBefore().bounds()));
    }

    static void releaseAdmission(MinecraftServer server) {
        ADMISSION_HOLDS.remove(server);
    }

    private static String incidentStatus(ServerCommandSource source, TransferJournal.Prepared draft) {
        return consoleOperator(source) && draft.incident() != null ? " Incident outcome: " + draft.incident().label + "." : "";
    }

    private static int transferStatus(ServerCommandSource source) {
        try {
            var draft = requireJournal(source.getServer()).current();
            if (draft == null) return feedback(source, "No Journey transfer is prepared.");
            if (draft.stage() == TransferJournal.Stage.IN_TRANSIT) {
                return feedback(source, "Journey passage " + draft.id() + ". " + JourneyTransit.status(source.getServer(), draft, true)
                        + incidentStatus(source, draft));
            }
            if (draft.stage() == TransferJournal.Stage.COMPLETE || draft.stage() == TransferJournal.Stage.DISCARDED) {
                var location = draft.stage() == TransferJournal.Stage.COMPLETE ? draft.landingAfter().bounds() : draft.source().bounds();
                return feedback(source, "Journey vessel is docked in " + location.dimension() + " at " + location.min() + "."
                        + incidentStatus(source, draft));
            }
            if (draft.stage().committed()) {
                return feedback(source, "Journey transfer " + draft.id() + " is awaiting recovery at " + draft.stage() + "."
                        + incidentStatus(source, draft));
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

    static Setup requireSetup(MinecraftServer server) {
        Setup setup = SETUPS.get(server);
        if (setup == null) throw new IllegalStateException("Journey configuration has not been loaded.");
        if (setup.config() == null) throw new IllegalStateException(setup.problem());
        return setup;
    }

    static JourneyConfig activeConfig(MinecraftServer server) {
        var setup = SETUPS.get(server);
        return setup == null ? null : setup.config();
    }

    static TransferJournal requireJournal(MinecraftServer server) {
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
        ReturnHarvest.load(server);
        try {
            CLUE_PROGRESS.put(server, BookClueProgress.open(directory.resolve("journey-clues.json")));
        } catch (IOException failure) {
            LOGGER.error("Unable to load Journey clues. Existing discovery evidence was preserved.", failure);
        }
        try {
            var journal = TransferJournal.open(directory.resolve("journey-transfer.bin"));
            JOURNALS.put(server, journal);
            if (journal.pendingCommit()) VesselTransfer.reserve(server, journal.current());
        } catch (IOException failure) {
            VesselTransfer.reserve(server);
            LOGGER.error("Unable to load Journey transfer journal. Existing evidence was preserved.", failure);
        }
        var path = directory.resolve("journey.json");
        var storage = new AtomicDataFile(path, JourneyConfig.MAX_BYTES);
        try {
            byte[] data = storage.load();
            if (data == null) {
                var imported = JourneyScenarioContent.initialSettings();
                if (imported != null) {
                    data = imported.encode();
                    storage.save(data);
                }
            }
            if (data == null) {
                SETUPS.put(server, new Setup(null, "", "Open the expedition editor in Game setup to create a chart.", storage));
                return;
            }
            JourneyConfig config = JourneyConfig.decode(data);
            VesselReadiness.validateConfiguration(config.requiredComponents());
            SETUPS.put(server, new Setup(config, TransferJournal.fingerprint(data), "", storage));
            LOGGER.info("Loaded Journey configuration with {} destinations and {} routes", config.destinations().size(), config.routes().size());
        } catch (IOException | IllegalArgumentException failure) {
            LOGGER.error("Unable to load Journey configuration at {}", path, failure);
            SETUPS.put(server, new Setup(null, "", "Journey configuration is invalid. Check the server log and correct chronicle/journey.json while stopped.", null));
        }
    }

    static Setup editorSetup(MinecraftServer server) throws IOException {
        var setup = SETUPS.get(server);
        if (setup == null) throw new IllegalStateException("Journey configuration has not been loaded.");
        if (setup.storage() == null) throw new IllegalStateException(setup.problem());
        setup.storage().verifyUnchanged();
        return setup;
    }

    static Setup saveSetup(MinecraftServer server, String expectedHash, JourneyConfig edited) throws IOException {
        var setup = editorSetup(server);
        if (!expectedHash.equals(setup.configHash())) throw new IllegalStateException("Journey changed in another editor. Reopen to review the saved version.");
        var journal = requireJournal(server);
        journal.requireEmpty();
        var bytes = edited.encode();
        var validated = JourneyConfig.decode(bytes);
        setup.storage().save(bytes);
        var replacement = new Setup(validated, TransferJournal.fingerprint(bytes), "", setup.storage());
        SETUPS.put(server, replacement);
        return replacement;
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
        if (config.finale() != null) {
            facts.add(new Fact("Final destination", config.destinations().get(config.finale()).label()));
            var path = RouteDiscovery.clueFreePath(config);
            String itinerary = path.isEmpty()
                    ? (config.vessel() == null ? "Register the ship to check the route." : "Connect the initial dock to the final destination without clues.")
                    : describePath(config, path);
            facts.add(new Fact("Clue-free outbound route", itinerary));
            if (config.returnRequired() && config.vessel() != null) {
                var home = RouteDiscovery.clueFreeReturn(config);
                facts.add(new Fact("Clue-free return route", home.isEmpty() ? "Connect the final destination back to the initial dock without clues."
                        : describePath(config, home)));
            }
            facts.add(new Fact("Voyage goal", voyageProgress(server, config)));
        }
        facts.add(new Fact("Navigation table", "Use a cartography table aboard the registered vessel."));
        if (!config.requiredComponents().isEmpty()) {
            facts.add(new Fact("Required vessel components", Integer.toString(config.requiredComponents().size())));
        }
        facts.add(new Fact("Boarding policy", config.allowAshore() ? "Crew may stay ashore" : "Everyone must board"));
        facts.add(new Fact("Prepared transfer", "/chronicle journey transfer status"));
        List<String> invalidItems = config.routes().stream().flatMap(route -> route.supplies().stream().map(JourneyConfig.Cost::item)).distinct()
                .filter(id -> !VesselSupplies.isFoodPool(id))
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

    private static String describePath(JourneyConfig config, List<String> path) {
        return path.stream().map(id -> config.destinations().get(id).label()).collect(Collectors.joining(" → "));
    }

    private static String voyageProgress(MinecraftServer server, JourneyConfig config) {
        if (config.vessel() == null) return "Register the ship to track the voyage goal.";
        try {
            var evidence = requireJournal(server).current();
            boolean reached = evidence != null && evidence.visited().contains(config.finale());
            if (!config.returnRequired()) return reached ? "Final destination reached. The GM controls the session."
                    : "Reach the final destination.";
            var voyage = config.returnVoyage();
            if (voyage == null) return "Choose a final destination separate from the initial dock.";
            if (voyage.wasCompletedBy(evidence)) return "Returned to the initial dock. The GM controls the session.";
            return reached ? "Final destination reached. Return to " + config.destinations().get(voyage.home()).label() + "."
                    : "Reach the final destination, then return to the initial dock.";
        } catch (IOException | IllegalStateException unavailable) {
            return "Voyage progress is unavailable. Check the Journey transfer status.";
        }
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

    record Setup(JourneyConfig config, String configHash, String problem, AtomicDataFile storage) {}

    static PirateShip.Design pirateDesign(MinecraftServer server) {
        var setup = SETUPS.get(server);
        return setup == null || setup.config() == null ? null : setup.config().pirateShip();
    }

    public static boolean preventsResourceGrowth(World world, AbstractBlock.AbstractBlockState state) {
        if (!(world instanceof ServerWorld serverWorld) || !state.isIn(FINITE_GROWTH)) return false;
        var config = activeConfig(serverWorld.getServer());
        return config != null && config.stopsGrowthIn(world.getRegistryKey().getValue().toString());
    }

    private record Admission(Set<UUID> travelers, Set<UUID> reconnecting, AreaBounds source, AreaBounds landing) {}

    private enum Capture { INSPECT, TRANSFER, PASSAGE }
}
