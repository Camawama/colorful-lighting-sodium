package net.camacraft.colorfullighting.mixin.compat.iris;

import net.camacraft.colorfullighting.compat.oculus.IrisBlacklight;
import net.camacraft.colorfullighting.compat.vanilla.EntityFluorescence;
import net.irisshaders.iris.pipeline.programs.ExtendedShader;
import net.minecraft.client.renderer.ShaderInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Uploads UV blacklight array uniforms and per-texture {@link EntityFluorescence} uniforms when an
 * Iris {@link ExtendedShader} (entities, block entities, Sable sublevels, particles, hand) is bound.
 */
@Mixin(value = ExtendedShader.class, priority = 1500, remap = false)
public abstract class IrisExtendedShaderUvMixin {
    @Inject(method = "apply", at = @At("TAIL"))
    private void colorfullighting$uploadUvUniforms(CallbackInfo ci) {
        if (IrisBlacklight.isActive()) {
            int programId = ((ShaderInstance) (Object) this).getId();
            IrisBlacklight.uploadDynamicUniforms(programId);
            EntityFluorescence.apply(programId);
        }
    }
}
