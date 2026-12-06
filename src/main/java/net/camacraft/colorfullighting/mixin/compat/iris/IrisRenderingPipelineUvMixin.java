package net.camacraft.colorfullighting.mixin.compat.iris;

import com.google.common.collect.ImmutableSet;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.camacraft.colorfullighting.common.accessors.mixin.iris.ResolvedShaderPack;
import net.camacraft.colorfullighting.compat.dynamiclights.BlacklightField;
import net.camacraft.colorfullighting.compat.dynamiclights.ShipBlacklight;
import net.camacraft.colorfullighting.compat.oculus.IrisBlacklight;
import net.irisshaders.iris.gl.image.GlImage;
import net.irisshaders.iris.gl.image.ImageHolder;
import net.irisshaders.iris.gl.image.ImageLimits;
import net.irisshaders.iris.gl.sampler.SamplerHolder;
import net.irisshaders.iris.gl.texture.InternalTextureFormat;
import net.irisshaders.iris.gl.texture.PixelFormat;
import net.irisshaders.iris.gl.texture.PixelType;
import net.irisshaders.iris.gl.texture.TextureType;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.shaderpack.ShaderPack;
import net.irisshaders.iris.shaderpack.loading.ProgramArrayId;
import net.irisshaders.iris.shaderpack.loading.ProgramId;
import net.irisshaders.iris.shaderpack.programs.ProgramFallbackResolver;
import net.irisshaders.iris.shaderpack.programs.ProgramSet;
import net.irisshaders.iris.shaderpack.programs.ProgramSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import org.lwjgl.opengl.GL;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Integrates Colorful Lighting's UV Blacklight Fluorescence into {@link IrisRenderingPipeline}:
 * <ul>
 *   <li>Detects deferred shaderpacks (e.g. Photon) during pipeline construction and registers an
 *       Iris-managed {@code RGBA16F} {@link GlImage.Relative} side-channel buffer ({@code cl_uvGlowImg}
 *       / {@code cl_uvGlowTex}) so opaque G-buffers are never corrupted.</li>
 *   <li>Registers {@code cl_uvFieldTex}, {@code cl_uvShipTex}, and {@code cl_albedoTex} samplers
 *       in {@link IrisRenderingPipeline#addGbufferOrShadowSamplers}.</li>
 *   <li>Updates UV 3D fields/ship matrices/dynamic UV lights at HEAD of {@code beginLevelRendering},
 *       clears the deferred side-channel at TAIL of {@code beginLevelRendering}, issues the GL 4.2
 *       memory barrier before {@code deferredRenderer.renderAll()} in {@code beginTranslucents}, and
 *       releases cached program state on {@code destroy}.</li>
 * </ul>
 */
@Mixin(value = IrisRenderingPipeline.class, remap = false)
public abstract class IrisRenderingPipelineUvMixin {
    @Shadow
    @Final
    private Set<GlImage> customImages;

    @Shadow
    @Final
    private DynamicTexture whitePixel;

    @Inject(
            method = "<init>",
            at = @At(
                    value = "FIELD",
                    target = "Lnet/irisshaders/iris/pipeline/IrisRenderingPipeline;customImages:Ljava/util/Set;",
                    opcode = Opcodes.PUTFIELD,
                    shift = At.Shift.AFTER
            )
    )
    private void colorfullighting$configureUvPipeline(ProgramSet programs, CallbackInfo ci) {
        Set<String> extraStages = new HashSet<>();
        ProgramFallbackResolver probeResolver = new ProgramFallbackResolver(programs);
        colorfullighting$checkExtraStages(probeResolver, ProgramId.TerrainSolid, "terrain", extraStages);
        colorfullighting$checkExtraStages(probeResolver, ProgramId.TerrainCutout, "terrain_cutout", extraStages);
        colorfullighting$checkExtraStages(probeResolver, ProgramId.Water, "translucent", extraStages);

        ShaderPack pack = programs.getPack();
        String resolvedName = ((ResolvedShaderPack) pack).colorfullighting$getResolvedName();
        boolean knownForward = "SuperDuperVanilla".equals(resolvedName)
                || "Complementary".equals(resolvedName)
                || "BSL".equals(resolvedName)
                || "Lightmap".equals(resolvedName);

        boolean hasDeferred = false;
        String mergePass = null;
        int mergeSlot = 0;
        ProgramSource[] deferred = programs.getComposite(ProgramArrayId.Deferred);
        if (deferred != null) {
            for (ProgramSource src : deferred) {
                if (src == null || !src.isValid()) continue;
                hasDeferred = true;
                int slot = colorfullighting$findColorTex0Slot(src);
                if (slot >= 0) {
                    mergePass = src.getName();
                    mergeSlot = slot;
                }
            }
        }

        boolean isDeferredPack = hasDeferred && !knownForward;
        if (isDeferredPack && mergePass == null) {
            ProgramSource[] composite = programs.getComposite(ProgramArrayId.Composite);
            if (composite != null) {
                for (ProgramSource src : composite) {
                    if (src == null || !src.isValid()) continue;
                    int slot = colorfullighting$findColorTex0Slot(src);
                    if (slot >= 0) {
                        mergePass = src.getName();
                        mergeSlot = slot;
                        break;
                    }
                }
            }
        }

        boolean gl42Images = false;
        try {
            int maxImages = ImageLimits.get().getMaxImageUnits();
            gl42Images = GL.getCapabilities().OpenGL42
                    && maxImages > 0
                    && pack.getIrisCustomImages().size() < maxImages;
        } catch (Throwable ignored) {
        }

        if (isDeferredPack && gl42Images && mergePass != null) {
            RenderTarget mainTarget = Minecraft.getInstance().getMainRenderTarget();
            int width = Math.max(1, mainTarget.width);
            int height = Math.max(1, mainTarget.height);
            GlImage.Relative uvImg = new GlImage.Relative(
                    "cl_uvGlowImg",
                    "cl_uvGlowTex",
                    PixelFormat.RGBA,
                    InternalTextureFormat.RGBA16F,
                    PixelType.HALF_FLOAT,
                    false,
                    1.0f,
                    1.0f,
                    width,
                    height
            );
            this.customImages.add(uvImg);
            IrisBlacklight.configurePipeline(true, true, mergePass, mergeSlot, uvImg::getId, extraStages);
        } else {
            IrisBlacklight.configurePipeline(isDeferredPack, false, null, 0, null, extraStages);
        }
    }

    @Unique
    private static void colorfullighting$checkExtraStages(
            ProgramFallbackResolver resolver,
            ProgramId id,
            String sodiumPassName,
            Set<String> out
    ) {
        ProgramSource src = resolver.resolveNullable(id);
        if (src != null && (src.getGeometrySource().isPresent()
                || src.getTessControlSource().isPresent()
                || src.getTessEvalSource().isPresent())) {
            out.add(sodiumPassName);
        }
    }

    @Unique
    private static int colorfullighting$findColorTex0Slot(ProgramSource src) {
        int[] drawBuffers = src.getDirectives().getDrawBuffers();
        if (drawBuffers == null) return -1;
        for (int i = 0; i < drawBuffers.length; i++) {
            if (drawBuffers[i] == 0) return i;
        }
        return -1;
    }

    @Inject(method = "addGbufferOrShadowSamplers", at = @At("TAIL"))
    private void colorfullighting$addUvSamplers(
            SamplerHolder samplers,
            ImageHolder images,
            Supplier<ImmutableSet<Integer>> flipped,
            boolean isShadowPass,
            boolean hasTexture,
            boolean hasLightmap,
            boolean hasOverlay,
            CallbackInfo ci
    ) {
        if (isShadowPass) return;
        samplers.addDynamicSampler(TextureType.TEXTURE_3D, BlacklightField::texture, null, "cl_uvFieldTex");
        samplers.addDynamicSampler(TextureType.TEXTURE_3D, ShipBlacklight::texture, null, "cl_uvShipTex");
        if (hasTexture) {
            samplers.addExternalSampler(0, "cl_albedoTex");
        } else {
            samplers.addDynamicSampler(this.whitePixel::getId, "cl_albedoTex");
        }
    }

    @Inject(method = "beginLevelRendering", at = @At("HEAD"))
    private void colorfullighting$beginUvFrame(CallbackInfo ci) {
        IrisBlacklight.beginFrame();
    }

    @Inject(method = "beginLevelRendering", at = @At("TAIL"))
    private void colorfullighting$clearUvSideChannel(CallbackInfo ci) {
        IrisBlacklight.clearSideChannel();
    }

    @Inject(method = "beginTranslucents", at = @At("HEAD"))
    private void colorfullighting$barrierBeforeDeferred(CallbackInfo ci) {
        IrisBlacklight.memoryBarrierForDeferred();
    }

    @Inject(method = "destroy", at = @At("TAIL"))
    private void colorfullighting$destroyUvPipeline(CallbackInfo ci) {
        IrisBlacklight.onPipelineDestroy();
    }
}
