package net.camacraft.colorfullighting.mixin.compat.sodium06;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.caffeinemc.mods.sodium.client.model.light.data.LightDataAccess;
import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.camacraft.colorfullighting.compat.sodium.SodiumPackedLightData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Prevents Sodium's {@link LightDataAccess#compute(int, int, int)} from mis-decoding our
 * 32-bit colored packed light returned by {@code LevelRenderer.getLightColor(...)}.
 * Uses {@link WrapOperation} rather than {@code @Overwrite} so Sodium 0.6.x / 0.8.x and
 * third-party platform/light-emission hooks remain intact.
 */
@Pseudo
@Mixin(value = LightDataAccess.class, remap = false)
public abstract class SodiumLightDataAccessMixin {

    @WrapOperation(
            method = "compute",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LightTexture;block(I)I")
    )
    private int colorfullighting$unpackBlockLight(int packedCoords, Operation<Integer> original) {
        if (ColoredLightEngine.isEnabled() && ((packedCoords >>> 28) & 0xF) >= 8) {
            // Colored RGB block light is sampled directly from ColoredLightEngine by our light pipeline mixins.
            return 0;
        }
        return original.call(packedCoords);
    }

    @WrapOperation(
            method = "compute",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LightTexture;sky(I)I")
    )
    private int colorfullighting$unpackSkyLight(int packedCoords, Operation<Integer> original) {
        if (ColoredLightEngine.isEnabled() && ((packedCoords >>> 28) & 0xF) >= 8) {
            return SodiumPackedLightData.unpackSkyLight(packedCoords);
        }
        return original.call(packedCoords);
    }
}
