package net.camacraft.colorfullighting.compat.oculus;

import io.github.douira.glsl_transformer.ast.node.TranslationUnit;
import io.github.douira.glsl_transformer.ast.node.abstract_node.ASTNode;
import io.github.douira.glsl_transformer.ast.node.expression.Expression;
import io.github.douira.glsl_transformer.ast.node.expression.ReferenceExpression;
import io.github.douira.glsl_transformer.ast.node.expression.unary.FunctionCallExpression;
import io.github.douira.glsl_transformer.ast.node.external_declaration.ExternalDeclaration;
import io.github.douira.glsl_transformer.ast.query.Root;
import io.github.douira.glsl_transformer.ast.query.match.AutoHintedMatcher;
import io.github.douira.glsl_transformer.ast.query.match.HintedMatcher;
import io.github.douira.glsl_transformer.ast.transform.ASTInjectionPoint;
import io.github.douira.glsl_transformer.ast.transform.ASTParser;
import io.github.douira.glsl_transformer.parser.ParseShape;
import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.camacraft.colorfullighting.common.accessors.mixin.iris.CustomShaderProperties;
import net.camacraft.colorfullighting.common.accessors.mixin.iris.ResolvedShaderPack;
import net.camacraft.colorfullighting.compat.Resources;
import net.camacraft.colorfullighting.compat.oculus.specific.ShaderSpecificPatcher;
import net.camacraft.colorfullighting.mixin.compat.iris.ShaderPackAccessor;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.pipeline.transform.Patch;
import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import net.irisshaders.iris.pipeline.transform.parameter.Parameters;
import net.irisshaders.iris.pipeline.transform.parameter.VanillaParameters;
import net.irisshaders.iris.shaderpack.ShaderPack;
import net.irisshaders.iris.shaderpack.properties.ShaderProperties;
import net.irisshaders.iris.shaderpack.texture.TextureStage;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

public class CommonTransformations {
	private static final HintedMatcher<ExternalDeclaration> LOCATE_LIGHTMAP = new AutoHintedMatcher<>(
			"uniform sampler2D lightmap;",
			ParseShape.EXTERNAL_DECLARATION
	);

	private static final HintedMatcher<Expression> LOCATE_LIGHTMAP_EXPR = new AutoHintedMatcher<>(
			"lightmap",
			ParseShape.EXPRESSION
	);

	private static final HintedMatcher<Expression> LOCATE_SAMPLE_LIGHTMAP = new AutoHintedMatcher<>(
			"lightmap",
			ParseShape.EXPRESSION
	) {
		@Override
		public boolean matches(Expression tree) {
			if (tree.getExpressionType() == Expression.ExpressionType.FUNCTION_CALL) {
				FunctionCallExpression func = (FunctionCallExpression) tree;
				if (func.getFunctionName() == null || func.getParameters().isEmpty()) return false;
				String fnName = func.getFunctionName().getName();
				if (fnName.equals("texture") || fnName.equals("texture2D")) {
					return LOCATE_LIGHTMAP_EXPR.matches(func.getParameters().get(0));
				}
			}
			return false;
		}

		@Override
		public boolean matchesExtract(Expression tree) {
			return matches(tree);
		}

		@Override
		public boolean matchesExtract(Expression tree, Map<String, Object> dataMatches, Map<String, ASTNode> nodeMatches) {
			return matches(tree);
		}
	};

	private static final String CORE_IVEC2_DECODE = """
			ivec2 colorful_lighting_decodeLightIvec2(ivec2 cl_raw) {
				vec4 cl_res = colorful_lighting_decodeLight(vec4(float(cl_raw.x), float(cl_raw.y), 0.0, 1.0));
				return ivec2(int(cl_res.x + 0.5), int(cl_res.y + 0.5));
			}
			""";

	private static final String GENERIC_TINT_VEC4 = """
			vec4 colorful_lighting_tintColor(vec4 cl_c, vec4 cl_rawLight) {
				if (cl_decoded < 0.5) colorful_lighting_decodeLight(cl_rawLight);
				return vec4(cl_c.rgb * mix(vec3(1.0), cl_tint, cl_blockW), cl_c.a);
			}
			""";

	private static final String GENERIC_TINT_IVEC2 = """
			vec4 colorful_lighting_tintColorIvec2(vec4 cl_c, ivec2 cl_rawLight) {
				if (cl_decoded < 0.5) colorful_lighting_decodeLightIvec2(cl_rawLight);
				return vec4(cl_c.rgb * mix(vec3(1.0), cl_tint, cl_blockW), cl_c.a);
			}
			""";

