// Colorful Lighting fragment include for Sodium 0.6+ / 0.8+: spot lights & blacklight.
#ifdef CL_DYNAMIC_LIGHTS
uniform sampler2D u_LightTex;

in vec3 cl_v_Wrel;
in vec3 cl_v_Normal;
in vec4 cl_v_Base;
in vec4 cl_v_Vert;
in vec3 cl_v_Abs;

#ifdef CL_BLACKLIGHT
in float cl_v_Uv;
uniform int cl_uvField;
uniform sampler3D cl_uvFieldTex;
uniform vec3 cl_uvFieldOrigin;
uniform float cl_uvFieldSize;
uniform int cl_uvShips;
uniform sampler3D cl_uvShipTex;
uniform mat4 cl_uvShipFromRel[4];

float cl_ultraviolet(vec3 n) {
    float uv = max(cl_uvAcc, cl_v_Uv);
    vec3 at = cl_v_Wrel + n * 0.5;
    if (cl_uvField > 0) {
        vec3 tc = (at - cl_uvFieldOrigin) / cl_uvFieldSize;
        if (all(greaterThan(tc, vec3(0.0))) && all(lessThan(tc, vec3(1.0)))) {
            vec2 f = textureLod(cl_uvFieldTex, tc, 0.0).rg;
            if (f.g > 0.02) uv = max(uv, f.r / f.g);
        }
    }
    if (cl_uvShips > 0) {
        for (int i = 0; i < cl_uvShips; i++) {
            vec3 cell = (cl_uvShipFromRel[i] * vec4(at, 1.0)).xyz;
            if (all(greaterThan(cell, vec3(0.5))) && all(lessThan(cell, vec3(63.5)))) {
                vec3 stc = vec3(cell.xy / 64.0, (float(i) * 64.0 + cell.z) / 256.0);
                vec2 f = textureLod(cl_uvShipTex, stc, 0.0).rg;
                if (f.g > 0.02) uv = max(uv, f.r / f.g);
            }
        }
    }
    return clamp(uv, 0.0, 1.0);
}

vec3 cl_blacklightGlow(float uv, vec4 tex) {
    vec3 vert = cl_v_Vert.rgb;
    vec3 albedo = tex.rgb * vert;
    float mx = max(albedo.r, max(albedo.g, albedo.b));
    float mn = min(albedo.r, min(albedo.g, albedo.b));
    if (mx <= 1.0e-3) return vec3(0.0);
    float shade = max(vert.r, max(vert.g, vert.b));
    float value = mx / max(shade, 1.0e-3);
    float sat = (mx - mn) / mx;
    float vivid = smoothstep(0.45, 0.85, sat) * smoothstep(0.3, 0.65, value);
    float white = smoothstep(0.72, 0.92, mn / max(shade, 1.0e-3));
    return (vert * (vivid * 1.25 / mx) + vec3(0.55, 0.7, 1.0) * (white * 0.4)) * (uv * cl_uvStrength);
}
#endif

vec3 cl_lightmapAt(sampler2D lightMap, float sky4, vec3 rgb8) {
    float lo = 0.5 / 16.0, hi = 15.5 / 16.0;
    vec3 sky = texture(lightMap, vec2(lo, clamp(sky4 / 16.0, lo, hi))).xyz;
    vec3 at = clamp(rgb8 / 256.0, vec3(lo), vec3(hi));
    vec3 block = vec3(texture(lightMap, vec2(at.r, lo)).r, texture(lightMap, vec2(at.g, lo)).r, texture(lightMap, vec2(at.b, lo)).r);
    float lightFloor = texture(lightMap, vec2(lo, lo)).r;
    block = max(block - lightFloor * (1.0 - clamp(rgb8 / 240.0, 0.0, 1.0)), vec3(0.0));
    float moonWashoutFactor = mix(1.0, 0.0, colorfullighting_mod_injected_u_NightVibrancy);
    float effectiveSkyBrightness = sky.r * moonWashoutFactor * (sky4 / 16.0);
    float washFactor = max(0.1, 1.0 - effectiveSkyBrightness);
    block = mix(vec3(length(block)), block, washFactor * 0.25 + 0.75);
    return sky + block * (max(0.1, 1.0 - sky.r) * 0.9 + 0.1);
}

vec4 cl_litColor() {
    vec4 col = v_Color;
    vec3 n = cl_v_Normal;
    float nn = dot(n, n);
    n = nn > 0.25 ? n * inversesqrt(nn) : vec3(0.0);
#ifdef CL_BLACKLIGHT
    cl_uvAcc = 0.0;
#if defined(CL_FRAG_ALBEDO)
    vec2 cl_dx = dFdx(v_TexCoord), cl_dy = dFdy(v_TexCoord);
#endif
#endif
    int spots = min(cl_dynFragSpots, cl_dynCount);
    if (spots > 0 && cl_v_Base.a >= 0.0) {
        cl_absAcc = vec3(0.0);
        vec3 spot = max(cl_dynamicLightRange(cl_v_Wrel, n, 0, spots) - cl_v_Abs, vec3(0.0)) * 255.0;
        vec3 base = cl_v_Base.rgb;
        vec3 dark = cl_absAcc * 255.0;
        float darkest = max(dark.r, max(dark.g, dark.b));
        vec3 lit = max(max(base, spot) - dark, vec3(0.0));
        float sky = max(cl_v_Base.a - darkest * (15.0 / 255.0), 0.0);
        if (lit != base || darkest > 0.0) {
            vec3 more = cl_lightmapAt(u_LightTex, sky, lit) - cl_lightmapAt(u_LightTex, cl_v_Base.a, base);
            vec3 delta = darkest > 0.0 ? more : max(more, vec3(0.0));
            col.rgb = max(col.rgb + cl_v_Vert.rgb * delta, vec3(0.0));
        }
    }
#if defined(CL_BLACKLIGHT) && defined(CL_FRAG_ALBEDO)
    if (cl_uvStrength > 0.0) {
        float uv = cl_ultraviolet(n);
        if (uv > 0.002) col.rgb += cl_blacklightGlow(uv, textureGrad(u_BlockTex, v_TexCoord, cl_dx, cl_dy));
    }
#endif
    return col;
}
#endif
