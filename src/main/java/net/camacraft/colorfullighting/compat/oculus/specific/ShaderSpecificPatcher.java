package net.camacraft.colorfullighting.compat.oculus.specific;

import io.github.douira.glsl_transformer.ast.node.TranslationUnit;
import io.github.douira.glsl_transformer.ast.node.expression.Expression;
import io.github.douira.glsl_transformer.ast.node.expression.ReferenceExpression;
import io.github.douira.glsl_transformer.ast.node.external_declaration.ExternalDeclaration;
import io.github.douira.glsl_transformer.ast.node.statement.Statement;
import io.github.douira.glsl_transformer.ast.query.Root;
import io.github.douira.glsl_transformer.ast.transform.ASTParser;
import net.camacraft.colorfullighting.common.accessors.mixin.iris.CustomShaderProperties;
import net.camacraft.colorfullighting.common.accessors.mixin.iris.ResolvedShaderPack;
import net.camacraft.colorfullighting.compat.Resources;
import net.camacraft.colorfullighting.mixin.compat.iris.ShaderPackAccessor;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import net.irisshaders.iris.pipeline.transform.parameter.Parameters;
import net.irisshaders.iris.shaderpack.ShaderPack;
import net.irisshaders.iris.shaderpack.properties.ShaderProperties;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

public class ShaderSpecificPatcher {
	public static String resolveShader(ShaderPack pack) {
		ShaderProperties properties = ((ShaderPackAccessor) pack).getShaderProperties();
		String value = ((CustomShaderProperties) properties).colorfullighting$getPatcherFamily();
		if (value != null) return value;
		
		Path pth = ((ResolvedShaderPack) pack).colorfullighting$path();
		if (pth == null) return "Generic";

		// Super Duper Vanilla: forward shading via lib/lighting/complexShadingForward.glsl + blockLightColor
		try {
			Path sdvFwd = pth.resolve("lib/lighting/complexShadingForward.glsl");
			if (Files.isRegularFile(sdvFwd)) {
				String fwd = Resources.readStream(Files.newInputStream(sdvFwd));
				if (fwd.contains("blockLightColor")) {
					return "SuperDuperVanilla";
				}
			}
			Path sdvTerrain = pth.resolve("main/gbuffers/gbuffers_terrain.glsl");
			if (Files.isRegularFile(sdvTerrain)) {
				String t = Resources.readStream(Files.newInputStream(sdvTerrain));
				if (t.contains("Super Duper Vanilla")) {
					return "SuperDuperVanilla";
				}
			}
		} catch (Throwable ignored) {
		}

		Path pth1 = pth.resolve("shaders.settings");
		
		try {
			InputStream is = Files.newInputStream(pth1);
			String txt = Resources.readStream(is);
			txt = txt.replace("\r", "");
			
			// for sildur's shaders, these notices are good markers
			if (txt.startsWith("""
					/*
					Thank you for downloading Sildur's vibrant shaders, make sure you got it from the official source found here:
					https://sildurs-shaders.github.io/
					*/
					""")) {
				return "Sildur's Vibrant";
			} else if (txt.startsWith("""
					/*
					Sildur's Enhanced Default:
					https://www.patreon.com/Sildur
					https://sildurs-shaders.github.io/
					https://twitter.com/Sildurs_shaders
					https://www.curseforge.com/minecraft/customization/sildurs-enhanced-default
					
					Permissions:
					You are not allowed to edit, copy code or share my shaderpack under a different name or claim it as yours.
					*/""")) {
				return "Sildur's Enhanced Default";
			}
		} catch (Throwable ignored) {
		}
		
		pth1 = pth.resolve("program/composite.glsl");
		
		try {
			InputStream is = Files.newInputStream(pth1);
			String txt = Resources.readStream(is);
			txt = txt.replace("\r", "");
			
			if (txt.startsWith("""
					/////////////////////////////////////
					// Complementary Shaders by EminGT //
					""") || txt.startsWith("""
					//////////////////////////////////////////
					// Complementary Shaders by EminGT      //
					// With Euphoria Patches by SpacEagle17 //
					//////////////////////////////////////////
					"""))
				return "Complementary";
			String[] knownVersions = new String[]{
					"v8", "v9", "v10"
			};
			for (String knownVersion : knownVersions) {
				if (txt.contains("""
					/*\s
					BSL Shaders $version$ Series by Capt Tatsu\s
					https://capttatsu.com\s
					*/\s
					""".replace("$version$", knownVersion))) {
					return "BSL";
				}
			}
			if (txt.contains("""
					/*\s
					Insanity Shader is based from BSL Shaders by Capt Tatsu.
					
					Most of the code is made by Capt Tatsu. They gave me permission to use their code for Insanity.
					
					Support the original author by donating to them.
					*/\s
					"""))
				return "BSL";
		} catch (Throwable ignored) {
		}
		
		// Fallback family detection by lighting include structure (works for forks/renamed packs too)
		try {
			Path compMain = pth.resolve("lib/lighting/mainLighting.glsl");
			if (Files.isRegularFile(compMain) && Resources.readStream(Files.newInputStream(compMain)).contains("blocklightCol")) {
				return "Complementary";
			}
			Path bslFwd = pth.resolve("lib/lighting/forwardLighting.glsl");
			if (Files.isRegularFile(bslFwd) && Resources.readStream(Files.newInputStream(bslFwd)).contains("blocklightCol")) {
				return "BSL";
			}
		} catch (Throwable ignored) {
		}

		// Detect vanilla-lightmap-sampling packs (uniform sampler2D lightmap;) so CommonTransformations uses
		// blendLight in fragment without also applying a duplicate vertex-color tint.
		try {
			for (String candidate : new String[]{
					"gbuffers_terrain.fsh", "world0/gbuffers_terrain.fsh",
					"gbuffers_textured.fsh", "world0/gbuffers_textured.fsh",
					"program/gbuffers_terrain.glsl"
			}) {
				Path p = pth.resolve(candidate);
				if (Files.isRegularFile(p)) {
					String txt = Resources.readStream(Files.newInputStream(p));
					if (txt.contains("sampler2D lightmap")) {
						return "Lightmap";
					}
				}
			}
		} catch (Throwable ignored) {
		}

		return "Generic";
	}
	
