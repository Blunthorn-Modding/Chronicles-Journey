package io.github.chronicle.journey.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.chronicle.journey.Journey;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = "net.minecraft.entity.passive.BeeEntity$GrowCropsGoal")
abstract class BeeGrowthMixin {
    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/World;setBlockState(Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/block/BlockState;)Z"))
    private boolean journey$preventBeeFertilizing(World world, BlockPos pos, BlockState grown, Operation<Boolean> original) {
        return !Journey.preventsResourceGrowth(world, world.getBlockState(pos)) && original.call(world, pos, grown);
    }
}
