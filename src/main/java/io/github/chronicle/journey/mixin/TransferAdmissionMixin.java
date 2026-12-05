package io.github.chronicle.journey.mixin;

import io.github.chronicle.journey.Journey;
import java.net.SocketAddress;
import net.minecraft.network.ClientConnection;
import net.minecraft.server.PlayerManager;
import net.minecraft.server.PlayerConfigEntry;
import net.minecraft.server.network.ConnectedClientData;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PlayerManager.class)
abstract class TransferAdmissionMixin {
    @Inject(method = "checkCanJoin", at = @At("HEAD"), cancellable = true)
    private void journey$denyLogin(SocketAddress address, PlayerConfigEntry player, CallbackInfoReturnable<Text> callback) {
        if (Journey.blocksAdmission(((PlayerManager) (Object) this).getServer(), player.id())) callback.setReturnValue(journey$holdMessage());
    }

    @Inject(method = "onPlayerConnect", at = @At("HEAD"), cancellable = true)
    private void journey$blockAdmission(ClientConnection connection, ServerPlayerEntity player,
                                        ConnectedClientData data, CallbackInfo callback) {
        if (Journey.blocksAdmission(player.getEntityWorld().getServer(), player.getUuid())) {
            connection.disconnect(journey$holdMessage());
            callback.cancel();
        }
    }

    @org.spongepowered.asm.mixin.Unique
    private static Text journey$holdMessage() {
        return Text.literal("A Journey vessel transfer is awaiting recovery. Try again after the operator completes it.");
    }
}
