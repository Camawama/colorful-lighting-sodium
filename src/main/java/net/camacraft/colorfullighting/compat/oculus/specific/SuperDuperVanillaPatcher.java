package net.camacraft.colorfullighting.compat.oculus.specific;

import io.github.douira.glsl_transformer.ast.node.TranslationUnit;
import io.github.douira.glsl_transformer.ast.node.abstract_node.ASTNode;
import io.github.douira.glsl_transformer.ast.node.expression.ReferenceExpression;
import io.github.douira.glsl_transformer.ast.node.expression.binary.AssignmentExpression;
import io.github.douira.glsl_transformer.ast.node.external_declaration.ExternalDeclaration;
import io.github.douira.glsl_transformer.ast.node.external_declaration.FunctionDefinition;
import io.github.douira.glsl_transformer.ast.query.Root;
import io.github.douira.glsl_transformer.ast.transform.ASTInjectionPoint;
import io.github.douira.glsl_transformer.ast.transform.ASTParser;
import net.irisshaders.iris.pipeline.transform.Patch;
import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import net.irisshaders.iris.pipeline.transform.parameter.Parameters;
import net.irisshaders.iris.shaderpack.texture.TextureStage;

import java.util.ArrayList;
import java.util.List;

import static net.camacraft.colorfullighting.compat.oculus.specific.ShaderSpecificPatcher.expr;

/**
 * Runtime colored blocklight patcher for Super Duper Vanilla (all versions using
 * {@code blockLightColor} in {@code complexShadingForward}, {@code basicShadingForward},
 * and {@code gbuffers_weather}).
 *
 * <p>Replaces usages of {@code blockLightColor} in gbuffers fragment shaders with
 * {@code cl_colorize(blockLightColor)}, preserving Super Duper Vanilla's directional lightmaps,
 * lightmap curve, intensity slider, PBR specular/reflections, shadows, and tonemapping while
 * giving terrain, water, entities, block entities, hand, particles, and weather true per-pixel
 * colored light.
 */
public final class SuperDuperVanillaPatcher {
    private static final String FRAG_COLORIZE_COMPAT = """
            varying vec4 cl_blockLightTint;
            vec3 cl_colorize(vec3 cl_col) {
                if (cl_blockLightTint.a <= 0.001) return cl_col;
                vec3 cl_t = cl_blockLightTint.rgb / cl_blockLightTint.a;
                return vec3(max(cl_col.r, max(cl_col.g, cl_col.b))) * cl_t;
            }
            """;

    private static final String FRAG_COLORIZE_CORE = """
            in vec4 cl_blockLightTint;
            vec3 cl_colorize(vec3 cl_col) {
                if (cl_blockLightTint.a <= 0.001) return cl_col;
                vec3 cl_t = cl_blockLightTint.rgb / cl_blockLightTint.a;
                return vec3(max(cl_col.r, max(cl_col.g, cl_col.b))) * cl_t;
            }
            """;

    private SuperDuperVanillaPatcher() {}

    public static void patchSuperDuperVanilla(
            ASTParser t,
            TranslationUnit tree,
            Root root,
            Parameters parameters,
            boolean core,
            PatchShaderType type
    ) {
        if (type != PatchShaderType.FRAGMENT) return;
        if (parameters.getTextureStage() != TextureStage.GBUFFERS_AND_SHADOW) return;
        if (parameters.patch == Patch.DH_TERRAIN || parameters.patch == Patch.DH_GENERIC) return;
        if (parameters.name != null && parameters.name.startsWith("shadow")) return;

        List<ReferenceExpression> usages = new ArrayList<>();
        for (ReferenceExpression ref : root.nodeIndex.get(ReferenceExpression.class)) {
            if (ref.getIdentifier() == null || !"blockLightColor".equals(ref.getIdentifier().getName())) continue;
            if (ref.getAncestor(FunctionDefinition.class) == null) continue;
            ASTNode parent = ref.getParent();
            if (parent instanceof AssignmentExpression assign && assign.getLeft() == ref) continue;
            usages.add(ref);
        }
        if (usages.isEmpty()) return;

        TranslationUnit unit = ASTParser._getInternalInstance().parseTranslationUnit(
                root,
                core ? FRAG_COLORIZE_CORE : FRAG_COLORIZE_COMPAT
        );
        for (int i = unit.getChildren().size() - 1; i >= 0; i--) {
            ExternalDeclaration decl = unit.getChildren().get(i);
            if (decl.getExternalDeclarationType() != ExternalDeclaration.ExternalDeclarationType.FUNCTION_DEFINITION) {
                tree.injectNode(ASTInjectionPoint.BEFORE_DECLARATIONS, decl);
            }
        }
        for (int i = unit.getChildren().size() - 1; i >= 0; i--) {
            ExternalDeclaration decl = unit.getChildren().get(i);
            if (decl.getExternalDeclarationType() == ExternalDeclaration.ExternalDeclarationType.FUNCTION_DEFINITION) {
                tree.injectNode(ASTInjectionPoint.BEFORE_FUNCTIONS, decl);
            }
        }

        for (ReferenceExpression ref : usages) {
            ref.replaceBy(expr(root, "cl_colorize(blockLightColor)"));
        }
    }
}
