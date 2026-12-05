package net.camacraft.colorfullighting.mixin.compat.veil;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.preprocessor.GlslPreprocessor;
import net.camacraft.colorfullighting.compat.vanilla.Preprocessor;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/**
 * Ensures Veil's dynamic-buffer vanilla shader recompiler ({@code VanillaShaderCompiler}) runs
 * Colorful Lighting's {@link Preprocessor} when recompiling vanilla core shaders.
 *
 * <p>Create Aeronautics bundles Veil, which enables dynamic buffers (e.g. bloom) and recompiles
 * vanilla {@code ShaderInstance} programs directly from resource files instead of calling
 * {@code ShaderInstance.getOrCreate}. Without wrapping Veil's {@link GlslPreprocessor}, all
 * Veil-recompiled vanilla shaders (including {@code rendertype_solid/cutout/translucent} used by
 * Sable sublevels, plus entity/block-entity/particle shaders) lose colored light decoding.
 */
@Pseudo
@Mixin(targets = "foundry.veil.impl.client.render.dynamicbuffer.VanillaShaderCompiler", remap = false)
public abstract class VeilVanillaShaderCompilerMixin {
    @WrapOperation(
            method = "compileShader",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/mojang/blaze3d/preprocessor/GlslPreprocessor;process(Ljava/lang/String;)Ljava/util/List;"
            )
    )
    private List<String> colorfullighting$wrapVeilPreprocessor(
            GlslPreprocessor preprocessor,
            String source,
            Operation<List<String>> original,
            @Local(argsOnly = true) ShaderInstance shader,
            @Local ResourceLocation location
    ) {
        String path = location.getPath();
        Boolean isVertex = path.endsWith(".vsh") ? Boolean.TRUE : path.endsWith(".fsh") ? Boolean.FALSE : null;
        String shaderName = shader != null ? shader.getName() : null;
        return new Preprocessor(preprocessor, isVertex, shaderName).process(source);
    }
}
