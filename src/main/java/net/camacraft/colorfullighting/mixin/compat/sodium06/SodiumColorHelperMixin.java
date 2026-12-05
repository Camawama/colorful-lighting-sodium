package net.camacraft.colorfullighting.mixin.compat.sodium06;

import net.caffeinemc.mods.sodium.client.render.frapi.helper.ColorHelper;
import net.camacraft.colorfullighting.compat.sodium.SodiumPackedLightData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Sodium 0.6/0.8's {@code AbstractBlockRenderContext.shadeQuad} combines baked quad light with
 * computed light via {@link ColorHelper#maxBrightness(int, int)}, which uses signed
 * {@code Math.max(b0 & 0xFFFF0000, b1 & 0xFFFF0000)}. Because Colorful Lighting's packed lights
 * set bit 31 (top nibble 8..15, negative signed int), signed {@code Math.max(0, coloredLight)}
 * would discard the upper 16 bits (sky, blue, and colored marker) of every block quad.
 */
@Pseudo
@Mixin(value = ColorHelper.class, remap = false)
public abstract class SodiumColorHelperMixin {

    @Inject(method = "maxBrightness", at = @At("HEAD"), cancellable = true)
    private static void colorfullighting$maxBrightness(int b0, int b1, CallbackInfoReturnable<Integer> cir) {
        boolean c0 = b0 < 0; // top nibble >= 8 (bits 28..31: 8..13 facing + colored, 15 colored)
        boolean c1 = b1 < 0;
        if (!c0 && !c1) {
            return;
        }
        if (b0 == 0) {
            cir.setReturnValue(b1);
            return;
        }
        if (b1 == 0) {
            cir.setReturnValue(b0);
            return;
        }
        if (c0 && c1) {
            int packed = SodiumPackedLightData.packData(
                    Math.max(SodiumPackedLightData.unpackSkyLight(b0), SodiumPackedLightData.unpackSkyLight(b1)),
                    Math.max(SodiumPackedLightData.unpackRed(b0), SodiumPackedLightData.unpackRed(b1)),
                    Math.max(SodiumPackedLightData.unpackGreen(b0), SodiumPackedLightData.unpackGreen(b1)),
                    Math.max(SodiumPackedLightData.unpackBlue(b0), SodiumPackedLightData.unpackBlue(b1))
            );
            int top1 = (b1 >>> 28) & 0xF;
            int top0 = (b0 >>> 28) & 0xF;
            int top = (top1 < 14) ? top1 : top0;
            cir.setReturnValue((packed & 0x0FFFFFFF) | (top << 28));
            return;
        }
        int colored = c0 ? b0 : b1;
        int vanilla = c0 ? b1 : b0;
        cir.setReturnValue(colorfullighting$mergeColoredWithVanilla(colored, vanilla));
    }

    @Unique
    private static int colorfullighting$mergeColoredWithVanilla(int colored, int vanilla) {
        int vBlock8 = ((vanilla >>> 4) & 0xF) * 17;
        int vSky4 = (vanilla >>> 20) & 0xF;
        int packed = SodiumPackedLightData.packData(
                Math.max(SodiumPackedLightData.unpackSkyLight(colored), vSky4),
                Math.max(SodiumPackedLightData.unpackRed(colored), vBlock8),
                Math.max(SodiumPackedLightData.unpackGreen(colored), vBlock8),
                Math.max(SodiumPackedLightData.unpackBlue(colored), vBlock8)
        );
        return (packed & 0x0FFFFFFF) | (colored & 0xF0000000);
    }
}
