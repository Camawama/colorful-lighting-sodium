package net.camacraft.colorfullighting.mixin.compat.create;

import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.camacraft.colorfullighting.common.util.PackedLightData;
import net.createmod.catnip.render.ShadeSeparatingSuperByteBuffer;
import net.createmod.catnip.render.SuperByteBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = ShadeSeparatingSuperByteBuffer.class, remap = false)
public class ShadeSeparatingSuperByteBufferMixin {
    @Redirect(method = "renderInto", at = @At(value = "INVOKE", target = "Lnet/createmod/catnip/render/SuperByteBuffer;maxLight(II)I", ordinal = 0))
    private int colorfullighting$maxLight0(int packedLight1, int packedLight2) {
        if (!ColoredLightEngine.isEnabled()) {
            return SuperByteBuffer.maxLight(packedLight1, packedLight2);
        }
        return packedLight2;
    }
    @Redirect(method = "renderInto", at = @At(value = "INVOKE", target = "Lnet/createmod/catnip/render/SuperByteBuffer;maxLight(II)I", ordinal = 1))
    private int colorfullighting$maxLight1(int packedLight1, int packedLight2) {
        if (!ColoredLightEngine.isEnabled()) {
            return SuperByteBuffer.maxLight(packedLight1, packedLight2);
        }
        return PackedLightData.max(packedLight1, packedLight2);
    }
}
