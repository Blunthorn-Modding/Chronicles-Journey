package io.github.chronicle.journey;

import io.github.chronicle.core.areas.AreaBounds;
import io.github.chronicle.core.server.RegionAccess;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Set;
import net.minecraft.entity.EntityPose;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

/** Replays only confirmed player moves, with the original deck available until all arrivals are saved. */
final class PassengerTravel {
    private PassengerTravel() {}

    static void requireStanding(ServerPlayerEntity player, ServerWorld world, Vec3d feet) {
        BlockPos deck = BlockPos.ofFloored(feet).down();
        if (!player.isAlive() || player.isSpectator() || player.hasVehicle() || player.hasPassengers()
                || player.getPose() != EntityPose.STANDING || feet.y != Math.floor(feet.y)
                || !world.getBlockState(deck).isSideSolidFullSquare(world, deck, Direction.UP)
                || !world.isSpaceEmpty(player, PassengerManifest.bodyAt(feet))) {
            throw new IllegalStateException(player.getName().getString() + " needs a clear standing position on a solid deck.");
        }
    }

    static void requireSaved(MinecraftServer server, PassengerManifest manifest, AreaBounds bounds) throws IOException {
        for (var traveler : manifest.travelers()) {
            var saved = CrewBoarding.savedPosition(server, traveler.id());
            if (saved == null || !saved.at(bounds, traveler)) {
                throw new IOException("Traveler " + traveler.id() + " does not have the expected saved position in " + bounds.dimension() + ".");
            }
        }
    }

    static void requireAt(MinecraftServer server, PassengerManifest manifest, AreaBounds bounds) {
        for (var traveler : manifest.travelers()) {
            var actual = position(server, traveler);
            if (actual == null || !actual.at(bounds, traveler)) throw unexpected(traveler);
        }
    }

    static void arrive(MinecraftServer server, TransferJournal.Prepared draft, ServerWorld origin, ServerWorld landing)
            throws IOException {
        var source = draft.source().bounds();
        var target = draft.landingAfter().bounds();
        var manifest = draft.passengers();
        var moving = new ArrayList<Move>();
        for (var traveler : manifest.travelers()) {
            var actual = position(server, traveler);
            if (actual != null && actual.at(target, traveler)) continue;
            if (actual == null || !actual.at(source, traveler)) throw unexpected(traveler);
            var player = server.getPlayerManager().getPlayer(traveler.id());
            if (player == null) {
                throw new IllegalStateException("Traveler " + traveler.id() + " must reconnect aboard before the Journey can resume.");
            }
            Vec3d destination = traveler.feet(target);
            requireStanding(player, origin, traveler.feet(source));
            requireStanding(player, landing, destination);
            if (!RegionAccess.canTeleport(player, landing, destination)) {
                throw new IllegalStateException("Core Region access denied the arrival of " + player.getName().getString() + ".");
            }
            moving.add(new Move(player, destination));
        }
        for (var move : moving) {
            var player = move.player();
            var feet = move.feet();
            if (!player.teleport(landing, feet.x, feet.y, feet.z, Set.of(), player.getYaw(), player.getPitch(), false)) {
                throw new IllegalStateException("Minecraft refused the arrival of " + player.getName().getString() + ".");
            }
        }
        requireAt(server, manifest, target);
        server.getPlayerManager().saveAllPlayerData();
        requireSaved(server, manifest, target);
    }

    private static CrewBoarding.SavedPosition position(MinecraftServer server, PassengerManifest.Traveler traveler) {
        var online = server.getPlayerManager().getPlayer(traveler.id());
        return online == null ? CrewBoarding.savedPosition(server, traveler.id())
                : new CrewBoarding.SavedPosition(online.getEntityWorld().getRegistryKey().getValue().toString(), online.getEntityPos());
    }

    private static IllegalStateException unexpected(PassengerManifest.Traveler traveler) {
        return new IllegalStateException("Traveler " + traveler.id() + " is outside the Journey checkpoint position.");
    }

    private record Move(ServerPlayerEntity player, Vec3d feet) {}
}
