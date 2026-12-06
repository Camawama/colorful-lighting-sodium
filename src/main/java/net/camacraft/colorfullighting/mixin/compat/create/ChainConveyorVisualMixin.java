package net.camacraft.colorfullighting.mixin.compat.create;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.simibubi.create.content.kinetics.chainConveyor.ChainConveyorVisual;
import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Preserves colored lighting on packages and rigging hanging from Create chain conveyors
 * when rendered via Flywheel ({@link ChainConveyorVisual#setupBoxVisual}).
 */
@Mixin(value = ChainConveyorVisual.class, remap = false)
public class ChainConveyorVisualMixin {
    @ModifyExpressionValue(
            method = "setupBoxVisual",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/LightTexture;pack(II)I"
            ),
            require = 0
    )
    private int colorfullighting$setupBoxVisualLight(int original, @Local Level level, @Local BlockPos boxPos) {
        if (!ColoredLightEngine.isEnabled() || level == null || boxPos == null) {
            return original;
        }
        return LevelRenderer.getLightColor(level, boxPos);
    }
}
