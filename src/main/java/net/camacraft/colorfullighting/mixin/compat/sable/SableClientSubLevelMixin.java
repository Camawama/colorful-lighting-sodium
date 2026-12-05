package net.camacraft.colorfullighting.mixin.compat.sable;

import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import net.camacraft.colorfullighting.api.CLPackedLight;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Fixes {@code ClientSubLevel.scaleLightColor(int)} for Colorful Lighting's packed light format.
 *
 * <p>Sable scales sublevel block-entity sky light via {@code (lightColor & 0xFFFFF) | ((lightColor >> 20) * scale << 20)},
 * which assumes vanilla's {@code LightTexture.pack} layout and destroys bits 20..31 (blue channel
 * and the {@code 0xF} colored-light marker) whenever a colored packed int is passed in. For colored
 * values we scale only the 4-bit sky nibble in bits 16..19 and preserve RGB + marker intact.
 */
@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.sublevel.ClientSubLevel", remap = false)
public abstract class SableClientSubLevelMixin {
    @Inject(method = "scaleLightColor", at = @At("HEAD"), cancellable = true)
    private void colorfullighting$scaleColoredLightColor(int lightColor, CallbackInfoReturnable<Integer> cir) {
        if (!CLPackedLight.isColored(lightColor)) {
            return;
        }
        int sky = CLPackedLight.sky4(lightColor);
        int scaledSky = Math.max(0, Math.min(15, ((ClientSubLevel) (Object) this).scaleSkyLight(sky)));
        cir.setReturnValue((lightColor & 0xFFF0FFFF) | (scaledSky << 16));
    }
}
