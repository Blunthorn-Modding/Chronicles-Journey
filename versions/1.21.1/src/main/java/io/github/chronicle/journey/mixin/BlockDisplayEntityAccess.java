package io.github.chronicle.journey.mixin;

import net.minecraft.block.BlockState;
import net.minecraft.entity.decoration.DisplayEntity.BlockDisplayEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Accesses the 1.21.1 block-display state setter without changing the saved entity format. */
@Mixin(BlockDisplayEntity.class)
public interface BlockDisplayEntityAccess {
    @Invoker("setBlockState") void journey$setBlockState(BlockState state);
}
