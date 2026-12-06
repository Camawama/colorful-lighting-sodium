package net.camacraft.colorfullighting.mixin.compat.iris;

import io.github.douira.glsl_transformer.ast.node.TranslationUnit;
import io.github.douira.glsl_transformer.ast.query.Root;
import io.github.douira.glsl_transformer.ast.transform.ASTParser;
import net.camacraft.colorfullighting.compat.oculus.CommonTransformations;
import net.irisshaders.iris.pipeline.transform.parameter.SodiumParameters;
import net.irisshaders.iris.pipeline.transform.transformer.SodiumCoreTransformer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Ensures core-profile Sodium shader packs (which bypass {@code CommonTransformer.transform})
 * also receive Colorful Lighting's shader transformations.
 */
@Pseudo
@Mixin(value = SodiumCoreTransformer.class, remap = false)
public abstract class IrisSodiumCoreTransformerMixin {
    @Inject(method = "transform", at = @At("HEAD"))
    private static void colorfullighting$preTransformCore(
            ASTParser t,
            TranslationUnit tree,
            Root root,
            SodiumParameters parameters,
            CallbackInfo ci
    ) {
        CommonTransformations.colorfullighting$preTransform(t, tree, root, parameters, true, ci);
    }
}
