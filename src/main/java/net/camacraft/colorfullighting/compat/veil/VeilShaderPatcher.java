package net.camacraft.colorfullighting.compat.veil;

import net.camacraft.colorfullighting.common.Config;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Patches Veil custom vertex shaders (e.g. Simulated springs, ropes, laser lenses, diodes;
 * Aeronautics levitite; Veil Quasar particles) to decode Colorful Lighting's 32-bit packed
 * {@code UV2} lightmap format while preserving exact vanilla fallback when colored lighting is off.
 *
 * <p>Operates on Veil's already-preprocessed GLSL source (after {@code #include veil:light} has
 * been expanded and serialized by Veil's {@code GlslTreeStringWriter}, which parenthesizes binary
 * expressions such as {@code (UV2 / 16)} and {@code (UV2 * vec2(1.0, SableSkyLightScale))}).
 */
public final class VeilShaderPatcher {
    public static final String NIGHT_VIBRANCY_UNIFORM = "colorfullighting_mod_injected_u_NightVibrancy";

    /**
     * Matches {@code texelFetch(Sampler2, UV2 / 16, 0)} and Veil AST-serialized
     * {@code texelFetch(Sampler2, (UV2 / 16), 0)} (with optional float literal {@code 16.0}).
     */
    private static final Pattern TEXEL_FETCH_UV2 = Pattern.compile(
            "texelFetch\\s*\\(\\s*Sampler2\\s*,\\s*"
                    + "(?:\\(\\s*UV2\\s*/\\s*16(?:\\.0*[fF]?)?\\s*\\)|UV2\\s*/\\s*16(?:\\.0*[fF]?)?)"
                    + "\\s*,\\s*0\\s*\\)"
    );

    /**
     * Matches {@code minecraft_sample_lightmap(Sampler2, ivec2(UV2 * vec2(1.0, SableSkyLightScale)))}
     * and Veil AST-serialized {@code minecraft_sample_lightmap(Sampler2, ivec2((UV2 * vec2(1.0, SableSkyLightScale))))}
     * (with balanced optional parentheses and optional {@code vec2(UV2)} cast).
     */
    private static final Pattern SAMPLE_LIGHTMAP_SKY_SCALE = Pattern.compile(
            "minecraft_sample_lightmap\\s*\\(\\s*Sampler2\\s*,\\s*ivec2\\s*\\(\\s*"
                    + "(?:\\(\\s*(?:vec2\\s*\\(\\s*UV2\\s*\\)|UV2)\\s*\\*\\s*vec2\\s*\\(\\s*1(?:\\.0*)?[fF]?\\s*,\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*\\)\\s*\\)"
                    + "|(?:vec2\\s*\\(\\s*UV2\\s*\\)|UV2)\\s*\\*\\s*vec2\\s*\\(\\s*1(?:\\.0*)?[fF]?\\s*,\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*\\))"
                    + "\\s*\\)\\s*\\)"
    );

    private static final Pattern CALL_SAMPLE_LIGHTMAP = Pattern.compile("\\bminecraft_sample_lightmap\\s*\\(");
    private static final Pattern CALL_SAMPLE_LIGHTMAP_COORDS = Pattern.compile("\\bminecraft_sample_lightmap_coords\\s*\\(");