	public static void colorfullighting$preTransform(
			ASTParser t, TranslationUnit tree,
			Root root, Parameters parameters,
			boolean core, CallbackInfo ci
	) {
		if (!ColoredLightEngine.isEnabled()) return;
		Optional<ShaderPack> packOpt = Iris.getCurrentPack();
		if (packOpt.isEmpty()) return;

		TextureStage stage = parameters.getTextureStage();
		Patch patch = parameters.patch;
		PatchShaderType type = parameters.type;

		ShaderPack pack = packOpt.get();
		ShaderProperties properties = ((ShaderPackAccessor) pack).getShaderProperties();
		OptionalInt value = ((CustomShaderProperties) properties).colorfullighting$getCompatStatus();
		int status = value.orElse(1);

		if (status == 0) return; // incompatible, skip
		if (status == 4) return; // full custom compat (or auto-patched copy), skip

		boolean isShaderPackInUse = OculusCompat.isShaderPackInUse();
		String packName = isShaderPackInUse ? OculusCompat.getCurrentShaderPackName() : null;
		if (status != 3 && OculusCompat.isShaderLegacyPatched(packName)) return;

		// Skip Distant Horizons LOD passes (their light coordinates are already normalized 0..1)
		if (patch == Patch.DH_TERRAIN || patch == Patch.DH_GENERIC) return;

		if (!stage.equals(TextureStage.GBUFFERS_AND_SHADOW)) {
			if (status == 1) {
				ShaderSpecificPatcher.runAll(t, tree, root, parameters, core, type);
			}
			return;
		}

		if (status == 3) {
			if (type == PatchShaderType.VERTEX) {
				injectUnit(tree, root, Resources.DECODE_LIGHT_FULL);
			}
			root.rename("cl_NightVibrancy", "colorfullighting_mod_injected_u_NightVibrancy");
			injectUnit(tree, root, Resources.LIGHT_DATA_FULL);
			injectUnit(tree, root, Resources.BLEND_LIGHT_FULL);
			return;
		}

		boolean isShadow = parameters.name != null && parameters.name.startsWith("shadow");
		String resolvedName = ((ResolvedShaderPack) pack).colorfullighting$getResolvedName();

		if (type == PatchShaderType.FRAGMENT) {
			if (!isShadow) {
				boolean found = false;
				int index = -1;
				int indexFunction = -1;
				for (ExternalDeclaration child : tree.getChildren()) {
					if (!found) {
						index++;
						if (LOCATE_LIGHTMAP.matches(child)) {
							found = true;
							indexFunction = index;
						}
					} else {
						indexFunction++;
						if (child.getExternalDeclarationType() == ExternalDeclaration.ExternalDeclarationType.FUNCTION_DEFINITION) {
							break;
						}
					}
				}

				if (index != -1 && found) {
					List<FunctionCallExpression> calls = new ArrayList<>(root.nodeIndex.get(FunctionCallExpression.class));
					boolean anyReplaced = false;
					for (FunctionCallExpression exp : calls) {
						if (LOCATE_SAMPLE_LIGHTMAP.matches(exp)) {
							exp.getFunctionName().setName("colorful_lighting_blendLight");
							anyReplaced = true;
						}
					}
					if (anyReplaced) {
						String blendSrc = core
								? Resources.BLEND_LIGHT_INTERNAL.replace("varying ", "in ").replace("texture2D(", "texture(")
								: Resources.BLEND_LIGHT_INTERNAL;
						TranslationUnit unit = ASTParser._getInternalInstance().parseTranslationUnit(root, blendSrc);
						for (int i = unit.getChildren().size() - 1; i >= 0; i--) {
							ExternalDeclaration declr = unit.getChildren().get(i);
							if (declr.getExternalDeclarationType() != ExternalDeclaration.ExternalDeclarationType.FUNCTION_DEFINITION) {
								tree.getChildren().add(index + 1, declr);
								indexFunction++;
							}
						}
						for (int i = unit.getChildren().size() - 1; i >= 0; i--) {
							ExternalDeclaration declr = unit.getChildren().get(i);
							if (declr.getExternalDeclarationType() == ExternalDeclaration.ExternalDeclarationType.FUNCTION_DEFINITION) {
								tree.getChildren().add(indexFunction, declr);
							}
						}
					}
				}
			}

			if (status == 1) {
				ShaderSpecificPatcher.runAll(t, tree, root, parameters, core, type);
			}
		} else if (type == PatchShaderType.VERTEX) {
			Set<ReferenceExpression> exprs = root.nodeIndex.get(ReferenceExpression.class);
			boolean hasMtc1 = false, hasMtc2 = false, hasVaUv2 = false;
			boolean hasGlColor = false, hasVaColor = false;
			for (ReferenceExpression expr : exprs) {
				if (expr.getIdentifier() == null) continue;
				String id = expr.getIdentifier().getName();
				if ("gl_MultiTexCoord1".equals(id)) hasMtc1 = true;
				else if ("gl_MultiTexCoord2".equals(id)) hasMtc2 = true;
				else if ("vaUV2".equals(id)) hasVaUv2 = true;
				else if ("gl_Color".equals(id)) hasGlColor = true;
				else if ("vaColor".equals(id)) hasVaColor = true;
			}

			boolean vertexFormatHasLight = !(parameters instanceof VanillaParameters vp) || vp.inputs.hasLight();
			boolean hasLight = vertexFormatHasLight && (hasMtc1 || hasMtc2 || (core && hasVaUv2));
			if (hasLight) {
				if (hasMtc1) {
					root.replaceReferenceExpressions(t, "gl_MultiTexCoord1", "colorful_lighting_decodeLight(gl_MultiTexCoord1)");
				}
				if (hasMtc2) {
					root.replaceReferenceExpressions(t, "gl_MultiTexCoord2", "colorful_lighting_decodeLight(gl_MultiTexCoord2)");
				}
				if (core && hasVaUv2) {
					root.replaceReferenceExpressions(t, "vaUV2", "colorful_lighting_decodeLightIvec2(vaUV2)");
				}

				// Universal fallback for unrecognized packs (deferred / custom math packs without sampler2D lightmap):
				// tint vertex color in non-shadow gbuffers passes so colored light works out-of-the-box on any pack.
				boolean applyGenericTint = status == 1 && !isShadow
						&& !ShaderSpecificPatcher.hasDedicatedFragmentColorizer(resolvedName)
						&& (hasGlColor || hasVaColor);
				boolean useIvec2Tint = !hasMtc1 && !hasMtc2 && core && hasVaUv2;
				String tintLightArg = hasMtc1 ? "gl_MultiTexCoord1" : (hasMtc2 ? "gl_MultiTexCoord2" : "vaUV2");
				String tintFn = useIvec2Tint ? "colorful_lighting_tintColorIvec2" : "colorful_lighting_tintColor";
				if (applyGenericTint) {
					if (hasGlColor) {
						root.replaceReferenceExpressions(t, "gl_Color", tintFn + "(gl_Color, " + tintLightArg + ")");
					}
					if (hasVaColor) {
						root.replaceReferenceExpressions(t, "vaColor", tintFn + "(vaColor, " + tintLightArg + ")");
					}
				}

				StringBuilder decodeSrc = new StringBuilder();
				decodeSrc.append(core
						? Resources.DECODE_LIGHT_INTERNAL.replace("varying ", "out ")
						: Resources.DECODE_LIGHT_INTERNAL);
				if (core && hasVaUv2) {
					decodeSrc.append('\n').append(CORE_IVEC2_DECODE);
				}
				if (applyGenericTint) {
					decodeSrc.append('\n').append(useIvec2Tint ? GENERIC_TINT_IVEC2 : GENERIC_TINT_VEC4);
				}
				injectUnit(tree, root, decodeSrc.toString());
			}

			if (status == 1) {
				ShaderSpecificPatcher.runAll(t, tree, root, parameters, core, type);
			}
		}
	}

	private static void injectUnit(TranslationUnit tree, Root root, String glslSource) {
		TranslationUnit unit = ASTParser._getInternalInstance().parseTranslationUnit(root, glslSource);
		for (int i = unit.getChildren().size() - 1; i >= 0; i--) {
			ExternalDeclaration declr = unit.getChildren().get(i);
			if (declr.getExternalDeclarationType() != ExternalDeclaration.ExternalDeclarationType.FUNCTION_DEFINITION) {
				tree.injectNode(ASTInjectionPoint.BEFORE_DECLARATIONS, declr);
			}
		}
		for (int i = unit.getChildren().size() - 1; i >= 0; i--) {
			ExternalDeclaration declr = unit.getChildren().get(i);
			if (declr.getExternalDeclarationType() == ExternalDeclaration.ExternalDeclarationType.FUNCTION_DEFINITION) {
				tree.injectNode(ASTInjectionPoint.BEFORE_FUNCTIONS, declr);
			}
		}
	}
}
