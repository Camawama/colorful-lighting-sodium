package net.camacraft.colorfullighting.mixin.compat.veil;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.camacraft.colorfullighting.compat.veil.VeilShaderPatcher;
import org.lwjgl.opengl.GL20C;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Patches preprocessed Veil custom vertex shaders right before OpenGL compilation in
 * {@code DirectShaderCompiler#compile(int, VeilShaderSource)} so shaders sampling {@code Sampler2}
 * with {@code UV2} decode Colorful Lighting's 32-bit packed colored light format.
 *
 * <p>Covers both {@code DirectShaderCompiler} and its subclass {@code CachedShaderCompiler}
 * (which delegates to {@code super.compile(int, VeilShaderSource)}).
 */
@Pseudo
@Mixin(targets = "foundry.veil.impl.client.render.shader.compiler.DirectShaderCompiler", remap = false)
public abstract class VeilDirectShaderCompilerMixin {
    @ModifyExpressionValue(
            method = "compile(ILfoundry/veil/api/client/render/shader/compiler/VeilShaderSource;)Lfoundry/veil/api/client/render/shader/compiler/CompiledShader;",
            at = @At(
                    value = "INVOKE",
                    target = "Lfoundry/veil/api/client/render/shader/compiler/VeilShaderSource;sourceCode()Ljava/lang/String;"
            )
    )
    private String colorfullighting$patchVeilVertexShader(String source, @Local(argsOnly = true) int type) {
        if (type == GL20C.GL_VERTEX_SHADER) {
            return VeilShaderPatcher.patchVertexShader(source);
        }
        return source;
    }
}
