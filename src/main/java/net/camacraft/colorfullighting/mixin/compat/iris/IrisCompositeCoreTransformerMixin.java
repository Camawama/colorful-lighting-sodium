package net.camacraft.colorfullighting.mixin.compat.iris;

import io.github.douira.glsl_transformer.ast.node.TranslationUnit;
import io.github.douira.glsl_transformer.ast.query.Root;
import io.github.douira.glsl_transformer.ast.transform.ASTParser;
import net.camacraft.colorfullighting.compat.oculus.CommonTransformations;
import net.irisshaders.iris.pipeline.transform.parameter.Parameters;
import net.irisshaders.iris.pipeline.transform.transformer.CompositeCoreTransformer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Ensures core-profile deferred/composite passes (which bypass {@code CommonTransformer.transform},
 * e.g. Photon) also reach {@link CommonTransformations} so the deferred UV glow side-channel can be
 * depth-checked and merged onto {@code colortex0}.
 */
@Pseudo
@Mixin(value = CompositeCoreTransformer.class, remap = false)
public abstract class IrisCompositeCoreTransformerMixin {
    @Inject(method = "transform", at = @At("HEAD"))
    private static void colorfullighting$preTransformCompositeCore(
            ASTParser t,
            TranslationUnit tree,
            Root root,
            Parameters parameters,
            CallbackInfo ci
    ) {
        CommonTransformations.colorfullighting$preTransform(t, tree, root, parameters, true, ci);
    }
}
