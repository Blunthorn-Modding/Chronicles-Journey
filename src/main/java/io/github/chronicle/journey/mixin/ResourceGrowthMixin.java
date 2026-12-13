package io.github.chronicle.journey.mixin;

import io.github.chronicle.journey.Journey;
import net.minecraft.block.AbstractBlock;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.random.Random;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractBlock.AbstractBlockState.class)
abstract class ResourceGrowthMixin {
    @Inject(method = "randomTick", at = @At("HEAD"), cancellable = true)
    private void journey$preventNaturalGrowth(ServerWorld world, BlockPos pos, Random random, CallbackInfo callback) {
        if (Journey.preventsResourceGrowth(world, (AbstractBlock.AbstractBlockState) (Object) this)) callback.cancel();
    }
}
