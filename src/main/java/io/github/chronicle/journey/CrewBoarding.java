package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.authoring.AuthoringSite;
import io.github.chronicle.core.server.Departures;
import io.github.chronicle.core.server.PlayRuntime;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtSizeTracker;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

/** Projects the crew split from current participation and actual vessel occupancy. */
final class CrewBoarding {
    private static final int MAX_SAVED_PLAYER_BYTES = 8 * 1024 * 1024;

    private CrewBoarding() {}

    static List<Entry> review(MinecraftServer server, AuthoringSite.Region region) {
        if (!server.isOnThread()) throw new IllegalStateException("Boarding review requires the server thread.");
        AreaBounds bounds = AreaBounds.from(region);
        var source = VesselInspection.loadedWorld(server, bounds);
        var state = Departures.state(server);
        if (state.concluded().isPresent()) throw new IllegalStateException("The campaign has concluded.");
        var crew = PlayRuntime.service(server).state().participants().stream().filter(id -> !state.isDeparted(id)).sorted().toList();
        if (crew.size() > PassengerManifest.MAX_CREW) throw new IllegalStateException("Boarding review supports up to 32 enrolled crew.");
        Set<UUID> eligible = Set.copyOf(PlayRuntime.eligibleIds(server));
        Map<UUID, ServerPlayerEntity> online = server.getPlayerManager().getPlayerList().stream()
                .collect(Collectors.toMap(ServerPlayerEntity::getUuid, Function.identity()));
        Box hull = VesselInspection.box(bounds);
        var entries = new ArrayList<Entry>();
        for (UUID id : crew) {
            var player = online.get(id);
            if (player == null) {
                var saved = savedPosition(server, id);
                var position = saved == null ? Position.UNKNOWN : offlinePosition(bounds.dimension().equals(saved.dimension()),
                        hull, saved.feet().x, saved.feet().y, saved.feet().z);
                entries.add(new Entry(id, "Offline crew " + id, position));
            } else {
                boolean canTravel = eligible.contains(id) && !player.hasVehicle() && !player.hasPassengers();
                entries.add(new Entry(id, player.getName().getString(), onlinePosition(player.getEntityWorld() == source,
                        hull, player.getBoundingBox(), canTravel)));
            }
        }
        Set<UUID> enrolled = Set.copyOf(crew);
        online.values().stream().filter(player -> player.getEntityWorld() == source && !enrolled.contains(player.getUuid())
                        && player.getBoundingBox().intersects(hull)).sorted(java.util.Comparator.comparing(ServerPlayerEntity::getUuid))
                .forEach(player -> entries.add(new Entry(player.getUuid(), player.getName().getString(), Position.VISITOR_ABOARD)));
        return List.copyOf(entries);
    }

    static PassengerManifest manifest(MinecraftServer server, AuthoringSite.Region region, List<Entry> roster) {
        var travelers = new ArrayList<PassengerManifest.Traveler>();
        var ashore = new ArrayList<UUID>();
        var bounds = AreaBounds.from(region);
        for (var entry : roster) {
            switch (entry.position()) {
                case ABOARD -> {
                    var player = server.getPlayerManager().getPlayer(entry.id());
                    PassengerTravel.requireStanding(player, player.getEntityWorld(), player.getEntityPos());
                    travelers.add(new PassengerManifest.Traveler(entry.id(),
                            player.getEntityPos().subtract(bounds.min().x(), bounds.min().y(), bounds.min().z())));
                }
                case ASHORE -> ashore.add(entry.id());
                default -> throw new IllegalStateException(entry.label() + ": " + entry.position().problem);
            }
        }
        if (travelers.isEmpty()) throw new IllegalStateException("Boarding requires at least one eligible crew member aboard.");
        var manifest = new PassengerManifest(travelers, ashore);
        manifest.validateBounds(bounds);
        return manifest;
    }

    static Position onlinePosition(boolean inSource, Box hull, Box body, boolean canTravel) {
        if (!inSource || !hull.intersects(body)) return Position.ASHORE;
        if (!canTravel || !hull.contains(body.minX, body.minY, body.minZ)
                || body.maxX > hull.maxX || body.maxY > hull.maxY || body.maxZ > hull.maxZ) return Position.CANNOT_BOARD;
        return Position.ABOARD;
    }

    static SavedPosition savedPosition(MinecraftServer server, UUID id) {
        var path = server.getSavePath(WorldSavePath.PLAYERDATA).resolve(id + ".dat");
        try {
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > MAX_SAVED_PLAYER_BYTES) {
                return null;
            }
            var saved = NbtIo.readCompressed(path, NbtSizeTracker.of(32L * 1024 * 1024));
            var world = saved.getString("Dimension").orElse("");
            var position = saved.getListOrEmpty("Pos");
            if (!AuthoringSite.NAMESPACED_ID.matcher(world).matches() || position.size() != 3) return null;
            var feet = new Vec3d(position.getDouble(0, Double.NaN), position.getDouble(1, Double.NaN), position.getDouble(2, Double.NaN));
            if (!Double.isFinite(feet.x) || !Double.isFinite(feet.y) || !Double.isFinite(feet.z)) return null;
            return new SavedPosition(world, feet);
        } catch (IOException | RuntimeException invalid) {
            return null;
        }
    }

    static Position offlinePosition(boolean inSource, Box hull, double x, double y, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) return Position.UNKNOWN;
        // Use a conservative player-sized envelope around the saved position until login can prove exact occupancy.
        var lastPosition = new Box(x - 1, y - 1, z - 1, x + 1, y + 3, z + 1);
        return inSource && hull.intersects(lastPosition) ? Position.OFFLINE_ABOARD : Position.ASHORE;
    }

    static List<String> summary(List<Entry> crew) {
        var lines = new ArrayList<String>();
        lines.add("Travels: " + names(crew, Position.ABOARD));
        lines.add("Stays ashore: " + names(crew, Position.ASHORE));
        if (crew.stream().noneMatch(entry -> entry.position() == Position.ABOARD)) lines.add("Boarding requires at least one eligible crew member aboard.");
        for (Entry entry : crew) {
            if (!entry.position().problem.isEmpty()) lines.add(entry.label() + ": " + entry.position().problem);
        }
        return List.copyOf(lines);
    }

    private static String names(List<Entry> crew, Position position) {
        String result = crew.stream().filter(entry -> entry.position() == position).map(Entry::label)
                .collect(Collectors.joining(", "));
        return result.isEmpty() ? "none" : result;
    }

    enum Position {
        ABOARD(""), ASHORE(""), CANNOT_BOARD("Step fully aboard on foot as an eligible crew member."),
        OFFLINE_ABOARD("Last saved aboard. Resolve their position before moving the vessel."),
        UNKNOWN("Last saved position is unavailable."), VISITOR_ABOARD("A visitor is inside the vessel footprint.");

        final String problem;

        Position(String problem) { this.problem = problem; }
    }

    record Entry(UUID id, String label, Position position) {}

    record SavedPosition(String dimension, Vec3d feet) {
        boolean at(AreaBounds bounds, PassengerManifest.Traveler traveler) {
            return bounds.dimension().equals(dimension) && feet.squaredDistanceTo(traveler.feet(bounds)) <= 1e-14;
        }
    }
}
