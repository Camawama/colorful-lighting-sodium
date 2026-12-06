package net.camacraft.colorfullighting.mixin.compat.iris;

import com.google.common.collect.ImmutableSet;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ShaderBindingContext;
import net.camacraft.colorfullighting.compat.oculus.IrisBlacklight;
import net.irisshaders.iris.gl.blending.BlendModeOverride;
import net.irisshaders.iris.gl.blending.BufferBlendOverride;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.programs.SodiumPrograms;
import net.irisshaders.iris.pipeline.programs.SodiumShader;
import net.irisshaders.iris.uniforms.custom.CustomUniforms;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.function.Supplier;

/**
 * Captures the GL program handle of each Iris {@link SodiumShader} terrain program and uploads
 * UV blacklight array uniforms ({@code cl_uvShipFromRel}, {@code cl_dynUvBits}, {@code cl_dynPos},
 * {@code cl_dynColor}, {@code cl_dynDir}) in {@link SodiumShader#setupState()} when UV is active.
 */
@Pseudo
@Mixin(value = SodiumShader.class, remap = false)
public abstract class IrisSodiumShaderUvMixin {
    @Unique
    private int colorfullighting$programHandle;

    @Unique
    private boolean colorfullighting$isShadow;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void colorfullighting$captureHandle(
            IrisRenderingPipeline pipeline,
            SodiumPrograms.Pass pass,
            ShaderBindingContext context,
            int handle,
            BlendModeOverride blendModeOverride,
            List<BufferBlendOverride> bufferBlendOverrides,
            CustomUniforms customUniforms,
            Supplier<ImmutableSet<Integer>> flipState,
            float alphaTest,
            boolean containsTessellation,
            CallbackInfo ci
    ) {
        this.colorfullighting$programHandle = handle;
        this.colorfullighting$isShadow = pass == SodiumPrograms.Pass.SHADOW
                || pass == SodiumPrograms.Pass.SHADOW_CUTOUT
                || pass == SodiumPrograms.Pass.SHADOW_TRANS;
    }

    @Inject(method = "setupState", at = @At("TAIL"))
    private void colorfullighting$uploadUvUniforms(CallbackInfo ci) {
        if (!this.colorfullighting$isShadow && this.colorfullighting$programHandle > 0) {
            IrisBlacklight.uploadDynamicUniforms(this.colorfullighting$programHandle);
        }
    }
}
