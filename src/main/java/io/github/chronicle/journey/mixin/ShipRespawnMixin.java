package io.github.chronicle.journey.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.chronicle.core.authoring.AuthoringSite;
import io.github.chronicle.core.server.AutomaticPlayerSpawns;
import io.github.chronicle.core.spawn.SpawnBinding;
import io.github.chronicle.journey.JourneyRespawns;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Projects attached ship Points before Core validates their former world position. */
@Mixin(value = AutomaticPlayerSpawns.class, remap = false)
abstract class ShipRespawnMixin {
    @WrapOperation(
            method = "respawn",
            at = @At(value = "INVOKE", remap = false,
                    target = "Lio/github/chronicle/core/server/SpawnAuthoring;safePolicyDestination"))
    private static AuthoringSite.Location journey$resolveManualShipRespawn(MinecraftServer server, SpawnBinding binding,
                                                                            Operation<AuthoringSite.Location> original,
                                                                            ServerPlayerEntity player) {
        var destination = JourneyRespawns.resolve(server, binding, true, player);
        return destination == null ? original.call(server, binding) : destination;
    }

    @WrapOperation(
            method = "respawn",
            at = @At(value = "INVOKE", remap = false,
                    target = "Lio/github/chronicle/core/server/SpawnAuthoring;safePinnedDestination"))
    private static AuthoringSite.Location journey$resolveRoleShipRespawn(MinecraftServer server, SpawnBinding binding,
                                                                          Operation<AuthoringSite.Location> original,
                                                                          ServerPlayerEntity player) {
        var destination = JourneyRespawns.resolve(server, binding, false, player);
        return destination == null ? original.call(server, binding) : destination;
    }
}
