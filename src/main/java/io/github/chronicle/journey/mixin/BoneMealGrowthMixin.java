package io.github.chronicle.journey.mixin;

import io.github.chronicle.journey.Journey;
import net.minecraft.item.BoneMealItem;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BoneMealItem.class)
abstract class BoneMealGrowthMixin {
    @Inject(method = "useOnFertilizable", at = @At("HEAD"), cancellable = true)
    private static void journey$preventFertilizing(ItemStack stack, World world, BlockPos pos, CallbackInfoReturnable<Boolean> callback) {
        if (Journey.preventsResourceGrowth(world, world.getBlockState(pos))) callback.setReturnValue(false);
    }
}
