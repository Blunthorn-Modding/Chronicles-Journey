package io.github.chronicle.journey.mixin;

import io.github.chronicle.journey.Journey;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Keeps both physical copies stable until Journey publishes the new dock. */
@Mixin(AbstractFurnaceBlockEntity.class)
abstract class SmelterTransferMixin {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private static void journey$holdSmelting(net.minecraft.world.World world, BlockPos pos, BlockState state,
                                             AbstractFurnaceBlockEntity furnace, CallbackInfo callback) {
        if (world instanceof ServerWorld serverWorld && Journey.holdsTransferCell(serverWorld, pos)) callback.cancel();
    }

    @Inject(method = {"canInsert", "canExtract"}, at = @At("HEAD"), cancellable = true, require = 2)
    private void journey$holdSmelterAutomation(int slot, ItemStack stack, Direction side, CallbackInfoReturnable<Boolean> callback) {
        var furnace = (AbstractFurnaceBlockEntity) (Object) this;
        if (furnace.getWorld() instanceof ServerWorld world && Journey.holdsTransferCell(world, furnace.getPos())) {
            callback.setReturnValue(false);
        }
    }
}
