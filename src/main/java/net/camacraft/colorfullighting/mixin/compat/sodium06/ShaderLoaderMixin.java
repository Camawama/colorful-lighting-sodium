package net.camacraft.colorfullighting.mixin.compat.sodium06;

import net.caffeinemc.mods.sodium.client.gl.shader.ShaderLoader;
import net.camacraft.colorfullighting.common.ColorfulLightingConfig;
import net.camacraft.colorfullighting.common.Config;
import net.camacraft.colorfullighting.compat.dynamiclights.DynamicLightsCompat;
import net.camacraft.colorfullighting.compat.dynamiclights.FragmentSpots;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Serves Colorful Lighting's Sodium GLSL includes ({@code sodium:include/cl_light.glsl} and
 * {@code sodium:include/cl_light_frag.glsl}) from the resource pack stack (with classpath fallback)
 * and dynamically patches Sodium's {@code blocks/block_layer_opaque.vsh} and {@code .fsh}.
 *
 * <p>Dynamic patching avoids shipping full shader overrides, so the same code works cleanly across
 * both Sodium 0.6.x ({@code v_MaterialMipBias}) and Sodium 0.8.x ({@code flat out uint v_Material}
 * + {@code MAX_TEXTURE_LOD_BIAS}) without breaking version-specific material/LOD uniforms.
 */
@Pseudo
@Mixin(value = ShaderLoader.class, remap = false)
public abstract class ShaderLoaderMixin {
    @Unique
    private static final Logger COLORFULLIGHTING$LOGGER = LoggerFactory.getLogger("ColorfulLighting");

    @Unique
    private static final Pattern COLORFULLIGHTING$VERSION_LINE = Pattern.compile("^\\s*#version\\b[^\\r\\n]*", Pattern.MULTILINE);

    @Unique
    private static final Pattern COLORFULLIGHTING$MAIN = Pattern.compile("void\\s+main\\s*\\(\\s*(?:void)?\\s*\\)");

    @Unique
    private static final Pattern COLORFULLIGHTING$V_COLOR_WORD = Pattern.compile("\\bv_Color\\b");

    @Unique
    private static final Pattern COLORFULLIGHTING$VERT_LIGHT_ASSIGN = Pattern.compile(
            "v_Color\\s*=\\s*_vert_color\\s*\\*\\s*texture\\s*\\(\\s*u_LightTex\\s*,\\s*_vert_tex_light_coord\\s*\\)\\s*;"
    );

