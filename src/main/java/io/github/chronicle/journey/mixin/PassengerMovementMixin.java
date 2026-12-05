package io.github.chronicle.journey.mixin;

import io.github.chronicle.journey.Journey;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ServerPlayNetworkHandler.class, priority = 1100)
abstract class PassengerMovementMixin {
    @Shadow public ServerPlayerEntity player;
    @Shadow private Vec3d requestedTeleportPos;
    @Shadow public abstract void requestTeleport(double x, double y, double z, float yaw, float pitch);

    @Inject(method = "onPlayerMove", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/NetworkThreadUtils;forceMainThread(Lnet/minecraft/network/packet/Packet;Lnet/minecraft/network/listener/PacketListener;Lnet/minecraft/server/world/ServerWorld;)V",
            shift = At.Shift.AFTER), cancellable = true)
    private void journey$holdPassengerPosition(PlayerMoveC2SPacket packet, CallbackInfo callback) {
        if (requestedTeleportPos != null || !packet.changesPosition()
                || !Journey.holdsPassenger(player.getEntityWorld().getServer(), player.getUuid())) return;
        if (packet.getX(player.getX()) == player.getX() && packet.getY(player.getY()) == player.getY()
                && packet.getZ(player.getZ()) == player.getZ()) return;
        requestTeleport(player.getX(), player.getY(), player.getZ(), player.getYaw(), player.getPitch());
        callback.cancel();
    }
}
