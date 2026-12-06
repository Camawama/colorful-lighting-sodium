package net.camacraft.colorfullighting.mixin.compat.create;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.camacraft.colorfullighting.common.util.PackedLightData;
import net.createmod.catnip.render.DefaultSuperByteBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Preserves Colorful Lighting's 32-bit packed colored light in Catnip's
 * {@link DefaultSuperByteBuffer#renderInto}.
 *
 * <p>Unlike {@code ShadeSeparatingSuperByteBuffer}, {@code DefaultSuperByteBuffer} already uses
 * {@code packedLightCoordinates} directly when {@code hasCustomLight && !useWorldLight}; both
 * {@code SuperByteBuffer.maxLight(int, int)} calls in {@code renderInto} are genuine merges
 * ({@code maxLight(worldLight, packedLightCoordinates)} and {@code maxLight(light, templateLight)}),
 * so both delegate to {@link PackedLightData#max(int, int)} when colored lighting is active.
 */
@Mixin(value = DefaultSuperByteBuffer.class, remap = false)
public class DefaultSuperByteBufferMixin {
    @WrapOperation(
            method = "renderInto",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/createmod/catnip/render/SuperByteBuffer;maxLight(II)I"
            )
    )
    private int colorfullighting$maxLight(int packedLight1, int packedLight2, Operation<Integer> original) {
        if (!ColoredLightEngine.isEnabled()) {
            return original.call(packedLight1, packedLight2);
        }
        return PackedLightData.max(packedLight1, packedLight2);
    }
}