    @Inject(method = "getShaderSource", at = @At("HEAD"), cancellable = true)
    private static void colorfullighting$shaderFromResourcePacks(ResourceLocation id, CallbackInfoReturnable<String> cir) {
        if (id == null) {
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.getResourceManager() != null) {
            ResourceLocation packId = ResourceLocation.fromNamespaceAndPath(id.getNamespace(), "shaders/" + id.getPath());
            try {
                Optional<Resource> res = mc.getResourceManager().getResource(packId);
                if (res.isPresent()) {
                    try (InputStream in = res.get().open()) {
                        String src = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                        if (Boolean.getBoolean("colorfullighting.debugShaderSources")) {
                            COLORFULLIGHTING$LOGGER.info("Sodium shader {} from resource pack ({})", id, res.get().sourcePackId());
                        }
                        cir.setReturnValue(colorfullighting$patchShader(id, src));
                        return;
                    }
                }
            } catch (Throwable ignored) {
                // Fall through to classpath fallback or Sodium's loader
            }
        }

        // Fallback if Sodium compiles shaders before the built-in pack has finished mounting
        if ("sodium".equals(id.getNamespace())
                && ("include/cl_light.glsl".equals(id.getPath()) || "include/cl_light_frag.glsl".equals(id.getPath()))) {
            String cp = "/resourcepacks/colorful_lighting_sodium_shaders/assets/sodium/shaders/" + id.getPath();
            try (InputStream in = ShaderLoaderMixin.class.getResourceAsStream(cp)) {
                if (in != null) {
                    cir.setReturnValue(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                }
            } catch (Throwable t) {
                COLORFULLIGHTING$LOGGER.error("Failed to load built-in Sodium include {}", cp, t);
            }
        }
    }

    @Inject(method = "getShaderSource", at = @At("RETURN"), cancellable = true)
    private static void colorfullighting$patchLoadedShader(ResourceLocation id, CallbackInfoReturnable<String> cir) {
        String source = cir.getReturnValue();
        if (id == null || source == null) {
            return;
        }
        String patched = colorfullighting$patchShader(id, source);
        if (patched != source) {
            cir.setReturnValue(patched);
        }
    }

    @Unique
    private static String colorfullighting$patchShader(ResourceLocation id, String source) {
        if (!"sodium".equals(id.getNamespace())) {
            return source;
        }
        String path = id.getPath();
        if (!path.startsWith("blocks/")) {
            return source;
        }
        if (path.endsWith(".vsh")) {
            return colorfullighting$patchVertexShader(id, source);
        }
        if (path.endsWith(".fsh")) {
            return colorfullighting$patchFragmentShader(id, source);
        }
        return source;
    }

    @Unique
    private static String colorfullighting$buildDefines(boolean vertex, String source) {
        boolean dynamic = DynamicLightsCompat.hasExternalProviders();
        boolean blacklight = ColorfulLightingConfig.blacklight()
                && (dynamic || !Config.uvBlocks().isEmpty());

        StringBuilder defines = new StringBuilder();
        defines.append("\n#define COLORFUL_LIGHTING_MOD_PRESENT\n");
        if (vertex) {
            defines.append("#define CL_VERTEX_SHADER\n");
        }
        if (dynamic || blacklight) {
            defines.append("#define CL_DYNAMIC_LIGHTS\n");
        }
        if (blacklight) {
            defines.append("#define CL_BLACKLIGHT\n");
        }
        if (!vertex && source.contains("u_BlockTex") && source.contains("v_TexCoord")) {
            defines.append("#define CL_FRAG_ALBEDO\n");
        }
        return defines.toString();
    }

    @Unique
    private static String colorfullighting$insertAfterVersion(String source, String defines) {
        Matcher ver = COLORFULLIGHTING$VERSION_LINE.matcher(source);
        if (ver.find()) {
            return source.substring(0, ver.end()) + defines + source.substring(ver.end());
        }
        return defines + source;
    }

    @Unique
    private static String colorfullighting$patchVertexShader(ResourceLocation id, String source) {
        if (source.contains("_cl_sample_lightmap")) {
            return source;
        }

        Matcher lightAssign = COLORFULLIGHTING$VERT_LIGHT_ASSIGN.matcher(source);
        if (!lightAssign.find()) {
            COLORFULLIGHTING$LOGGER.warn("Colorful Lighting: could not find lightmap assignment in {}; Sodium colored lighting will be inactive for this shader", id);
            return source;
        }

        String replacement =
                "#ifdef CL_DYNAMIC_LIGHTS\n" +
                "    vec3 cl_wrel = cl_dynInvView * (u_ModelViewMatrix * vec4(position, 1.0)).xyz;\n" +
                "    mat3 cl_toWorld = cl_dynInvView * mat3(u_ModelViewMatrix);\n" +
                "    v_Color = _vert_color * _cl_sample_lightmap(u_LightTex, _vert_tex_light_coord, cl_wrel, cl_toWorld);\n" +
                "    cl_v_Wrel = cl_wrel;\n" +
                "    cl_v_Normal = cl_faceNormal;\n" +
                "    cl_v_Base = cl_baseLight;\n" +
                "    cl_v_Vert = _vert_color;\n" +
                "    cl_v_Abs = cl_vertAbs;\n" +
                "#ifdef CL_BLACKLIGHT\n" +
                "    cl_v_Uv = cl_uvAcc;\n" +
                "#endif\n" +
                "#else\n" +
                "    v_Color = _vert_color * _cl_sample_lightmap(u_LightTex, _vert_tex_light_coord, vec3(0.0), mat3(1.0));\n" +
                "#endif";

        String withCall = source.substring(0, lightAssign.start()) + replacement + source.substring(lightAssign.end());

        Matcher main = COLORFULLIGHTING$MAIN.matcher(withCall);
        if (!main.find()) {
            COLORFULLIGHTING$LOGGER.warn("Colorful Lighting: could not find main() in {}", id);
            return source;
        }

        String headerInsert =
                "\n#ifdef CL_DYNAMIC_LIGHTS\n" +
                "out vec3 cl_v_Wrel;\n" +
                "out vec3 cl_v_Normal;\n" +
                "out vec4 cl_v_Base;\n" +
                "out vec4 cl_v_Vert;\n" +
                "out vec3 cl_v_Abs;\n" +
                "#ifdef CL_BLACKLIGHT\n" +
                "out float cl_v_Uv;\n" +
                "#endif\n" +
                "#endif\n" +
                "#import <sodium:include/cl_light.glsl>\n\n";

        String withImport = withCall.substring(0, main.start()) + headerInsert + withCall.substring(main.start());
        String result = colorfullighting$insertAfterVersion(withImport, colorfullighting$buildDefines(true, withImport));

        COLORFULLIGHTING$LOGGER.info("Colorful Lighting: patched Sodium vertex shader {}", id);
        return result;
    }

    @Unique
    private static String colorfullighting$patchFragmentShader(ResourceLocation id, String source) {
        if (source.contains("cl_litColor") || source.contains("COLORFUL_LIGHTING_MOD_PRESENT")) {
            return source;
        }

        boolean dynamic = DynamicLightsCompat.hasExternalProviders();
        boolean blacklight = ColorfulLightingConfig.blacklight()
                && (dynamic || !Config.uvBlocks().isEmpty());
        if ((!dynamic && !blacklight) || (!FragmentSpots.ENABLED && !blacklight)) {
            FragmentSpots.markPatched(false);
            return colorfullighting$insertAfterVersion(source, colorfullighting$buildDefines(false, source));
        }

        Matcher main = COLORFULLIGHTING$MAIN.matcher(source);
        if (!source.contains("v_Color") || !main.find()) {
            FragmentSpots.markPatched(false);
            COLORFULLIGHTING$LOGGER.warn("Colorful Lighting: {} has no main() or v_Color to wrap; fragment spot lights disabled", id);
            return source;
        }

        String afterMain = source.substring(main.end());
        Matcher vColorMatcher = COLORFULLIGHTING$V_COLOR_WORD.matcher(afterMain);
        int vColorCount = 0;
        while (vColorMatcher.find()) {
            vColorCount++;
        }
        if (vColorCount == 0) {
            FragmentSpots.markPatched(false);
            COLORFULLIGHTING$LOGGER.warn("Colorful Lighting: {} does not read v_Color in main(); fragment spot lights disabled", id);
            return source;
        }

        // Rewrite v_Color references directly instead of emitting `#define v_Color cl_color`.
        // Veil's SodiumShaderProcessor (glsl-processor) hoists all `#define` directives to the top
        // of the shader, which would rename `in vec4 v_Color;` to `in vec4 cl_color;` and fail
        // compilation. When v_Color is read once (stock Sodium), keeping main() unwrapped also
        // preserves its leading `lodBias` declaration for Veil's dynamic-buffer preprocessor.
        StringBuilder out = new StringBuilder(source.length() + 512);
        out.append(source, 0, main.start());
        out.append("\n#ifdef CL_DYNAMIC_LIGHTS\n");
        out.append("#import <sodium:include/cl_light.glsl>\n");
        out.append("#import <sodium:include/cl_light_frag.glsl>\n");
        out.append("#endif\n");
        if (vColorCount == 1) {
            out.append(source, main.start(), main.end());
            out.append(COLORFULLIGHTING$V_COLOR_WORD.matcher(afterMain).replaceFirst("cl_litColor()"));
        } else {
            out.append("vec4 cl_color;\n");
            out.append("void cl_mainInner()");
            out.append(COLORFULLIGHTING$V_COLOR_WORD.matcher(afterMain).replaceAll("cl_color"));
            out.append("\nvoid main() {\n");
            out.append("    cl_color = cl_litColor();\n");
            out.append("    cl_mainInner();\n");
            out.append("}\n");
        }

        String result = colorfullighting$insertAfterVersion(out.toString(), colorfullighting$buildDefines(false, source));
        FragmentSpots.markPatched(FragmentSpots.ENABLED);
        COLORFULLIGHTING$LOGGER.info("Colorful Lighting: patched Sodium fragment shader {}", id);
        return result;
    }
}
