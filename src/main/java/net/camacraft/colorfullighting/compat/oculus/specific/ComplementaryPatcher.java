package net.camacraft.colorfullighting.compat.oculus.specific;

import io.github.douira.glsl_transformer.ast.node.TranslationUnit;
import io.github.douira.glsl_transformer.ast.node.declaration.TypeAndInitDeclaration;
import io.github.douira.glsl_transformer.ast.node.expression.ReferenceExpression;
import io.github.douira.glsl_transformer.ast.node.expression.unary.FunctionCallExpression;
import io.github.douira.glsl_transformer.ast.node.external_declaration.DeclarationExternalDeclaration;
import io.github.douira.glsl_transformer.ast.node.external_declaration.ExternalDeclaration;
import io.github.douira.glsl_transformer.ast.node.external_declaration.FunctionDefinition;
import io.github.douira.glsl_transformer.ast.node.statement.CompoundStatement;
import io.github.douira.glsl_transformer.ast.node.statement.Statement;
import io.github.douira.glsl_transformer.ast.node.type.specifier.BuiltinNumericTypeSpecifier;
import io.github.douira.glsl_transformer.ast.query.Root;
import io.github.douira.glsl_transformer.ast.query.match.AutoHintedMatcher;
import io.github.douira.glsl_transformer.ast.query.match.HintedMatcher;
import io.github.douira.glsl_transformer.ast.transform.ASTParser;
import io.github.douira.glsl_transformer.parser.ParseShape;
import net.irisshaders.iris.pipeline.transform.Patch;
import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import net.irisshaders.iris.pipeline.transform.parameter.Parameters;
import net.irisshaders.iris.shaderpack.texture.TextureStage;

import java.util.ArrayList;
import java.util.List;

import static net.camacraft.colorfullighting.compat.oculus.specific.ShaderSpecificPatcher.*;

public class ComplementaryPatcher {
	private static final HintedMatcher<ExternalDeclaration> LOCATE_TEXCOORD_out = new AutoHintedMatcher<>(
			"flat out vec2 lmCoord;",
			ParseShape.EXTERNAL_DECLARATION
	);
	
	public static void patchComplementary(
			ASTParser t, TranslationUnit tree,
			Root root, Parameters parameters,
			boolean core, PatchShaderType type
	) {
		HintedMatcher<ExternalDeclaration> LOCATE_TEXCOORD_out = new AutoHintedMatcher<>(
				"flat out vec2 lmCoord;",
				ParseShape.EXTERNAL_DECLARATION
		);
		HintedMatcher<ExternalDeclaration> LOCATE_TEXCOORD_out_n = new AutoHintedMatcher<>(
				"out vec2 lmCoord;",
				ParseShape.EXTERNAL_DECLARATION
		);
		
		if (type == PatchShaderType.FRAGMENT) {
			if (parameters.getTextureStage() != TextureStage.GBUFFERS_AND_SHADOW) return;
			if (parameters.patch == Patch.DH_TERRAIN || parameters.patch == Patch.DH_GENERIC) return;
			if (parameters.name != null && parameters.name.startsWith("shadow")) return;

			List<ReferenceExpression> exprs = new ArrayList<>();
			for (ReferenceExpression referenceExpression : root.nodeIndex.get(ReferenceExpression.class)) {
				if (referenceExpression.getIdentifier() == null) continue;
				if (referenceExpression.getIdentifier().getName().equals("blocklightCol")) {
					if (referenceExpression.getAncestor(FunctionDefinition.class) == null) continue;
					io.github.douira.glsl_transformer.ast.node.abstract_node.ASTNode par = referenceExpression.getParent();
					if (par instanceof io.github.douira.glsl_transformer.ast.node.expression.binary.AssignmentExpression assign
							&& assign.getLeft() == referenceExpression) {
						continue;
					}
					exprs.add(referenceExpression);
				}
			}
			if (exprs.isEmpty()) return;

			boolean hasDecl = false;
			for (ExternalDeclaration child : tree.getChildren()) {
				if (child instanceof DeclarationExternalDeclaration ext) {
					if (ext.getDeclaration() instanceof TypeAndInitDeclaration declr) {
						if (!declr.getMembers().isEmpty()
								&& declr.getMembers().get(0).getName().getName().equals("blocklightCol")
								&& declr.getType().getTypeSpecifier() instanceof BuiltinNumericTypeSpecifier spec
								&& spec.type.getExplicitName().equals("f32vec3")) {
							hasDecl = true;
							break;
						}
					}
				}
			}
			if (!hasDecl) return;

			String helper = (core ? "in vec4 cl_blockLightTint;\n" : "varying vec4 cl_blockLightTint;\n") + """
					vec3 cl_colorize(vec3 cl_col) {
						if (cl_blockLightTint.a <= 0.001) return cl_col;
						vec3 cl_t = cl_blockLightTint.rgb / cl_blockLightTint.a;
						return vec3(max(cl_col.r, max(cl_col.g, cl_col.b))) * cl_t;
					}
					""";
			TranslationUnit unit = ASTParser._getInternalInstance().parseTranslationUnit(root, helper);
			for (int i = unit.getChildren().size() - 1; i >= 0; i--) {
				ExternalDeclaration decl = unit.getChildren().get(i);
				if (decl.getExternalDeclarationType() != ExternalDeclaration.ExternalDeclarationType.FUNCTION_DEFINITION) {
					tree.injectNode(io.github.douira.glsl_transformer.ast.transform.ASTInjectionPoint.BEFORE_DECLARATIONS, decl);
				}
			}
			for (int i = unit.getChildren().size() - 1; i >= 0; i--) {
				ExternalDeclaration decl = unit.getChildren().get(i);
				if (decl.getExternalDeclarationType() == ExternalDeclaration.ExternalDeclarationType.FUNCTION_DEFINITION) {
					tree.injectNode(io.github.douira.glsl_transformer.ast.transform.ASTInjectionPoint.BEFORE_FUNCTIONS, decl);
				}
			}

			for (ReferenceExpression expr : exprs) {
				expr.replaceBy(expr(root, "cl_colorize(blocklightCol)"));
			}
		}
	}
}
