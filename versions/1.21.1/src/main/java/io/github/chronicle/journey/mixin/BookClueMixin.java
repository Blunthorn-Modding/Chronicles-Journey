package io.github.chronicle.journey.mixin;

import io.github.chronicle.journey.Journey;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.WrittenBookItem;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Observes a completed server-side opening, alongside Core's own book Event source. */
@Mixin(value = WrittenBookItem.class, priority = 900)
abstract class BookClueMixin {
    @Inject(method = "use", at = @At("RETURN"))
    private void journey$observeOpening(World world, PlayerEntity user, Hand hand, CallbackInfoReturnable<net.minecraft.util.TypedActionResult<net.minecraft.item.ItemStack>> result) {
        if (user instanceof ServerPlayerEntity player && result.getReturnValue().getResult().isAccepted()) {
            Journey.recordBookClue(player, player.getStackInHand(hand));
        }
    }
}