	protected static boolean matchReference(String refTo, Expression expression) {
		if (expression.getExpressionType() == Expression.ExpressionType.REFERENCE) {
			ReferenceExpression ref = (ReferenceExpression) expression;
			return ref.getIdentifier().getName().equals(refTo);
		}
		return false;
	}

	/** Whether this pack family consumes {@code cl_blockLightTint} directly in its fragment lighting (so vertex-color tinting is skipped). */
	public static boolean hasDedicatedFragmentColorizer(String resolvedName) {
		return "SuperDuperVanilla".equals(resolvedName)
				|| "Complementary".equals(resolvedName)
				|| "BSL".equals(resolvedName)
				|| "Lightmap".equals(resolvedName);
	}

	public static void runAll(
			ASTParser t, TranslationUnit tree,
			Root root, Parameters parameters,
			boolean core, PatchShaderType type
	) {
		if (Iris.getCurrentPack().isEmpty()) return;
		ShaderPack pack = Iris.getCurrentPack().get();

		String name = ((ResolvedShaderPack) pack).colorfullighting$getResolvedName();

		switch (name) {
			case "SuperDuperVanilla":
				SuperDuperVanillaPatcher.patchSuperDuperVanilla(t, tree, root, parameters, core, type);
				break;
			case "Sildur's Vibrant":
				break;
			case "Complementary":
				ComplementaryPatcher.patchComplementary(t, tree, root, parameters, core, type);
				break;
			case "BSL":
				BSLPatcher.patchComplementary(t, tree, root, parameters, core, type);
				break;
		}
	}
	
	public static Expression expr(Root root, String s) {
		return ASTParser._getInternalInstance().parseExpression(root, s);
	}
	
	public static Statement statement(Root root, String s) {
		return ASTParser._getInternalInstance().parseStatement(root, s);
	}
	
	public static ExternalDeclaration declr(Root root, String s) {
		return ASTParser._getInternalInstance().parseExternalDeclaration(root, s);
	}
}