    private static final String COLORED_LIGHT_HELPERS = """
            uniform float colorfullighting_mod_injected_u_NightVibrancy;

            vec4 cl_sample_vanilla_lightmap(sampler2D lightMap, ivec2 uv) {
                return texture(lightMap, clamp(vec2(uv) / 256.0, vec2(0.5 / 16.0), vec2(15.5 / 16.0)));
            }

            vec4 cl_sample_colored_components(sampler2D lightMap, int red8, int green8, int blue8, int skyCoord, float skyExposure) {
                vec3 sky = cl_sample_vanilla_lightmap(lightMap, ivec2(0, skyCoord)).xyz;
                vec3 block = vec3(
                    cl_sample_vanilla_lightmap(lightMap, ivec2(red8, 0)).r,
                    cl_sample_vanilla_lightmap(lightMap, ivec2(green8, 0)).r,
                    cl_sample_vanilla_lightmap(lightMap, ivec2(blue8, 0)).r
                );
                float lightFloor = cl_sample_vanilla_lightmap(lightMap, ivec2(0, 0)).r;
                block = max(block - lightFloor * (1.0 - clamp(vec3(float(red8), float(green8), float(blue8)) / 240.0, 0.0, 1.0)), vec3(0.0));
                float moonWashoutFactor = mix(1.0, 0.0, colorfullighting_mod_injected_u_NightVibrancy);
                float effectiveSkyBrightness = sky.r * moonWashoutFactor * skyExposure;
                float washFactor = max(0.1, 1.0 - effectiveSkyBrightness);
                block = mix(vec3(length(block)), block, washFactor * 0.25 + 0.75);
                return vec4(sky + block * (max(0.1, 1.0 - sky.r) * 0.9 + 0.1), 1.0);
            }

            vec4 sample_lightmap_colored(sampler2D lightMap, ivec2 uv) {
                int leastSignificantShort = uv.x;
                int mostSignificantShort = uv.y;
                int alpha4 = (mostSignificantShort >> 12) & 0xF;
                if (alpha4 != 0xF) {
                    return cl_sample_vanilla_lightmap(lightMap, uv);
                }
                int red8 = leastSignificantShort & 0xFF;
                int green8 = (leastSignificantShort >> 8) & 0xFF;
                int skyLight4 = mostSignificantShort & 0xF;
                int blue8 = (mostSignificantShort >> 4) & 0xFF;
                return cl_sample_colored_components(lightMap, red8, green8, blue8, skyLight4 << 4, float(skyLight4) / 16.0);
            }

            vec4 cl_sample_lightmap_colored_sky_scale(sampler2D lightMap, ivec2 uv, float skyScale) {
                int leastSignificantShort = uv.x;
                int mostSignificantShort = uv.y;
                int alpha4 = (mostSignificantShort >> 12) & 0xF;
                if (alpha4 != 0xF) {
                    return cl_sample_vanilla_lightmap(lightMap, ivec2(vec2(uv) * vec2(1.0, skyScale)));
                }
                int red8 = leastSignificantShort & 0xFF;
                int green8 = (leastSignificantShort >> 8) & 0xFF;
                int skyLight4 = mostSignificantShort & 0xF;
                int blue8 = (mostSignificantShort >> 4) & 0xFF;
                int scaledSkyCoord = int(clamp(float(skyLight4 << 4) * skyScale, 0.0, 240.0));
                float skyExposure = clamp(float(skyLight4) * skyScale, 0.0, 15.0) / 16.0;
                return cl_sample_colored_components(lightMap, red8, green8, blue8, scaledSkyCoord, skyExposure);
            }

            vec2 cl_sample_lightmap_coords(ivec2 uv) {
                int leastSignificantShort = uv.x;
                int mostSignificantShort = uv.y;
                int alpha4 = (mostSignificantShort >> 12) & 0xF;
                if (alpha4 != 0xF) {
                    return clamp(vec2(uv) / 256.0, vec2(0.5 / 16.0), vec2(15.5 / 16.0));
                }
                int red8 = leastSignificantShort & 0xFF;
                int green8 = (leastSignificantShort >> 8) & 0xFF;
                int skyLight4 = mostSignificantShort & 0xF;
                int blue8 = (mostSignificantShort >> 4) & 0xFF;
                float maxBlock = float(max(red8, max(green8, blue8)));
                vec2 vanillaUv = vec2((maxBlock / 255.0) * 240.0, float(skyLight4) * 16.0);
                return clamp(vanillaUv / 256.0, vec2(0.5 / 16.0), vec2(15.5 / 16.0));
            }
            """;

    private VeilShaderPatcher() {}

    /**
     * Patches a preprocessed Veil vertex shader source to decode colored {@code UV2} lightmap values.
     * Returns {@code source} unmodified if the shader does not sample {@code Sampler2}/{@code UV2}
     * via any recognized lightmap pattern or has already been patched.
     */
    public static String patchVertexShader(String source) {
        if (source == null || source.isEmpty()) {
            return source;
        }
        if (!source.contains("Sampler2") || !source.contains("UV2")) {
            return source;
        }
        if (source.contains("sample_lightmap_colored")) {
            return source;
        }

        boolean modified = false;
        String patched = source;

        // (a) texelFetch(Sampler2, UV2 / 16, 0) -> sample_lightmap_colored(Sampler2, UV2)
        Matcher texelMatcher = TEXEL_FETCH_UV2.matcher(patched);
        if (texelMatcher.find()) {
            patched = texelMatcher.replaceAll("sample_lightmap_colored(Sampler2, UV2)");
            modified = true;
        }

        // (b) minecraft_sample_lightmap(Sampler2, ivec2(UV2 * vec2(1.0, SableSkyLightScale)))
        //     -> cl_sample_lightmap_colored_sky_scale(Sampler2, UV2, SableSkyLightScale)
        Matcher skyScaleMatcher = SAMPLE_LIGHTMAP_SKY_SCALE.matcher(patched);
        if (skyScaleMatcher.find()) {
            StringBuilder sb = new StringBuilder(patched.length() + 64);
            do {
                String scaleIdent = skyScaleMatcher.group(1) != null ? skyScaleMatcher.group(1) : skyScaleMatcher.group(2);
                skyScaleMatcher.appendReplacement(sb, Matcher.quoteReplacement(
                        "cl_sample_lightmap_colored_sky_scale(Sampler2, UV2, " + scaleIdent + ")"
                ));
            } while (skyScaleMatcher.find());
            skyScaleMatcher.appendTail(sb);
            patched = sb.toString();
            modified = true;
        }

        // (c) Remaining calls to minecraft_sample_lightmap(...) (preserving function declarations/definitions)
        String afterLightmap = replaceFunctionCalls(patched, CALL_SAMPLE_LIGHTMAP, "sample_lightmap_colored(");
        if (afterLightmap != null) {
            patched = afterLightmap;
            modified = true;
        }

        // (d) Calls to minecraft_sample_lightmap_coords(...) (preserving function declarations/definitions)
        String afterCoords = replaceFunctionCalls(patched, CALL_SAMPLE_LIGHTMAP_COORDS, "cl_sample_lightmap_coords(");
        if (afterCoords != null) {
            patched = afterCoords;
            modified = true;
        }

        if (!modified) {
            return source;
        }

        return injectHelpers(patched);
    }

