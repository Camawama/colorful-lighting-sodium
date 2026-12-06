package net.camacraft.colorfullighting.mixin.compat.iris;

import net.camacraft.colorfullighting.common.Config;
import net.camacraft.colorfullighting.compat.oculus.IrisBlacklight;
import net.irisshaders.iris.gl.uniform.FloatSupplier;
import net.irisshaders.iris.gl.uniform.UniformHolder;
import net.irisshaders.iris.gl.uniform.UniformUpdateFrequency;
import net.irisshaders.iris.shaderpack.properties.PackDirectives;
import net.irisshaders.iris.uniforms.CommonUniforms;
import net.irisshaders.iris.uniforms.FrameUpdateNotifier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Supplies Colorful Lighting's per-frame uniforms ({@code colorfullighting_mod_injected_u_NightVibrancy}
 * and {@code cl_skyWash}) to every Iris shader program (Sodium terrain, vanilla entities/block-entities/Sable,
 * composite, and deferred passes).
 */
@Mixin(value = CommonUniforms.class, remap = false)
public abstract class IrisCommonUniformsMixin {
    @Inject(method = "generalCommonUniforms", at = @At("TAIL"))
    private static void colorfullighting$addUniforms(
            UniformHolder uniforms,
            FrameUpdateNotifier updateNotifier,
            PackDirectives directives,
            CallbackInfo ci
    ) {
        uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "colorfullighting_mod_injected_u_NightVibrancy", () -> {
            ClientLevel level = Minecraft.getInstance().level;
            if (level == null) return 1.0f;
            float partialTick = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
            float nightFactor = level.getStarBrightness(partialTick);
            float moonVibrancy = Config.getMoonVibrancy(level.getMoonPhase());
            return Math.max(0.0f, Math.min(1.0f, nightFactor * moonVibrancy));
        });

        uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "cl_skyWash", () -> {
            ClientLevel level = Minecraft.getInstance().level;
            if (level == null || !level.dimensionType().hasSkyLight()) return 0.0f;
            float partialTick = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
            // timeOfDay is 0.0 at noon and 0.5 at midnight, so cos(timeOfDay * 2pi) is +1 at noon, -1 at midnight
            float dayT = (float) Math.cos(level.getTimeOfDay(partialTick) * (Math.PI * 2.0));
            float dayF = Math.max(0.0f, Math.min(1.0f, dayT * 2.0f + 0.5f));
            float starRaw = Math.max(0.0f, Math.min(1.0f, 1.0f - (dayT * 2.0f + 0.25f)));
            float moonVib = Config.getMoonVibrancy(level.getMoonPhase());
            float wash = (0.15f + 0.85f * dayF) * 3.0f * (1.0f - starRaw * starRaw * 0.5f * moonVib);
            return Math.max(0.0f, Math.min(1.0f, wash));
        });

        // UV Blacklight Fluorescence per-frame uniforms (explicit FloatSupplier casts avoid DoubleSupplier overload ambiguity)
        uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "cl_uvStrength", (FloatSupplier) IrisBlacklight::uvStrength);
        uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "cl_uvEntityScale", (FloatSupplier) IrisBlacklight::uvEntityScale);
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "cl_uvField", IrisBlacklight::uvField);
        uniforms.uniform3f(UniformUpdateFrequency.PER_FRAME, "cl_uvFieldOrigin", IrisBlacklight::uvFieldOrigin);
        uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "cl_uvFieldSize", (FloatSupplier) IrisBlacklight::uvFieldSize);
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "cl_uvShips", IrisBlacklight::uvShips);
        uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "cl_dynCount", IrisBlacklight::dynCount);
    }
}
