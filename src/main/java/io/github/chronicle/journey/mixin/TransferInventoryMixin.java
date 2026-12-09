package io.github.chronicle.journey.mixin;

import io.github.chronicle.journey.Journey;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.HopperBlockEntity;
import net.minecraft.inventory.Inventory;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Prevents vanilla hopper and dropper access to reserved ship cargo between checkpoints. */
@Mixin(HopperBlockEntity.class)
abstract class TransferInventoryMixin {
    @Inject(method = "getBlockInventoryAt", at = @At("HEAD"), cancellable = true)
    private static void reserveTransferInventory(World world, BlockPos pos, BlockState state,
                                                 CallbackInfoReturnable<Inventory> callback) {
        if (world instanceof ServerWorld serverWorld && Journey.holdsTransferCell(serverWorld, pos)) {
            callback.setReturnValue(null);
        }
    }
}