    /**
     * Computes the {@code colorfullighting_mod_injected_u_NightVibrancy} uniform value,
     * matching {@code ShaderInstanceMixin#postApply}.
     */
    public static float computeNightVibrancy() {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            return 1.0f;
        }
        float nightFactor = level.getStarBrightness(Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false));
        float moonVibrancy = Config.getMoonVibrancy(level.getMoonPhase());
        return Math.max(0.0f, Math.min(1.0f, nightFactor * moonVibrancy));
    }

    /**
     * Replaces all call-site occurrences matching {@code callPattern} with {@code replacement},
     * skipping function declarations/definitions (where a return type identifier immediately
     * precedes the function name). Returns {@code null} if no call sites were replaced.
     */
    private static String replaceFunctionCalls(String source, Pattern callPattern, String replacement) {
        Matcher matcher = callPattern.matcher(source);
        StringBuilder sb = null;
        while (matcher.find()) {
            if (isFunctionDeclaration(source, matcher.start())) {
                continue;
            }
            if (sb == null) {
                sb = new StringBuilder(source.length() + 64);
            }
            matcher.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        if (sb == null) {
            return null;
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    /**
     * Returns true if the token immediately preceding {@code nameStart} (ignoring whitespace) is
     * an identifier other than a GLSL statement keyword that can legally precede an expression
     * ({@code return}, {@code else}), indicating a function return type such as {@code vec4} or {@code vec2}.
     */
    private static boolean isFunctionDeclaration(String source, int nameStart) {
        int i = nameStart - 1;
        while (i >= 0 && Character.isWhitespace(source.charAt(i))) {
            i--;
        }
        if (i < 0 || !isIdentChar(source.charAt(i))) {
            return false;
        }
        int wordEnd = i + 1;
        while (i >= 0 && isIdentChar(source.charAt(i))) {
            i--;
        }
        String prevWord = source.substring(i + 1, wordEnd);
        return !prevWord.equals("return") && !prevWord.equals("else");
    }

    private static boolean isIdentChar(char c) {
        return (c >= 'a' && c <= 'z')
                || (c >= 'A' && c <= 'Z')
                || (c >= '0' && c <= '9')
                || c == '_';
    }

    /**
     * Injects {@link #COLORED_LIGHT_HELPERS} immediately after the {@code #version} line and any
     * leading {@code #extension}/{@code #pragma} directives.
     */
    private static String injectHelpers(String source) {
        int insertPos = findHeaderEnd(source);
        StringBuilder out = new StringBuilder(source.length() + COLORED_LIGHT_HELPERS.length() + 4);
        out.append(source, 0, insertPos);
        if (insertPos > 0 && source.charAt(insertPos - 1) != '\n') {
            out.append('\n');
        }
        out.append('\n').append(COLORED_LIGHT_HELPERS).append('\n');
        out.append(source, insertPos, source.length());
        return out.toString();
    }

    private static int findHeaderEnd(String source) {
        int len = source.length();
        int pos = 0;
        int lastDirectiveEnd = 0;
        while (pos < len) {
            int nl = source.indexOf('\n', pos);
            int lineEnd = nl >= 0 ? nl : len;
            int nextPos = nl >= 0 ? nl + 1 : len;
            String trimmed = source.substring(pos, lineEnd).trim();
            if (trimmed.isEmpty() || trimmed.startsWith("//")) {
                pos = nextPos;
                continue;
            }
            if (trimmed.startsWith("#version") || trimmed.startsWith("#extension") || trimmed.startsWith("#pragma")) {
                lastDirectiveEnd = nextPos;
                pos = nextPos;
                continue;
            }
            break;
        }
        if (lastDirectiveEnd > 0) {
            return lastDirectiveEnd;
        }
        // Fallback: if #version appeared after a block comment, insert right after the #version line.
        int versionIdx = source.indexOf("#version");
        if (versionIdx >= 0) {
            int nl = source.indexOf('\n', versionIdx);
            return nl >= 0 ? nl + 1 : len;
        }
        return 0;
    }
}
