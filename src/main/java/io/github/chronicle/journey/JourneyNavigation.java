package io.github.chronicle.journey;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.chronicle.core.areas.AreaSnapshot;
import io.github.chronicle.core.areas.AreaSnapshotCodec;
import io.github.chronicle.core.server.Departures;
import io.github.chronicle.core.server.PlayRuntime;
import io.github.chronicle.core.server.Profiles;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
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
            if (request.action() == JourneyUi.Action.SAVE) JourneyExpeditionEditor.save(context.server(), player, request);
            else request(context.server(), player, request);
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
            var dock = Journey.registeredDock(server, setup.config());
            if (VesselInspection.loadedWorld(server, dock.bounds()) != player.getEntityWorld()
                    || !VesselInspection.box(dock.bounds()).contains(Vec3d.ofCenter(table))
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
                case SELECT -> chart.selected = Journey.knownRoute(server, setup.config(), request.value()).id();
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
                        complete(server, player, setup, route, confirmed);
                        chart.selected = "";
                        notice = "Arrived at " + setup.config().destinations().get(route.to()).label() + ".";
                        player.sendMessage(Text.literal(notice), false);
                    }
                }
                case BACK, REFRESH -> { }
                default -> throw new IllegalArgumentException("Unknown chart action.");
            }
        } catch (IllegalArgumentException | IllegalStateException | IOException | CommandSyntaxException failure) {
            notice = message(failure);
        }
        sendChart(server, player, chart, false, notice, candidate);
    }

    private static void complete(MinecraftServer server, ServerPlayerEntity player, Journey.Setup setup, JourneyConfig.Route route,
                                 Preview preview) throws IOException, CommandSyntaxException {
        var journal = Journey.requireJournal(server);
        var draft = Journey.prepare(journal, setup, route, preview.quote, preview.stores, preview.manifest);
        try {
            Journey.completePassage(player.getCommandSource(), journal, draft);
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
            var dock = Journey.registeredDock(server, setup.config());
            var config = setup.config();
            var routes = RouteDiscovery.knownRoutes(config, Journey.executions(server));
            var known = new HashSet<String>();
            known.add(dock.destination());
            var edges = routes.stream().map(route -> {
                known.add(route.from());
                known.add(route.to());
                return new JourneyUi.Edge(route.id(), route.from(), route.to(), route.distance());
            }).toList();
            var nodes = config.destinations().values().stream().filter(destination -> known.contains(destination.id()))
                    .map(destination -> new JourneyUi.Node(destination.id(), destination.label(), destination.x(), destination.y())).toList();
            var route = routes.stream().filter(candidate -> candidate.id().equals(chart.selected)).findFirst().orElseGet(() ->
                    routes.stream().filter(candidate -> candidate.from().equals(dock.destination())).findFirst().orElse(null));
            chart.selected = route == null ? "" : route.id();
            var preview = evaluated == null ? preview(server, player, setup, dock, route) : evaluated;
            var totals = preview.quote == null ? List.<JourneyUi.Supply>of() : preview.quote.totals().stream()
                    .map(total -> new JourneyUi.Supply(total.item(), total.aboard(), total.cost(), total.remaining(), total.food())).toList();
            if (notice.isEmpty()) notice = preview.problem.isEmpty() ? "Ready to depart." : preview.problem;
            view = new JourneyUi.Chart(chart.token, config.vessel().name(), dock.destination(), chart.selected, nodes, edges,
                    totals, preview.condition, preview.aboard, preview.ashore, notice, preview.problem.isEmpty(), chart.review != null);
        } catch (IllegalArgumentException | IllegalStateException | IOException failure) {
            chart.review = null;
            view = new JourneyUi.Chart(chart.token, "Navigation table", "", "", List.of(), List.of(), List.of(), List.of(),
                    List.of(), List.of(), notice.isEmpty() ? message(failure) : notice, false, false);
        }
        chart.lastView = view;
        ServerPlayNetworking.send(player, JourneyUi.View.chart(view, open));
    }

    private static Preview preview(MinecraftServer server, ServerPlayerEntity player, Journey.Setup setup,
                                   VesselRegistration.Dock dock, JourneyConfig.Route route) {
        var aboard = new ArrayList<String>();
        var ashore = new ArrayList<String>();
        var condition = new ArrayList<String>();
        PassengerManifest manifest = null;
        VesselSupplies.Quote quote = null;
        List<Integer> stores = List.of();
        String problem;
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
            for (var component : config.requiredComponents()) {
                var problems = VesselReadiness.problems(evidence.source(), List.of(component));
                condition.add(problems.isEmpty() ? component.label() + " ready" : problems.getFirst());
            }
            var costs = VesselSupplies.costs(route, manifest);
            stores = Journey.stores(server, config, bounds, null, costs.isEmpty());
            quote = VesselSupplies.preview(server, evidence, costs, stores);
            VesselReadiness.requireReady(evidence.source(), config.requiredComponents());
            manifest.requireBoardingPolicy(config.allowAshore());
            String shortage = quote.shortage(stores.size());
            if (shortage != null) throw new IllegalStateException(shortage);
            VesselTransfer.requirePassengerPilot(server);
            Journey.requireDepartureAuthority(player.getCommandSource(), config, manifest);
            Journey.requireJournal(server).requireEmpty();
            VesselTransfer.validateSupported(server, evidence.source(), evidence.landingBefore(), quote.evidence().landingAfter());
            problem = "";
        } catch (IllegalArgumentException | IllegalStateException | IOException failure) {
            problem = message(failure);
        }
        return new Preview(aboard, ashore, condition, manifest, quote, stores, problem);
    }

    private static String boardingName(MinecraftServer server, CrewBoarding.Entry entry) {
        var player = server.getPlayerManager().getPlayer(entry.id());
        if (player != null) return Profiles.displayName(player, player.getName()).getString();
        String fallback = server.getApiServices().nameToIdCache().getByUuid(entry.id())
                .map(profile -> profile.name()).orElse(entry.label());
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

        ChartSession(int tick) { lastRequest = tick; }
    }

    private record Preview(List<String> aboard, List<String> ashore, List<String> condition, PassengerManifest manifest,
                           VesselSupplies.Quote quote, List<Integer> stores, String problem) {
        Review proof(Journey.Setup setup, JourneyConfig.Route route) throws IOException {
            var evidence = quote.evidence();
            return new Review(setup.configHash(), route.id(), manifest, quote.totals(), hash(evidence.source()),
                    hash(evidence.landingBefore()), hash(evidence.landingAfter()));
        }

        private static String hash(AreaSnapshot snapshot) throws IOException {
            return TransferJournal.fingerprint(AreaSnapshotCodec.encode(snapshot).bytes());
        }
    }

    private record Review(String config, String route, PassengerManifest manifest, List<VesselSupplies.Total> supplies,
                          String source, String landing, String debit) {}
}
