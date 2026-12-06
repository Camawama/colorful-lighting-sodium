package net.camacraft.colorfullighting.mixin.compat.iris;

import io.github.douira.glsl_transformer.ast.node.TranslationUnit;
import io.github.douira.glsl_transformer.ast.node.expression.ReferenceExpression;
import io.github.douira.glsl_transformer.ast.node.expression.binary.AssignmentExpression;
import io.github.douira.glsl_transformer.ast.node.expression.unary.MemberAccessExpression;
import io.github.douira.glsl_transformer.ast.node.external_declaration.ExternalDeclaration;
import io.github.douira.glsl_transformer.ast.query.Root;
import io.github.douira.glsl_transformer.ast.transform.ASTInjectionPoint;
import io.github.douira.glsl_transformer.ast.transform.ASTParser;
import net.irisshaders.iris.pipeline.transform.parameter.SodiumParameters;
import net.irisshaders.iris.pipeline.transform.transformer.SodiumTransformer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * Unpacks Colorful Lighting's 5-5-5 RGB + 4-bit sky vertex light from Sodium 0.6/0.8's compact
 * {@code a_Position}/{@code a_LightAndData} attributes back into Colorful Lighting's standard
 * 16-bit {@code (r8 | g8<<8, sky4 | b8<<4 | 0xF000)} lightmap coordinates inside Iris's
 * {@code _vert_init()} (and for core-profile {@code vaUV2} reads).
 *
 * <p>Vertices without the colored-light flag bit ({@code (a_Position.x & 0x80000000u) == 0u}) pass
 * through stock {@code a_LightAndData.xy} untouched.
 */
@Pseudo
@Mixin(value = SodiumTransformer.class, remap = false)
public abstract class IrisSodiumTransformerMixin {
    private static final String UNPACK_FN = """
            vec2 _cl_unpack_sodium_light() {
                if ((a_Position.x & 0x80000000u) == 0u) return vec2(a_LightAndData.xy);
                uint cl_l16 = a_LightAndData.x | (a_LightAndData.y << 8u);
                uint cl_r8 = ((cl_l16 & 31u) * 255u + 15u) / 31u;
                uint cl_g8 = (((cl_l16 >> 5u) & 31u) * 255u + 15u) / 31u;
                uint cl_b5 = ((cl_l16 >> 10u) & 3u) | ((a_Position.y >> 28u) & 12u) | ((a_Position.x >> 26u) & 16u);
                uint cl_b8 = (cl_b5 * 255u + 15u) / 31u;
                uint cl_s4 = (cl_l16 >> 12u) & 15u;
                return vec2(float(cl_r8 | (cl_g8 << 8u)), float(cl_s4 | (cl_b8 << 4u) | 61440u));
            }
            """;

    @Inject(method = "injectVertInit", at = @At("TAIL"))
    private static void colorfullighting$unpackSodiumLight(
            ASTParser t,
            TranslationUnit tree,
            Root root,
            SodiumParameters parameters,
            boolean hasNormal,
            CallbackInfo ci
    ) {
        boolean replacedAny = false;

        // Compatibility profile: _vert_init() assigns `_vert_tex_light_coord = vec2(a_LightAndData.xy);`
        List<AssignmentExpression> assigns = new ArrayList<>(root.nodeIndex.get(AssignmentExpression.class));
        for (AssignmentExpression assign : assigns) {
            if (assign.getLeft() instanceof ReferenceExpression ref
                    && ref.getIdentifier() != null
                    && "_vert_tex_light_coord".equals(ref.getIdentifier().getName())) {
                assign.setRight(t.parseExpression(root, "_cl_unpack_sodium_light()"));
                replacedAny = true;
            }
        }

        // Core profile: SodiumCoreTransformer replaced `vaUV2` with `a_LightAndData.xy` before injectVertInit()
        List<MemberAccessExpression> accesses = new ArrayList<>(root.nodeIndex.get(MemberAccessExpression.class));
        for (MemberAccessExpression access : accesses) {
            if (access.getParent() != null
                    && access.getOperand() instanceof ReferenceExpression ref
                    && ref.getIdentifier() != null
                    && "a_LightAndData".equals(ref.getIdentifier().getName())
                    && access.getMember() != null
                    && "xy".equals(access.getMember().getName())) {
                access.replaceBy(t.parseExpression(root, "ivec2(_cl_unpack_sodium_light())"));
                replacedAny = true;
            }
        }

        if (replacedAny) {
            tree.parseAndInjectNode(t, ASTInjectionPoint.BEFORE_FUNCTIONS, UNPACK_FN);
        }
    }
}
