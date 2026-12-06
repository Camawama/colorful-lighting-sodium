package net.camacraft.colorfullighting.compat.oculus;

import io.github.douira.glsl_transformer.ast.node.Identifier;
import io.github.douira.glsl_transformer.ast.node.TranslationUnit;
import io.github.douira.glsl_transformer.ast.node.Version;
import io.github.douira.glsl_transformer.ast.node.VersionStatement;
import io.github.douira.glsl_transformer.ast.node.abstract_node.ASTNode;
import io.github.douira.glsl_transformer.ast.node.declaration.DeclarationMember;
import io.github.douira.glsl_transformer.ast.node.declaration.TypeAndInitDeclaration;
import io.github.douira.glsl_transformer.ast.node.expression.Expression;
import io.github.douira.glsl_transformer.ast.node.expression.LiteralExpression;
import io.github.douira.glsl_transformer.ast.node.expression.ReferenceExpression;
import io.github.douira.glsl_transformer.ast.node.expression.binary.ArrayAccessExpression;
import io.github.douira.glsl_transformer.ast.node.expression.unary.FunctionCallExpression;
import io.github.douira.glsl_transformer.ast.node.external_declaration.DeclarationExternalDeclaration;
import io.github.douira.glsl_transformer.ast.node.external_declaration.ExternalDeclaration;
import io.github.douira.glsl_transformer.ast.node.external_declaration.FunctionDefinition;
import io.github.douira.glsl_transformer.ast.node.statement.Statement;
import io.github.douira.glsl_transformer.ast.node.type.FullySpecifiedType;
import io.github.douira.glsl_transformer.ast.node.type.qualifier.LayoutQualifier;
import io.github.douira.glsl_transformer.ast.node.type.qualifier.LayoutQualifierPart;
import io.github.douira.glsl_transformer.ast.node.type.qualifier.NamedLayoutQualifierPart;
import io.github.douira.glsl_transformer.ast.node.type.qualifier.StorageQualifier;
import io.github.douira.glsl_transformer.ast.node.type.qualifier.TypeQualifier;
import io.github.douira.glsl_transformer.ast.node.type.qualifier.TypeQualifierPart;
import io.github.douira.glsl_transformer.ast.node.type.specifier.BuiltinNumericTypeSpecifier;
import io.github.douira.glsl_transformer.ast.query.Root;
import io.github.douira.glsl_transformer.ast.query.match.AutoHintedMatcher;
import io.github.douira.glsl_transformer.ast.query.match.HintedMatcher;
import io.github.douira.glsl_transformer.ast.transform.ASTInjectionPoint;
import io.github.douira.glsl_transformer.ast.transform.ASTParser;
import io.github.douira.glsl_transformer.parser.ParseShape;
import io.github.douira.glsl_transformer.util.Type;
import net.camacraft.colorfullighting.ColorfulLighting;
import net.camacraft.colorfullighting.common.ColoredLightEngine;
import net.camacraft.colorfullighting.common.accessors.mixin.iris.CustomShaderProperties;
import net.camacraft.colorfullighting.common.accessors.mixin.iris.ResolvedShaderPack;
import net.camacraft.colorfullighting.compat.Resources;
import net.camacraft.colorfullighting.compat.oculus.specific.ShaderSpecificPatcher;
import net.camacraft.colorfullighting.mixin.compat.iris.ShaderPackAccessor;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.gl.blending.AlphaTest;
import net.irisshaders.iris.pipeline.transform.Patch;
import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import net.irisshaders.iris.pipeline.transform.parameter.GeometryInfoParameters;
import net.irisshaders.iris.pipeline.transform.parameter.Parameters;
import net.irisshaders.iris.pipeline.transform.parameter.VanillaParameters;
import net.irisshaders.iris.shaderpack.ShaderPack;
import net.irisshaders.iris.shaderpack.properties.ShaderProperties;
import net.irisshaders.iris.shaderpack.texture.TextureStage;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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

	private static final String UV_SAMPLER_UNIFORMS = """
			uniform int cl_dynCount;
			uniform vec4 cl_dynPos[64];
			uniform vec4 cl_dynColor[64];
			uniform vec4 cl_dynDir[64];
			uniform ivec2 cl_dynUvBits;
			uniform float cl_uvStrength;
			uniform int cl_uvField;
			uniform sampler3D cl_uvFieldTex;
			uniform vec3 cl_uvFieldOrigin;
			uniform float cl_uvFieldSize;
			uniform int cl_uvShips;
			uniform sampler3D cl_uvShipTex;
			uniform mat4 cl_uvShipFromRel[4];
			""";

	private static final String UV_SAMPLE_FN = """
			float cl_sampleUv(vec3 cl_at) {
				float cl_uv = 0.0;
				if (cl_uvField > 0) {
					vec3 cl_tc = (cl_at - cl_uvFieldOrigin) / cl_uvFieldSize;
					if (all(greaterThan(cl_tc, vec3(0.0))) && all(lessThan(cl_tc, vec3(1.0)))) {
						vec2 cl_f = textureLod(cl_uvFieldTex, cl_tc, 0.0).rg;
						if (cl_f.g > 0.02) cl_uv = max(cl_uv, cl_f.r / cl_f.g);
					}
				}
				if (cl_uvShips > 0) {
					for (int cl_i = 0; cl_i < cl_uvShips; cl_i++) {
						vec3 cl_cell = (cl_uvShipFromRel[cl_i] * vec4(cl_at, 1.0)).xyz;
						if (all(greaterThan(cl_cell, vec3(0.5))) && all(lessThan(cl_cell, vec3(63.5)))) {
							vec3 cl_stc = vec3(cl_cell.xy / 64.0, (float(cl_i) * 64.0 + cl_cell.z) / 256.0);
							vec2 cl_f = textureLod(cl_uvShipTex, cl_stc, 0.0).rg;
							if (cl_f.g > 0.02) cl_uv = max(cl_uv, cl_f.r / cl_f.g);
						}
					}
				}
				if (cl_dynCount > 0 && (cl_dynUvBits.x != 0 || cl_dynUvBits.y != 0)) {
					for (int cl_i = 0; cl_i < cl_dynCount; cl_i++) {
						int cl_uvWord = cl_i < 32 ? cl_dynUvBits.x : cl_dynUvBits.y;
						if (((cl_uvWord >> (cl_i & 31)) & 1) == 0) continue;
						vec4 cl_p = cl_dynPos[cl_i];
						vec3 cl_d = cl_v_Wrel - cl_p.xyz;
						float cl_range = cl_dynColor[cl_i].w;
						float cl_dist2 = dot(cl_d, cl_d);
						if (cl_dist2 > cl_range * cl_range) continue;
						float cl_falloff = floor(cl_p.w / 32.0);
						float cl_level = cl_p.w - cl_falloff * 32.0;
						vec4 cl_dir = cl_dynDir[cl_i];
						float cl_l;
						if (cl_dir.w < 1.0) {
							float cl_dist = sqrt(cl_dist2);
							float cl_cosA = cl_dist > 1.0e-4 ? dot(cl_d, cl_dir.xyz) / cl_dist : 1.0;
							float cl_innerCos = 1.0 - (1.0 - cl_dir.w) * 0.36;
							float cl_cone = cl_cosA <= cl_dir.w ? 0.0 : (cl_innerCos <= cl_dir.w ? 1.0 : clamp((cl_cosA - cl_dir.w) / (cl_innerCos - cl_dir.w), 0.0, 1.0));
							if (cl_cone <= 0.0) continue;
							cl_l = cl_level * ((cl_range - cl_dist) / cl_range) * cl_cone;
						} else {
							float cl_stretch = cl_dir.x > 0.0 ? cl_dir.x : 1.0;
							float cl_distVal = cl_falloff > 0.5 ? sqrt(cl_dist2) : (abs(cl_d.x) + abs(cl_d.y) + abs(cl_d.z));
							cl_l = (cl_level * cl_stretch - cl_distVal) / cl_stretch;
						}
						if (cl_l > 0.0) cl_uv = max(cl_uv, min(cl_l, 15.0) / 15.0);
					}
				}
				return clamp(cl_uv, 0.0, 1.0);
			}
			""";

	private static final String UV_FLUOR_FN = """
			vec3 cl_fluorGlow(vec3 cl_c) {
				float cl_mx = max(cl_c.r, max(cl_c.g, cl_c.b));
				float cl_mn = min(cl_c.r, min(cl_c.g, cl_c.b));
				float cl_luma = dot(cl_c, vec3(0.299, 0.587, 0.114));
				float cl_part = 1.0;
				if (cl_fluorMask.x > 0.0) cl_part *= smoothstep(cl_fluorMask.x - 0.03, cl_fluorMask.x + 0.03, cl_luma);
				if (cl_fluorMask.y < 1.0) cl_part *= 1.0 - smoothstep(cl_fluorMask.y - 0.03, cl_fluorMask.y + 0.03, cl_luma);
				if (cl_fluorMask.z >= 0.0 && cl_part > 0.0) {
					float cl_d = cl_mx - cl_mn;
					float cl_hue = 0.0;
					if (cl_d > 1.0e-4) {
						cl_hue = cl_mx == cl_c.r ? (cl_c.g - cl_c.b) / cl_d : (cl_mx == cl_c.g ? 2.0 + (cl_c.b - cl_c.r) / cl_d : 4.0 + (cl_c.r - cl_c.g) / cl_d);
						cl_hue = fract(cl_hue / 6.0);
					}
					float cl_away = abs(fract(cl_hue - cl_fluorMask.z + 0.5) - 0.5);
					cl_part *= (1.0 - smoothstep(cl_fluorMask.w, cl_fluorMask.w + 0.03, cl_away)) * smoothstep(0.06, 0.18, cl_mx > 1.0e-3 ? cl_d / cl_mx : 0.0);
				}
				return cl_fluor.rgb * (cl_fluor.a * cl_part * mix(0.5, 1.0, cl_luma));
			}
			""";

	private static final String UV_DEFERRED_MERGE_FN = """
			vec3 cl_sampleDeferredUvGlow() {
				ivec2 cl_px = ivec2(gl_FragCoord.xy);
				vec4 cl_g = texelFetch(cl_uvGlowTex, cl_px, 0);
				if (cl_g.a <= 0.0 || (cl_g.r + cl_g.g + cl_g.b) <= 1.0e-5) return vec3(0.0);
				float cl_d = texelFetch(depthtex1, cl_px, 0).r;
				if (cl_d >= 0.999999) return vec3(0.0);
				vec2 cl_sz = vec2(textureSize(depthtex1, 0));
				vec2 cl_uv = gl_FragCoord.xy / max(cl_sz, vec2(1.0));
				vec4 cl_vp = gbufferProjectionInverse * vec4(cl_uv * 2.0 - 1.0, cl_d * 2.0 - 1.0, 1.0);
				float cl_sceneZ = abs(cl_vp.z / max(abs(cl_vp.w), 1.0e-5));
				if (abs(cl_g.a - cl_sceneZ) <= max(0.35, cl_sceneZ * 0.05)) {
					return cl_g.rgb;
				}
				return vec3(0.0);
			}
			""";

	private record DrawBufferTarget(String expr, boolean isVec4) {
		String rgbTarget() {
			return isVec4 ? expr + ".rgb" : expr;
		}
	}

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

		// Skip Distant Horizons LOD passes and compute shaders
		if (patch == Patch.DH_TERRAIN || patch == Patch.DH_GENERIC || patch == Patch.COMPUTE) return;

		boolean isShaderPackInUse = OculusCompat.isShaderPackInUse();
		String packName = isShaderPackInUse ? OculusCompat.getCurrentShaderPackName() : null;
		boolean skipColoredLight = status == 4 || (status != 3 && OculusCompat.isShaderLegacyPatched(packName));
		String resolvedName = ((ResolvedShaderPack) pack).colorfullighting$getResolvedName();

		if (!stage.equals(TextureStage.GBUFFERS_AND_SHADOW)) {
			if (!skipColoredLight && status == 1) {
				ShaderSpecificPatcher.runAll(t, tree, root, parameters, core, type);
			}
			// Deferred UV side-channel merge onto colortex0 (both compat and core deferred/composite passes)
			if (patch == Patch.COMPOSITE
					&& type == PatchShaderType.FRAGMENT
					&& (stage == TextureStage.DEFERRED || stage == TextureStage.COMPOSITE_AND_FINAL)
					&& IrisBlacklight.isDeferredMergePass(parameters.name)) {
				injectDeferredUvMerge(tree, root, parameters);
			}
			return;
		}

		boolean isShadow = isShadowPass(parameters.name);

		if (!skipColoredLight) {
			if (status == 3) {
				if (type == PatchShaderType.VERTEX) {
					injectUnit(tree, root, Resources.DECODE_LIGHT_FULL);
				}
				root.rename("cl_NightVibrancy", "colorfullighting_mod_injected_u_NightVibrancy");
				injectUnit(tree, root, Resources.LIGHT_DATA_FULL);
				injectUnit(tree, root, Resources.BLEND_LIGHT_FULL);
			} else if (type == PatchShaderType.FRAGMENT) {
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

		// UV Blacklight Fluorescence injection on eligible non-shadow gbuffers passes (runs even on status 3/4
		// or legacy-patched packs unless the shader already defines cl_uvStrength / cl_v_Wrel).
		if (!shouldSkipUvGbuffers(parameters, isShadow)) {
			if (type == PatchShaderType.VERTEX) {
				injectUvVertex(tree, root, parameters, core);
			} else if (type == PatchShaderType.FRAGMENT) {
				injectUvFragment(tree, root, parameters, core, resolvedName);
			}
		}
	}

	private static boolean isShadowPass(@Nullable String name) {
		if (name == null) return false;
		String lower = name.toLowerCase(Locale.ROOT);
		return lower.startsWith("shadow") || lower.endsWith("_shadow");
	}

	private static String normalizePassName(@Nullable String name) {
		if (name == null) return "";
		String lower = name.toLowerCase(Locale.ROOT);
		return lower.startsWith("gbuffers_") ? lower.substring(9) : lower;
	}

	private static boolean shouldSkipUvGbuffers(Parameters parameters, boolean isShadow) {
		if (isShadow) return true;
		if (parameters.patch != Patch.SODIUM && parameters.patch != Patch.VANILLA) return true;
		if (parameters instanceof GeometryInfoParameters gip && (gip.hasGeometry || gip.hasTesselation)) return true;
		if (parameters.patch == Patch.SODIUM && IrisBlacklight.hasExtraStages(parameters.name)) return true;
		if (parameters instanceof VanillaParameters vp && (vp.isLines() || vp.inputs.isNewLines() || vp.inputs.isGlint())) {
			return true;
		}
		String norm = normalizePassName(parameters.name);
		if (norm.isEmpty()) return false;
		return norm.equals("lines")
				|| norm.startsWith("sky_") || norm.equals("sky") || norm.equals("skybasic") || norm.equals("skytextured")
				|| norm.startsWith("clouds")
				|| norm.equals("weather")
				|| norm.equals("lightning")
				|| norm.equals("leash")
				|| norm.equals("text_bg")
				|| norm.equals("glint") || norm.equals("armor_glint")
				|| norm.equals("beacon") || norm.equals("beaconbeam")
				|| norm.equals("basic") || norm.equals("basic_color")
				|| norm.equals("sps");
	}

	private static void injectUvVertex(TranslationUnit tree, Root root, Parameters parameters, boolean core) {
		try {
			if (root.identifierIndex.has("cl_v_Wrel")) return;
			VersionStatement vs = tree.getVersionStatement();
			if (vs != null && vs.version != null && vs.version.number < 130) return;
			if (tree.getOneFunctionDefinitionBodyOptional("main").isEmpty()) return;

			boolean isSodium = parameters.patch == Patch.SODIUM;
			boolean hasNormal = isSodium || !(parameters instanceof VanillaParameters vp) || vp.inputs.hasNormal();
			boolean hasTex = isSodium || !(parameters instanceof VanillaParameters vp) || vp.inputs.hasTex();
			boolean hasChunkOffset = !isSodium && (parameters instanceof VanillaParameters vp) && vp.hasChunkOffset;

			String q = core ? "out " : "varying ";
			StringBuilder decls = new StringBuilder();
			decls.append(q).append("vec3 cl_v_Wrel;\n");
			decls.append(q).append("vec3 cl_v_Normal;\n");
			decls.append(q).append("vec2 cl_v_Uv0;\n");
			decls.append(q).append("vec4 cl_v_Vert;\n");
			if (!root.identifierIndex.has("gbufferModelViewInverse")) {
				decls.append("uniform mat4 gbufferModelViewInverse;\n");
			}

			String mvName = "modelViewMatrix";
			String coName = "chunkOffset";
			if (isSodium && core) {
				if (root.identifierIndex.has("iris_ModelViewMatrix")) {
					mvName = "iris_ModelViewMatrix";
				} else if (!root.identifierIndex.has("modelViewMatrix")) {
					decls.append("uniform mat4 modelViewMatrix;\n");
				}
				if (root.identifierIndex.has("u_RegionOffset")) {
					coName = "u_RegionOffset";
				} else if (!root.identifierIndex.has("chunkOffset")) {
					decls.append("uniform vec3 chunkOffset;\n");
				}
			}

			String viewStmt;
			String normalStmt;
			String uv0Stmt;
			String vertStmt;
			if (isSodium) {
				if (core) {
					viewStmt = "vec4 cl_v_view = " + mvName + " * vec4(vaPosition + " + coName + ", 1.0);";
					normalStmt = "cl_v_Normal = vaNormal;";
					uv0Stmt = "cl_v_Uv0 = vaUV0;";
					vertStmt = "cl_v_Vert = vaColor;";
				} else {
					viewStmt = "vec4 cl_v_view = gl_ModelViewMatrix * gl_Vertex;";
					normalStmt = "cl_v_Normal = gl_Normal;";
					uv0Stmt = "cl_v_Uv0 = gl_MultiTexCoord0.xy;";
					vertStmt = "cl_v_Vert = gl_Color;";
				}
			} else if (core) {
				viewStmt = hasChunkOffset
						? "vec4 cl_v_view = modelViewMatrix * vec4(vaPosition + chunkOffset, 1.0);"
						: "vec4 cl_v_view = modelViewMatrix * vec4(vaPosition, 1.0);";
				normalStmt = hasNormal
						? "cl_v_Normal = mat3(gbufferModelViewInverse) * (normalMatrix * vaNormal);"
						: "cl_v_Normal = vec3(0.0);";
				uv0Stmt = hasTex ? "cl_v_Uv0 = vaUV0;" : "cl_v_Uv0 = vec2(0.5);";
				vertStmt = "cl_v_Vert = vaColor;";
			} else {
				viewStmt = "vec4 cl_v_view = gl_ModelViewMatrix * gl_Vertex;";
				normalStmt = hasNormal
						? "cl_v_Normal = mat3(gbufferModelViewInverse) * (gl_NormalMatrix * gl_Normal);"
						: "cl_v_Normal = vec3(0.0);";
				uv0Stmt = hasTex ? "cl_v_Uv0 = gl_MultiTexCoord0.xy;" : "cl_v_Uv0 = vec2(0.5);";
				vertStmt = "cl_v_Vert = gl_Color;";
			}

			injectUnit(tree, root, decls.toString());

			// Prepend to main() so SodiumTransformer.injectVertInit still prepends `_vert_init();` ahead of us,
			// while capturing raw gl_Color/vaColor AFTER CommonTransformations' generic tint replacement ran.
			ASTParser parser = ASTParser._getInternalInstance();
			List<Statement> stmts = new ArrayList<>(5);
			stmts.add(parser.parseStatement(root, viewStmt));
			stmts.add(parser.parseStatement(root, "cl_v_Wrel = (gbufferModelViewInverse * cl_v_view).xyz;"));
			stmts.add(parser.parseStatement(root, normalStmt));
			stmts.add(parser.parseStatement(root, uv0Stmt));
			stmts.add(parser.parseStatement(root, vertStmt));
			tree.prependMainFunctionBody(stmts);
		} catch (RuntimeException e) {
			ColorfulLighting.LOGGER.warn("Iris UV vertex injection skipped for {}: {}", parameters.name, e.toString());
		}
	}

	private static void injectUvFragment(
			TranslationUnit tree,
			Root root,
			Parameters parameters,
			boolean core,
			String resolvedName
	) {
		try {
			if (root.identifierIndex.has("cl_uvStrength")) return;
			VersionStatement vs = tree.getVersionStatement();
			int verNum = (vs != null && vs.version != null) ? vs.version.number : 330;
			if (verNum < 130) return;

			String norm = normalizePassName(parameters.name);
			boolean isSodium = parameters.patch == Patch.SODIUM;
			boolean isTerrain = isSodium
					|| norm.startsWith("terrain")
					|| norm.equals("translucent")
					|| norm.equals("moving_block")
					|| norm.contains("water");
			boolean isTranslucent = norm.contains("translucent")
					|| norm.contains("water")
					|| norm.contains("particle")
					|| norm.endsWith("_trans")
					|| norm.startsWith("hand_")
					|| norm.equals("hand");
			boolean isEntityOrBe = !isTerrain && (norm.contains("entit")
					|| norm.contains("block_entity")
					|| norm.startsWith("be_")
					|| norm.contains("block")
					|| norm.startsWith("text")
					|| norm.contains("ie_compat")
					|| norm.startsWith("hand"));
			boolean hasTex = isSodium || !(parameters instanceof VanillaParameters vp) || vp.inputs.hasTex();
			boolean linearHdr = !"Lightmap".equals(resolvedName);
			boolean isDeferredOpaque = IrisBlacklight.isDeferredPack() && !isTranslucent;

			DrawBufferTarget target = null;
			if (isDeferredOpaque) {
				if (!IrisBlacklight.isDeferredSideChannelEnabled()) return;
				if (verNum < 420) {
					if (root.identifierIndex.has("coherent") || root.identifierIndex.has("image2D")) return;
					if (vs != null) {
						vs.version = Version.GLSL42;
					}
				}
			} else {
				target = findDrawBufferTarget(tree, root, 0);
				if (target == null) return;
			}

			FunctionDefinition mainFn = findMainFunction(tree);
			if (mainFn == null) return;

			String q = core ? "in " : "varying ";
			StringBuilder src = new StringBuilder();
			src.append(q).append("vec3 cl_v_Wrel;\n");
			src.append(q).append("vec3 cl_v_Normal;\n");
			src.append(q).append("vec2 cl_v_Uv0;\n");
			src.append(q).append("vec4 cl_v_Vert;\n");
			src.append(UV_SAMPLER_UNIFORMS);
			if (hasTex) {
				src.append("uniform sampler2D cl_albedoTex;\n");
			}
			if (isEntityOrBe) {
				src.append("uniform float cl_uvEntityScale;\n");
				src.append("uniform vec4 cl_fluor;\n");
				src.append("uniform vec4 cl_fluorMask;\n");
			}
			if (isDeferredOpaque) {
				src.append("layout(rgba16f) uniform coherent image2D cl_uvGlowImg;\n");
			}

			src.append(UV_SAMPLE_FN);
			if (isEntityOrBe) {
				src.append(UV_FLUOR_FN);
			}

			String sampleExpr = hasTex
					? (core ? "texture(cl_albedoTex, cl_v_Uv0)" : "texture2D(cl_albedoTex, cl_v_Uv0)")
					: "vec4(1.0)";

			// Build cl_computeUvGlow(vec3 cl_texRgb)
			src.append("vec3 cl_computeUvGlow(vec3 cl_texRgb) {\n");
			if (isTerrain) {
				src.append("""
						vec3 cl_n = cl_v_Normal;
						float cl_nn = dot(cl_n, cl_n);
						cl_n = cl_nn > 1.0e-4 ? cl_n * inversesqrt(cl_nn) : vec3(0.0);
						float cl_uv = cl_sampleUv(cl_v_Wrel + cl_n * 0.5);
						if (cl_uv <= 0.002) return vec3(0.0);
						vec3 cl_vert = cl_v_Vert.rgb;
						vec3 cl_albedo = cl_texRgb * cl_vert;
						float cl_mx = max(cl_albedo.r, max(cl_albedo.g, cl_albedo.b));
						float cl_mn = min(cl_albedo.r, min(cl_albedo.g, cl_albedo.b));
						if (cl_mx <= 1.0e-3) return vec3(0.0);
						float cl_shade = max(cl_vert.r, max(cl_vert.g, cl_vert.b));
						float cl_value = cl_mx / max(cl_shade, 1.0e-3);
						float cl_sat = (cl_mx - cl_mn) / cl_mx;
						float cl_vivid = smoothstep(0.45, 0.85, cl_sat) * smoothstep(0.3, 0.65, cl_value);
						float cl_white = smoothstep(0.72, 0.92, cl_mn / max(cl_shade, 1.0e-3));
						vec3 cl_glow = cl_texRgb * (cl_vert * (cl_vivid * 1.25 / cl_mx) + vec3(0.55, 0.7, 1.0) * (cl_white * 0.4)) * (cl_uv * cl_uvStrength);
						""");
			} else {
				if (isEntityOrBe) {
					src.append("if (cl_uvEntityScale <= 0.0) return vec3(0.0);\n");
				}
				src.append("""
						float cl_uv = cl_sampleUv(cl_v_Wrel);
						if (cl_uv <= 0.002) return vec3(0.0);
						vec3 cl_albedo = cl_texRgb * clamp(cl_v_Vert.rgb, 0.0, 1.0);
						vec3 cl_glow = vec3(0.0);
						float cl_mx = max(cl_albedo.r, max(cl_albedo.g, cl_albedo.b));
						float cl_mn = min(cl_albedo.r, min(cl_albedo.g, cl_albedo.b));
						if (cl_mx > 1.0e-3) {
							float cl_vivid = smoothstep(0.45, 0.85, (cl_mx - cl_mn) / cl_mx) * smoothstep(0.25, 0.6, cl_mx);
							float cl_white = smoothstep(0.72, 0.92, cl_mn);
							cl_glow += (cl_albedo * (cl_vivid * 1.25 / cl_mx) + cl_albedo * vec3(0.55, 0.7, 1.0) * (cl_white * 0.4)) * (cl_uv * cl_uvStrength);
						}
						""");
				if (isEntityOrBe) {
					src.append("if (cl_fluor.a > 0.0) cl_glow += cl_fluorGlow(cl_albedo) * (cl_uv * cl_uvStrength);\n");
				}
			}
			if (linearHdr) {
				src.append("return pow(max(cl_glow, vec3(0.0)), vec3(2.2)) * 1.35;\n");
			} else {
				src.append("return cl_glow;\n");
			}
			src.append("}\n");

			// Build helper for deferred side-channel write so early return never bypasses CommonTransformer's alpha-test discard in main()
			String wrapperMain;
			if (isDeferredOpaque) {
				AlphaTest alphaTest = parameters.getAlphaTest();
				String alphaGuard = (!core && alphaTest != null && alphaTest != AlphaTest.ALWAYS)
						? ("if (cl_tex4.a < " + String.format(Locale.ROOT, "%.6f", alphaTest.reference()) + ") return;\n")
						: "";
				src.append("void cl_writeDeferredUvGlow() {\n")
						.append("vec4 cl_tex4 = ").append(sampleExpr).append(";\n")
						.append(alphaGuard)
						.append("vec3 cl_glow = cl_computeUvGlow(cl_tex4.rgb);\n")
						.append("ivec2 cl_px = ivec2(gl_FragCoord.xy);\n")
						.append("float cl_linZ = 1.0 / max(gl_FragCoord.w, 1.0e-5);\n")
						.append("vec4 cl_prev = imageLoad(cl_uvGlowImg, cl_px);\n")
						.append("if (cl_prev.a <= 0.0 || cl_linZ <= cl_prev.a + 0.05) {\n")
						.append("imageStore(cl_uvGlowImg, cl_px, vec4(cl_glow, cl_linZ));\n")
						.append("}\n")
						.append("}\n");
				wrapperMain = """
						void main() {
							cl_uv_origMain();
							if (cl_uvStrength > 0.0) {
								cl_writeDeferredUvGlow();
							}
						}
						""";
			} else {
				wrapperMain = "void main() {\n"
						+ "\tcl_uv_origMain();\n"
						+ "\tif (cl_uvStrength > 0.0) {\n"
						+ "\t\tvec4 cl_tex4 = " + sampleExpr + ";\n"
						+ "\t\t" + target.rgbTarget() + " += cl_computeUvGlow(cl_tex4.rgb);\n"
						+ "\t}\n"
						+ "}\n";
			}

			mainFn.getFunctionPrototype().getName().setName("cl_uv_origMain");
			injectUnit(tree, root, src.toString());
			ExternalDeclaration wrapperDecl = ASTParser._getInternalInstance().parseExternalDeclaration(root, wrapperMain);
			tree.injectNode(ASTInjectionPoint.END, wrapperDecl);
		} catch (RuntimeException e) {
			ColorfulLighting.LOGGER.warn("Iris UV fragment injection skipped for {}: {}", parameters.name, e.toString());
		}
	}

	private static void injectDeferredUvMerge(TranslationUnit tree, Root root, Parameters parameters) {
		try {
			if (root.identifierIndex.has("cl_uvGlowTex")) return;
			VersionStatement vs = tree.getVersionStatement();
			if (vs != null && vs.version != null && vs.version.number < 130) return;

			int slot = IrisBlacklight.deferredMergeSlot();
			DrawBufferTarget target = findDrawBufferTarget(tree, root, slot);
			if (target == null) return;

			FunctionDefinition mainFn = findMainFunction(tree);
			if (mainFn == null) return;

			StringBuilder decls = new StringBuilder();
			if (!root.identifierIndex.has("cl_uvStrength")) {
				decls.append("uniform float cl_uvStrength;\n");
			}
			decls.append("uniform sampler2D cl_uvGlowTex;\n");
			if (!root.identifierIndex.has("depthtex1")) {
				decls.append("uniform sampler2D depthtex1;\n");
			}
			if (!root.identifierIndex.has("gbufferProjectionInverse")) {
				decls.append("uniform mat4 gbufferProjectionInverse;\n");
			}

			String wrapperMain = "void main() {\n"
					+ "\tcl_uv_origMain();\n"
					+ "\tif (cl_uvStrength > 0.0) {\n"
					+ "\t\t" + target.rgbTarget() + " += cl_sampleDeferredUvGlow();\n"
					+ "\t}\n"
					+ "}\n";

			mainFn.getFunctionPrototype().getName().setName("cl_uv_origMain");
			injectUnit(tree, root, decls.toString());
			// Inject merge helper + wrapper main at END so existing pack uniforms (depthtex1, gbufferProjectionInverse) are always in scope.
			ExternalDeclaration mergeFnDecl = ASTParser._getInternalInstance().parseExternalDeclaration(root, UV_DEFERRED_MERGE_FN);
			tree.injectNode(ASTInjectionPoint.END, mergeFnDecl);
			ExternalDeclaration wrapperDecl = ASTParser._getInternalInstance().parseExternalDeclaration(root, wrapperMain);
			tree.injectNode(ASTInjectionPoint.END, wrapperDecl);
		} catch (RuntimeException e) {
			ColorfulLighting.LOGGER.warn("Iris deferred UV merge injection skipped for {}: {}", parameters.name, e.toString());
		}
	}

	@Nullable
	private static FunctionDefinition findMainFunction(TranslationUnit tree) {
		for (ExternalDeclaration child : tree.getChildren()) {
			if (child instanceof FunctionDefinition fn
					&& fn.getFunctionPrototype() != null
					&& fn.getFunctionPrototype().getName() != null
					&& "main".equals(fn.getFunctionPrototype().getName().getName())) {
				return fn;
			}
		}
		return null;
	}

	@Nullable
	private static DrawBufferTarget findDrawBufferTarget(TranslationUnit tree, Root root, int slotIndex) {
		DrawBufferTarget byOutColorName = null;
		DrawBufferTarget singleUnlabeledOut = null;
		int unlabeledOutCount = 0;

		for (ExternalDeclaration child : tree.getChildren()) {
			if (!(child instanceof DeclarationExternalDeclaration ded)) continue;
			if (!(ded.getDeclaration() instanceof TypeAndInitDeclaration decl)) continue;
			FullySpecifiedType fst = decl.getType();
			if (fst == null) continue;
			TypeQualifier tq = fst.getTypeQualifier();
			if (tq == null) continue;

			boolean isOut = false;
			int layoutLocation = -1;
			for (TypeQualifierPart part : tq.getParts()) {
				if (part instanceof StorageQualifier sq && sq.storageType == StorageQualifier.StorageType.OUT) {
					isOut = true;
				} else if (part instanceof LayoutQualifier lq) {
					for (LayoutQualifierPart lqp : lq.getParts()) {
						if (lqp instanceof NamedLayoutQualifierPart nlqp
								&& nlqp.getName() != null
								&& "location".equals(nlqp.getName().getName())
								&& nlqp.getExpression() instanceof LiteralExpression lit
								&& lit.isInteger()) {
							layoutLocation = (int) lit.getInteger();
						}
					}
				}
			}
			if (!isOut) continue;

			if (!(fst.getTypeSpecifier() instanceof BuiltinNumericTypeSpecifier bnts)) continue;
			boolean isVec4 = bnts.type == Type.F32VEC4;
			boolean isVec3 = bnts.type == Type.F32VEC3;
			if (!isVec4 && !isVec3) continue;

			for (DeclarationMember member : decl.getMembers()) {
				if (member.getName() == null || member.getArraySpecifier() != null) continue;
				String name = member.getName().getName();
				if (layoutLocation == slotIndex) {
					return new DrawBufferTarget(name, isVec4);
				}
				if (layoutLocation < 0) {
					unlabeledOutCount++;
					if (("outColor" + slotIndex).equals(name)) {
						byOutColorName = new DrawBufferTarget(name, isVec4);
					}
					if (singleUnlabeledOut == null) {
						singleUnlabeledOut = new DrawBufferTarget(name, isVec4);
					}
				}
			}
		}

		if (byOutColorName != null) return byOutColorName;
		if (hasFragDataIndex(root, slotIndex)) {
			return new DrawBufferTarget("gl_FragData[" + slotIndex + "]", true);
		}
		if (slotIndex == 0 && root.identifierIndex.has("gl_FragColor")) {
			return new DrawBufferTarget("gl_FragColor", true);
		}
		if (slotIndex == 0 && unlabeledOutCount == 1 && singleUnlabeledOut != null) {
			return singleUnlabeledOut;
		}
		return null;
	}

	private static boolean hasFragDataIndex(Root root, int slotIndex) {
		if (!root.identifierIndex.has("gl_FragData")) return false;
		Set<Identifier> ids = root.identifierIndex.get("gl_FragData");
		if (ids == null) return false;
		for (Identifier id : ids) {
			ArrayAccessExpression arr = id.getAncestor(ArrayAccessExpression.class);
			if (arr != null && arr.getRight() instanceof LiteralExpression lit && lit.isInteger() && lit.getInteger() == slotIndex) {
				return true;
			}
		}
		return false;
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
