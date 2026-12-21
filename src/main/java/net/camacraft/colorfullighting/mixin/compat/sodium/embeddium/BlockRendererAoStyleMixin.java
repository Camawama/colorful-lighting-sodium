package net.camacraft.colorfullighting.mixin.compat.sodium.embeddium;

import net.camacraft.colorfullighting.common.ColorfulLightingConfig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * {@code aoStyle = VANILLA} (2.14.12): Embeddium turns each quad so its two triangles are split along the diagonal through its
 * brighter corners ({@code ModelQuadOrientation.orientByBrightness}), which makes the ambient-occlusion shadow round a block on
 * the ground even on all four corners; the game without Embeddium keeps the model's vertex order, one fixed diagonal, and that
 * shadow comes out slanted. With VANILLA every quad keeps the model's order, as the game draws it. EVEN (the default) leaves
 * Embeddium as it is.
 */
@Pseudo
@Mixin(targets = "me.jellysquid.mods.sodium.client.render.chunk.compile.pipeline.BlockRenderer", remap = false)
public abstract class BlockRendererAoStyleMixin {
    @Shadow(remap = false)
    private boolean useReorienting;

    @Inject(method = "writeGeometry", at = @At("HEAD"), remap = false, require = 0)
    private void colorfullighting$vanillaDiagonal(CallbackInfo ci) {
        if (this.useReorienting && ColorfulLightingConfig.aoStyle() == ColorfulLightingConfig.AoStyle.VANILLA) {
            this.useReorienting = false;
        }
    }
}
