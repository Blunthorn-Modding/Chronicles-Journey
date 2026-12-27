package io.github.chronicle.journey;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.areas.AreaSnapshot;
import io.github.chronicle.core.areas.AreaSnapshotCodec;
import io.github.chronicle.core.server.Departures;
import io.github.chronicle.core.server.PlayRuntime;
import io.github.chronicle.core.server.Profiles;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.Blocks;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.slf4j.LoggerFactory;

/** Serves the crew chart and verifies screen actions against current server state. */
final class JourneyNavigation {
    private static final int DOCK_CHECK_TICKS = 400;
    private static final Map<ServerPlayNetworkHandler, ChartSession> CHARTS = new HashMap<>();
    private static final org.slf4j.Logger LOGGER = LoggerFactory.getLogger("chronicle_journey");

    private JourneyNavigation() {}

    static void register() {
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            CHARTS.remove(handler);
            JourneyExpeditionEditor.close(handler);
        });
        ServerPlayNetworking.registerGlobalReceiver(JourneyUi.Request.ID, (request, context) -> {
            var player = context.player();
            if (!JourneyExpeditionEditor.request(context.server(), player, request)) request(context.server(), player, request);
        });
        UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            if (!(player instanceof ServerPlayerEntity crew) || hand != Hand.MAIN_HAND || crew.isSpectator()
                    || crew.isSneaking() || !world.getBlockState(hit.getBlockPos()).isOf(Blocks.CARTOGRAPHY_TABLE)
                    || !ServerPlayNetworking.canSend(crew, JourneyUi.View.ID)) return ActionResult.PASS;
            var server = world.getServer();
            if (server == null || !canView(server, crew)) return ActionResult.PASS;
            return open(server, crew, hit.getBlockPos()) ? ActionResult.SUCCESS : ActionResult.PASS;
        });
    }

    private static boolean canView(MinecraftServer server, ServerPlayerEntity player) {
        var state = PlayRuntime.available(server);
        return state != null && state.participants().contains(player.getUuid())
                && !Departures.departed(server, player.getUuid());
    }

    private static boolean open(MinecraftServer server, ServerPlayerEntity player, BlockPos table) {
        try {
            var setup = Journey.requireSetup(server);
            if (setup.config().vessel() == null) return false;
            var journal = Journey.requireJournal(server);
            var bounds = journal.inTransit() ? journal.current().landingAfter().bounds()
                    : Journey.registeredDock(server, setup.config()).bounds();
            if (VesselInspection.worldFor(server, bounds) != player.getServerWorld()
                    || !VesselInspection.box(bounds).contains(Vec3d.ofCenter(table))
                    || player.getEyePos().squaredDistanceTo(Vec3d.ofCenter(table)) > 36) return false;
            var previous = CHARTS.get(player.networkHandler);
            if (previous != null && server.getTicks() - previous.lastRequest < 5) return true;
            JourneyExpeditionEditor.close(player.networkHandler);
            var chart = new ChartSession(server.getTicks());
            CHARTS.put(player.networkHandler, chart);
            sendChart(server, player, chart, true, "", null);
            return true;
        } catch (IllegalArgumentException | IllegalStateException | IOException failure) {
            player.sendMessage(Text.literal(message(failure)), true);
            return false;
        }
    }

    static void close(ServerPlayNetworkHandler handler) {
        CHARTS.remove(handler);
    }

    private static void request(MinecraftServer server, ServerPlayerEntity player, JourneyUi.Request request) {
        var chart = CHARTS.get(player.networkHandler);
        if (chart == null || !chart.token.equals(request.token()) || !canView(server, player)) return;
        if (server.getTicks() - chart.lastRequest < 2) {
            if (chart.lastView != null) ServerPlayNetworking.send(player, JourneyUi.View.chart(chart.lastView, false));
            return;
        }
        chart.lastRequest = server.getTicks();
        String notice = "";
        var reviewed = chart.review;
        chart.review = null;
        Preview candidate = null;
        try {
            var setup = Journey.requireSetup(server);
            switch (request.action()) {
                case SELECT -> {
                    chart.selected = Journey.knownRoute(server, setup.config(), request.value()).id();
                    chart.loadingUntil = 0;
                }
                case REVIEW, CONFIRM -> {
                    if (!request.value().equals(chart.selected)) throw new IllegalStateException("Select this passage again before reviewing it.");
                    var route = Journey.knownRoute(server, setup.config(), chart.selected);
                    var dock = Journey.registeredDock(server, setup.config());
                    candidate = preview(server, player, setup, dock, route);
                    if (request.action() == JourneyUi.Action.CONFIRM) {
                        if (reviewed == null) throw new IllegalStateException("Review the current passage before confirming.");
                        if (candidate.manifest != null && !reviewed.manifest.equals(candidate.manifest)) {
                            throw new IllegalStateException("Boarding changed. Review the updated split and supply cost.");
                        }
                    }
                    if (!candidate.problem.isEmpty()) throw new IllegalStateException(candidate.problem);
                    Review proof = candidate.proof(setup, route);
                    if (request.action() == JourneyUi.Action.REVIEW) {
                        chart.review = proof;
                    } else {
                        if (!reviewed.equals(proof)) throw new IllegalStateException("The ship, supplies or route changed. Review the updated passage.");
                        var confirmed = candidate;
                        candidate = null;
                        var passage = complete(server, player, setup, route, confirmed);
                        chart.selected = "";
                        notice = passage.stage() == TransferJournal.Stage.IN_TRANSIT
                                ? JourneyTransit.status(server, passage, Journey.operator(player.getCommandSource()))
                                : "Arrived at " + setup.config().destinations().get(route.to()).label() + ".";
                        player.sendMessage(Text.literal(notice), false);
                    }
                }
                case BACK -> { }
                case REFRESH -> {
                    if (chart.lastView != null && !chart.lastView.checkingDock()) chart.loadingUntil = 0;
                }
                case CONTINUE -> {
                    var journal = Journey.requireJournal(server);
                    var passage = journal.current();
                    if (!journal.inTransit() || passage.transit().raid() == null || !passage.transit().raid().boardable()
                            || !request.value().equals(passage.id().toString())) throw new IllegalStateException("Open the current boarding stop before continuing.");
                    Journey.requireDepartureAuthority(player.getCommandSource(), setup.config(), passage.passengers());
                    JourneyTransit.finish(server, journal, passage);
                    notice = "The ship has continued to its destination.";
                }
                default -> throw new IllegalArgumentException("Unknown chart action.");
            }
        } catch (IllegalArgumentException | IllegalStateException | IOException | CommandSyntaxException failure) {
            notice = message(failure);
        }
        sendChart(server, player, chart, false, notice, candidate);
    }

    private static TransferJournal.Prepared complete(MinecraftServer server, ServerPlayerEntity player, Journey.Setup setup, JourneyConfig.Route route,
                                 Preview preview) throws IOException, CommandSyntaxException {
        var journal = Journey.requireJournal(server);
        var draft = Journey.prepare(server, journal, setup, route, preview.quote, preview.stores, preview.manifest);
        try {
            return Journey.completePassage(player.getCommandSource(), journal, draft);
        } catch (IOException | CommandSyntaxException | IllegalArgumentException | IllegalStateException failure) {
            // A review can be retried after a pre-commit failure. Committed evidence stays reserved for recovery.
            try {
                var current = journal.current();
                if (current != null && current.id().equals(draft.id()) && current.stage() == TransferJournal.Stage.PREPARED) {
                    journal.discard(draft.id());
                }
            } catch (IOException | IllegalArgumentException | IllegalStateException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    private static void sendChart(MinecraftServer server, ServerPlayerEntity player, ChartSession chart, boolean open, String notice,
                                  Preview evaluated) {
        JourneyUi.Chart view;
        try {
            var setup = Journey.requireSetup(server);
            var journal = Journey.requireJournal(server);
            if (journal.inTransit()) {
                var passage = journal.current();
                var raid = passage.transit().raid();
                if (raid != null && raid.boardable()) {
                    boolean canContinue = passage.transit().canDepartAt(JourneyTransit.now(server))
                            && passage.passengers().travelerIds().contains(player.getUuid())
                            && (setup.config().crewCanDepart() || Journey.operator(player.getCommandSource()));
                    view = new JourneyUi.Chart(chart.token, setup.config().vessel().name(), "", passage.id().toString(), List.of(), List.of(),
                            List.of(), List.of(), List.of(), List.of(), notice.isEmpty() ? JourneyTransit.status(server, passage, false) : notice,
                            false, false, canContinue);
                    chart.lastView = view;
                    ServerPlayNetworking.send(player, JourneyUi.View.chart(view, open));
                    return;
                }
            }
            var dock = Journey.registeredDock(server, setup.config(), Journey.operator(player.getCommandSource()));
            var config = setup.config();
            var executions = Journey.executions(server);
            var opened = Journey.openedClues(server);
            var routes = RouteDiscovery.knownRoutes(config, executions, opened);
            var edges = routes.stream().map(route -> new JourneyUi.Edge(route.id(), route.from(), route.to(), route.distance(),
                    route.danger() == null ? "" : route.danger().chartLabel())).toList();
            var nodes = RouteDiscovery.chartNodes(config, dock.destination(), dock.visited(), routes, executions, opened);
            var route = routes.stream().filter(candidate -> candidate.id().equals(chart.selected)).findFirst().orElseGet(() ->
                    routes.stream().filter(candidate -> candidate.from().equals(dock.destination())).findFirst().orElse(null));
            String selected = route == null ? "" : route.id();
            if (!selected.equals(chart.selected)) chart.loadingUntil = 0;
            chart.selected = selected;
            var preview = evaluated == null ? preview(server, player, setup, dock, route) : evaluated;
            var totals = preview.quote == null ? List.<JourneyUi.Supply>of() : preview.quote.totals().stream()
                    .map(total -> new JourneyUi.Supply(total.item(), total.aboard(), total.cost(), total.remaining(), total.food())).toList();
            boolean checkingDock = false;
            if (preview.canLoad) {
                try {
                    checkingDock = checkDock(server, chart, config, dock, route);
                    notice = checkingDock ? "Checking the destination…"
                            : "The destination is taking longer to check. Refresh to try again.";
                } catch (IllegalArgumentException | IllegalStateException failure) {
                    notice = message(failure);
                }
            } else {
                chart.loadingUntil = 0;
            }
            if (notice.isEmpty()) notice = preview.problem.isEmpty() ? preview.readyNotice() : preview.problem;
            view = new JourneyUi.Chart(chart.token, config.vessel().name(), dock.destination(), chart.selected, nodes, edges,
                    totals, preview.condition, preview.aboard, preview.ashore, notice, preview.problem.isEmpty(), chart.review != null,
                    false, checkingDock);
        } catch (IllegalArgumentException | IllegalStateException | IOException failure) {
            chart.review = null;
            view = new JourneyUi.Chart(chart.token, "Navigation table", "", "", List.of(), List.of(), List.of(), List.of(),
                    List.of(), List.of(), notice.isEmpty() ? message(failure) : notice, false, false);
        }
        chart.lastView = view;
        ServerPlayNetworking.send(player, JourneyUi.View.chart(view, open));
    }

    private static boolean checkDock(MinecraftServer server, ChartSession chart, JourneyConfig config,
                                     VesselRegistration.Dock dock, JourneyConfig.Route route) {
        int now = server.getTicks();
        if (chart.loadingUntil == 0) chart.loadingUntil = now + DOCK_CHECK_TICKS;
        if (now >= chart.loadingUntil) return false;
        // A different route can hold the lease briefly. The chart refresh retries within this check's deadline.
        DockChunks.tryRequest(server, Journey.passageFootprints(server, config, route, dock.sourceFor(route)));
        return true;
    }

    private static Preview preview(MinecraftServer server, ServerPlayerEntity player, Journey.Setup setup,
                                   VesselRegistration.Dock dock, JourneyConfig.Route route) {
        var aboard = new ArrayList<String>();
        var ashore = new ArrayList<String>();
        List<VesselReadiness.Condition> condition = List.of();
        PassengerManifest manifest = null;
        VesselSupplies.Quote quote = null;
        List<Integer> stores = List.of();
        String problem;
        boolean canLoad = false;
        var config = setup.config();
        try {
            var roster = CrewBoarding.review(server, dock.bounds());
            for (var entry : roster) {
                if (entry.position() == CrewBoarding.Position.ABOARD) aboard.add(boardingName(server, entry));
                if (entry.position() == CrewBoarding.Position.ASHORE) ashore.add(boardingName(server, entry));
            }
            if (route == null) throw new IllegalStateException("No known passage leaves this dock.");
            var bounds = dock.sourceFor(route);
            manifest = CrewBoarding.manifest(server, bounds, roster);
            var evidence = Journey.inspect(server, config, route, bounds, manifest);
            condition = VesselReadiness.evaluate(evidence.source(), config.requiredComponents());
            var costs = VesselSupplies.costs(route, manifest);
            stores = Journey.stores(server, config, bounds, null, costs.isEmpty());
            quote = VesselSupplies.preview(server, evidence, costs, stores);
            VesselReadiness.requireReady(condition);
            manifest.requireBoardingPolicy(config.allowAshore());
            String shortage = quote.shortage(stores.size());
            if (shortage != null) throw new IllegalStateException(shortage);
            VesselTransfer.requirePassengerPilot(server);
            Journey.requireDepartureAuthority(player.getCommandSource(), config, manifest);
            Journey.requireJournal(server).requireEmpty();
            JourneyTransit.emptyFootprint(server, route.danger(), evidence);
            VesselTransfer.validateSupported(server, evidence.source(), evidence.landingBefore(), quote.evidence().landingAfter());
            problem = "";
        } catch (VesselInspection.UnloadedFootprint unloaded) {
            problem = unloaded.getMessage();
            if (route != null) {
                try {
                    requireDockLoadingAuthority(server, player, config, dock.sourceFor(route));
                    canLoad = true;
                } catch (IllegalArgumentException | IllegalStateException | IOException failure) {
                    problem = message(failure);
                }
            }
        } catch (IllegalArgumentException | IllegalStateException | IOException failure) {
            problem = message(failure);
        }
        return new Preview(aboard, ashore, condition, manifest, quote, stores, problem, canLoad);
    }

    private static void requireDockLoadingAuthority(MinecraftServer server, ServerPlayerEntity player, JourneyConfig config,
                                                    AreaBounds source) throws IOException {
        VesselTransfer.requirePassengerPilot(server);
        Journey.requireJournal(server).requireEmpty();
        var world = VesselInspection.worldFor(server, source);
        boolean eligible = PlayRuntime.eligiblePlayers(server).contains(player) && !player.hasVehicle() && !player.hasPassengers();
        if (CrewBoarding.onlinePosition(player.getServerWorld() == world, VesselInspection.box(source),
                player.getBoundingBox(), eligible) != CrewBoarding.Position.ABOARD) {
            throw new IllegalStateException("Board the ship before reviewing departure.");
        }
        if (!config.crewCanDepart() && !Journey.operator(player.getCommandSource())) {
            throw new IllegalStateException("An operator aboard must review departure under this expedition's departure policy.");
        }
    }

    private static String boardingName(MinecraftServer server, CrewBoarding.Entry entry) {
        var player = server.getPlayerManager().getPlayer(entry.id());
        if (player != null) return Profiles.displayName(player, player.getName()).getString();
        String fallback = server.getUserCache().getByUuid(entry.id())
                .map(profile -> profile.getName()).orElse(entry.label());
        try {
            var card = Profiles.publicCard(server, entry.id(), entry.id().toString());
            return card.revision() == 0 ? fallback : card.name();
        } catch (IOException | IllegalStateException unavailable) {
            return fallback;
        }
    }

    static String message(Exception failure) {
        if (failure instanceof IOException) {
            LOGGER.warn("Journey could not read or save campaign data", failure);
            return "Journey could not read or save campaign data. Check the server log.";
        }
        String message = failure.getMessage();
        if (message == null || message.isBlank()) return "Journey could not complete this action.";
        return message.length() > 350 ? message.substring(0, 350) : message;
    }

    private static final class ChartSession {
        final UUID token = UUID.randomUUID();
        String selected = "";
        Review review;
        JourneyUi.Chart lastView;
        int lastRequest;
        int loadingUntil;

        ChartSession(int tick) { lastRequest = tick; }
    }

    private record Preview(List<String> aboard, List<String> ashore, List<VesselReadiness.Condition> condition, PassengerManifest manifest,
                           VesselSupplies.Quote quote, List<Integer> stores, String problem, boolean canLoad) {
        String readyNotice() {
            var cargo = quote.evidence().cargo();
            if (cargo.isEmpty()) return "Ready to depart.";
            long aircraft = cargo.stream().filter(entry -> DeckCargo.aircraft(entry.type())).count();
            return "Ready to depart. Aircraft: " + aircraft + " · Cushions: " + (cargo.size() - aircraft);
        }

        Review proof(Journey.Setup setup, JourneyConfig.Route route) throws IOException {
            var evidence = quote.evidence();
            return new Review(setup.configHash(), route.id(), manifest, quote.totals(), hash(VesselInspection.forReview(evidence.source())),
                    hash(evidence.landingBefore()), hash(VesselInspection.forReview(evidence.landingAfter())),
                    VesselInspection.reviewCargo(evidence.cargo()));
        }

        private static String hash(AreaSnapshot snapshot) throws IOException {
            return TransferJournal.fingerprint(AreaSnapshotCodec.encode(snapshot).bytes());
        }
    }

    private record Review(String config, String route, PassengerManifest manifest, List<VesselSupplies.Total> supplies,
                          String source, String landing, String debit, List<DeckCargo> cargo) {}
}
