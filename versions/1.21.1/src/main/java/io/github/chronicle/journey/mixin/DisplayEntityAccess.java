package io.github.chronicle.journey.mixin;

import net.minecraft.entity.decoration.DisplayEntity;
import net.minecraft.util.math.AffineTransformation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Restores the display configuration calls that were private in Minecraft 1.21.1. */
@Mixin(DisplayEntity.class)
public interface DisplayEntityAccess {
    @Invoker("setTransformation") void journey$setTransformation(AffineTransformation transformation);
    @Invoker("setInterpolationDuration") void journey$setInterpolationDuration(int duration);
    @Invoker("setStartInterpolation") void journey$setStartInterpolation(int start);
    @Invoker("setTeleportDuration") void journey$setTeleportDuration(int duration);
    @Invoker("setDisplayWidth") void journey$setDisplayWidth(float width);
    @Invoker("setDisplayHeight") void journey$setDisplayHeight(float height);
}
