package io.github.chronicle.journey;

import io.github.chronicle.core.authoring.AuthoringSite;
import io.github.chronicle.core.server.SpawnAuthoring;
import io.github.chronicle.core.spawn.SpawnBinding;
import io.github.chronicle.core.spawn.SpawnDestinationValidator;
import java.io.IOException;
import net.minecraft.block.Blocks;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;

/** Resolves registered ship Points without changing Core's normal respawn policy rules. */
public final class JourneyRespawns {
    private JourneyRespawns() {}

    /** Returns a ship destination, or {@code null} when the Core binding is not attached to this vessel. */
    public static AuthoringSite.Location resolve(MinecraftServer server, SpawnBinding binding, boolean manual, ServerPlayerEntity player) {
        var destination = shipPoint(server, binding, player);
        if (destination == null) return null;
        if (manual && !binding.equals(SpawnAuthoring.service(server).state().bindings().get(binding.purpose()))) {
            throw new IllegalStateException("Spawn policy is stale; assign the current purpose again.");
        }
        if (server.isHardcore()) {
            throw new IllegalStateException("Ship respawns are unavailable in Hardcore.");
        }
        var verdict = SpawnDestinationValidator.validate(new MinecraftWorld(server), destination);
        if (!verdict.safe()) throw new IllegalStateException(verdict.reason());
        return destination;
    }

    private static AuthoringSite.Location shipPoint(MinecraftServer server, SpawnBinding binding, ServerPlayerEntity player) {
        try {
            return VesselSites.shipPoint(server, binding, player.getUuid());
        } catch (IOException exception) {
            throw new IllegalStateException("Could not resolve the ship respawn Point.", exception);
        }
    }

    /** Mirrors Core's loaded-world safety adapter for a projected, current vessel Point. */
    private static final class MinecraftWorld implements SpawnDestinationValidator.World {
        private final MinecraftServer server;

        private MinecraftWorld(MinecraftServer server) {
            this.server = server;
        }

        @Override public boolean hasDimension(String dimension) {
            return world(dimension) != null;
        }

        @Override public boolean isChunkLoaded(String dimension, int x, int z) {
            var world = world(dimension);
            return world != null && world.getChunkManager().isChunkLoaded(x >> 4, z >> 4);
        }

        @Override public boolean withinWorldBorder(String dimension, int x, int y, int z) {
            var world = world(dimension);
            return world != null && world.getWorldBorder().contains(new BlockPos(x, y, z));
        }

        @Override public boolean withinBuildLimits(String dimension, int x, int y, int z) {
            var world = world(dimension);
            return world != null && world.isInBuildLimit(new BlockPos(x, y, z));
        }

        @Override public boolean hasSolidSupport(String dimension, int x, int y, int z) {
            var world = world(dimension);
            var position = new BlockPos(x, y, z);
            return world != null && world.getBlockState(position).isSolidBlock(world, position);
        }

        @Override public boolean hasClearStandingRoom(String dimension, double x, double y, double z) {
            var world = world(dimension);
            return world != null && world.isSpaceEmpty(new Box(x - .3, y, z - .3, x + .3, y + 1.8, z + .3));
        }

        @Override public boolean hasHazard(String dimension, double minX, double minY, double minZ,
                                           double maxX, double maxY, double maxZ) {
            var world = world(dimension);
            if (world == null) return true;
            for (int x = (int) Math.floor(minX); x <= (int) Math.floor(maxX); x++) {
                for (int y = (int) Math.floor(minY); y <= (int) Math.floor(maxY); y++) {
                    for (int z = (int) Math.floor(minZ); z <= (int) Math.floor(maxZ); z++) {
                        var state = world.getBlockState(new BlockPos(x, y, z));
                        if (!state.getFluidState().isEmpty() || state.isOf(Blocks.FIRE)
                                || state.isOf(Blocks.SOUL_FIRE) || state.isOf(Blocks.MAGMA_BLOCK)) return true;
                    }
                }
            }
            return false;
        }

        private ServerWorld world(String dimension) {
            try {
                return server.getWorld(RegistryKey.of(RegistryKeys.WORLD, Identifier.of(dimension)));
            } catch (IllegalArgumentException ignored) {
                return null;
            }
        }
    }
}
