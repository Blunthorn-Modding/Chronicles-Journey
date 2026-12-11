package io.github.chronicle.journey.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.chronicle.journey.Journey;
import net.minecraft.network.packet.Packet;
import net.minecraft.server.PlayerManager;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.GameRules;
import net.minecraft.world.MutableWorldProperties;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Supplies the transit weather to vanilla's weather tick and isolates its state transitions. */
@Mixin(ServerWorld.class)
abstract class TransitWeatherMixin {
    @WrapOperation(method = "tickWeather", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/GameRules;getBoolean(Lnet/minecraft/world/GameRules$Key;)Z"))
    private boolean journey$weatherCycle(GameRules rules, GameRules.Key<GameRules.BooleanRule> key, Operation<Boolean> original) {
        return !Journey.isTransitWorld((ServerWorld) (Object) this) && original.call(rules, key);
    }

    @WrapOperation(method = "tickWeather", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/MutableWorldProperties;isRaining()Z", ordinal = 1))
    private boolean journey$rain(MutableWorldProperties properties, Operation<Boolean> original) {
        var world = (ServerWorld) (Object) this;
        return Journey.isTransitWorld(world) ? Journey.isTransitStorm(world) : original.call(properties);
    }

    @WrapOperation(method = "tickWeather", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/MutableWorldProperties;isThundering()Z", ordinal = 1))
    private boolean journey$thunder(MutableWorldProperties properties, Operation<Boolean> original) {
        var world = (ServerWorld) (Object) this;
        return Journey.isTransitWorld(world) ? Journey.isTransitStorm(world) : original.call(properties);
    }

    @WrapOperation(method = "tickWeather", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/PlayerManager;sendToAll(Lnet/minecraft/network/packet/Packet;)V"))
    private void journey$broadcastWeather(PlayerManager players, Packet<?> packet, Operation<Void> original) {
        var world = (ServerWorld) (Object) this;
        if (Journey.isTransitWorld(world)) {
            players.sendToDimension(packet, world.getRegistryKey());
        } else if (players.getPlayerList().stream().anyMatch(player -> Journey.isTransitWorld(player.getEntityWorld()))) {
            for (var player : players.getPlayerList()) {
                if (!Journey.isTransitWorld(player.getEntityWorld())) player.networkHandler.sendPacket(packet);
            }
        } else {
            original.call(players, packet);
        }
    }
}
