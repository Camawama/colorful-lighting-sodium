package net.camacraft.colorfullighting.mixin.compat.sodium06;

import net.caffeinemc.mods.sodium.client.gl.shader.uniform.GlUniformFloat;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ChunkShaderOptions;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.DefaultShaderInterface;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ShaderBindingContext;
import net.camacraft.colorfullighting.compat.dynamiclights.ShaderDynamicLights;
import net.camacraft.colorfullighting.compat.sodium.ChunkShaderInterfaceExtension;
import net.camacraft.colorfullighting.compat.sodium.SodiumShaderCompat;
import org.lwjgl.opengl.GL20C;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Binds and updates Colorful Lighting's uniforms ({@code colorfullighting_mod_injected_u_NightVibrancy},
 * {@code u_ColoredLightingEnabled}, and dynamic light uniforms) on Sodium 0.6/0.8's
 * {@link DefaultShaderInterface}.
 *
 * <p>Hooking {@link DefaultShaderInterface#setupState()} instead of {@code DefaultChunkRenderer.render}
 * avoids the 5-arg vs 6-arg signature difference between Sodium 0.6.x and 0.8.x and executes right
 * after {@code activeProgram.bind()} on every chunk render pass.
 */
@Pseudo
@Mixin(value = DefaultShaderInterface.class, remap = false)
public abstract class DefaultShaderInterfaceMixin implements ChunkShaderInterfaceExtension {
    @Unique
    private ShaderBindingContext colorfullighting$context;

    @Unique
    private GlUniformFloat colorfullighting$uniformNightVibrancy;

    @Unique
    private GlUniformFloat colorfullighting$uniformColoredLightingEnabled;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void colorfullighting$onInit(ShaderBindingContext context, ChunkShaderOptions options, CallbackInfo ci) {
        this.colorfullighting$context = context;
        this.colorfullighting$bindUniforms(context);
        ShaderDynamicLights.forgetPrograms();
    }

    @Inject(method = "setupState", at = @At("TAIL"))
    private void colorfullighting$onSetupState(CallbackInfo ci) {
        SodiumShaderCompat.setupShader(this);
        int program = GL20C.glGetInteger(GL20C.GL_CURRENT_PROGRAM);
        if (program > 0) {
            ShaderDynamicLights.uploadTerrain(program, false);
        }
    }

    @Override
    public void setNightVibrancy(float vibrancy) {
        if (this.colorfullighting$uniformNightVibrancy != null) {
            this.colorfullighting$uniformNightVibrancy.setFloat(vibrancy);
        }
    }

    @Override
    public void setColoredLightingEnabled(boolean enabled) {
        if (this.colorfullighting$uniformColoredLightingEnabled != null) {
            this.colorfullighting$uniformColoredLightingEnabled.setFloat(enabled ? 1.0f : 0.0f);
        }
    }

    @Override
    public void onShaderReload() {
        this.colorfullighting$bindUniforms(this.colorfullighting$context);
    }

    @Unique
    private void colorfullighting$bindUniforms(ShaderBindingContext context) {
        if (context == null) {
            return;
        }
        if (this.colorfullighting$uniformNightVibrancy == null) {
            this.colorfullighting$uniformNightVibrancy =
                    context.bindUniformOptional("colorfullighting_mod_injected_u_NightVibrancy", GlUniformFloat::new);
        }
        if (this.colorfullighting$uniformColoredLightingEnabled == null) {
            this.colorfullighting$uniformColoredLightingEnabled =
                    context.bindUniformOptional("u_ColoredLightingEnabled", GlUniformFloat::new);
        }
    }
}
