// Colorful Lighting include for Sodium 0.6+ / 0.8+ terrain shaders (vertex & fragment shared).
uniform float colorfullighting_mod_injected_u_NightVibrancy;
uniform float u_ColoredLightingEnabled;

#ifdef CL_DYNAMIC_LIGHTS
uniform mat3 cl_dynInvView;

#define CL_DYN_MAX 64
uniform int cl_dynCount;
uniform vec4 cl_dynPos[CL_DYN_MAX];
uniform vec4 cl_dynColor[CL_DYN_MAX];
uniform vec4 cl_dynDir[CL_DYN_MAX];

uniform int cl_dynSlabs;
uniform vec4 cl_dynSlab[CL_DYN_MAX];
uniform sampler3D cl_dynSlabTex0;
uniform sampler3D cl_dynSlabTex1;
uniform sampler3D cl_dynSlabTex2;
uniform vec3 cl_dynSlabSize;
uniform vec3 cl_dynSlabCount;
uniform vec4 cl_dynShipAxes[24];
uniform vec4 cl_dynSlabWorld[CL_DYN_MAX];
uniform int cl_dynFragSpots;

#ifdef CL_BLACKLIGHT
uniform ivec2 cl_dynUvBits;
uniform float cl_uvStrength;
float cl_uvAcc = 0.0;
#endif

uniform ivec2 cl_dynAbsBits;
vec3 cl_absAcc = vec3(0.0);

uniform float cl_onShip;
vec3 cl_absDyn = vec3(0.0);
float cl_absSky = 0.0;

uniform int cl_darkField;
uniform sampler3D cl_darkFieldTex;
uniform vec3 cl_darkFieldOrigin;
uniform float cl_darkFieldSize;

vec3 cl_darkness(vec3 at) {
    vec3 tc = (at - cl_darkFieldOrigin) / cl_darkFieldSize;
    if (any(lessThanEqual(tc, vec3(0.0))) || any(greaterThanEqual(tc, vec3(1.0)))) return vec3(0.0);
    vec4 f = textureLod(cl_darkFieldTex, tc, 0.0);
    return f.a > 0.02 ? clamp(f.rgb / f.a * (15.0 / 14.0), vec3(0.0), vec3(1.0)) : vec3(0.0);
}

vec3 cl_dynVisibility(vec4 s, vec3 at, float remaining) {
    int cls = int(s.w / 1000.0);
    float slot = s.w - float(cls) * 1000.0;
    int ship = int(slot / 100.0) - 1;
    slot -= float(ship + 1) * 100.0;
    float size = cls == 0 ? cl_dynSlabSize.x : cls == 1 ? cl_dynSlabSize.y : cl_dynSlabSize.z;
    float count = cls == 0 ? cl_dynSlabCount.x : cls == 1 ? cl_dynSlabCount.y : cl_dynSlabCount.z;
    vec3 off = at - s.xyz;
    if (ship >= 0) off = vec3(dot(cl_dynShipAxes[ship * 3].xyz, off), dot(cl_dynShipAxes[ship * 3 + 1].xyz, off), dot(cl_dynShipAxes[ship * 3 + 2].xyz, off));
    vec3 local = clamp(off, vec3(0.5), vec3(size - 0.5));
    vec3 tc = vec3(local.xy / size, (slot * size + local.z) / (size * count));
    vec4 v = cls == 0 ? texture(cl_dynSlabTex0, tc) : cls == 1 ? texture(cl_dynSlabTex1, tc) : texture(cl_dynSlabTex2, tc);
    float detour = v.a * (size - 1.0) * 0.5;
    return v.rgb * clamp(1.0 - detour / max(remaining, 1.0e-3), 0.0, 1.0);
}

vec3 cl_dynamicLightRange(vec3 wrel, vec3 normal, int from, int to) {
    vec3 acc = vec3(0.0);
    vec3 at = wrel + normal * 0.5;
    for (int i = from; i < to; i++) {
        vec4 p = cl_dynPos[i];
        vec3 d = wrel - p.xyz;
        vec4 c = cl_dynColor[i];
        float range = c.w;
        float dist2 = dot(d, d);
        if (dist2 > range * range) continue;
        float falloff = floor(p.w / 32.0);
        float level = p.w - falloff * 32.0;
        vec4 dir = cl_dynDir[i];
        int absWord = i < 32 ? cl_dynAbsBits.x : cl_dynAbsBits.y;
        bool absorbs = ((absWord >> (i & 31)) & 1) != 0;
        bool offShips = dir.w >= 1.0 && dir.y > 1.5;
        if (dir.w >= 1.0 && dir.y > 0.5 && !offShips && cl_onShip < 0.5) continue;
        if (offShips && cl_onShip > 0.5 && !absorbs) continue;
        float l, remaining;
        if (dir.w < 1.0) {
            float dist = sqrt(dist2);
            float cosA = dist > 1.0e-4 ? dot(d, dir.xyz) / dist : 1.0;
            float innerCos = 1.0 - (1.0 - dir.w) * 0.36;
            float cone = cosA <= dir.w ? 0.0 : innerCos <= dir.w ? 1.0 : clamp((cosA - dir.w) / (innerCos - dir.w), 0.0, 1.0);
            if (cone <= 0.0) continue;
            remaining = range - dist;
            l = level * (remaining / range) * cone;
        } else {
            float stretch = dir.x > 0.0 ? dir.x : 1.0;
            float distVal = falloff > 0.5 ? sqrt(dist2) : (abs(d.x) + abs(d.y) + abs(d.z));
            remaining = level * stretch - distVal;
            l = remaining / stretch;
        }
        if (l <= 0.0) continue;
        vec3 light = c.rgb * (min(l, 15.0) / 15.0);
        vec4 s = cl_dynSlab[i];
        if (cl_dynSlabs > 0 && s.w >= 0.0) light *= cl_dynVisibility(s, at, remaining);
        vec4 sw = cl_dynSlabWorld[i];
        if (cl_dynSlabs > 0 && sw.w >= 0.0) light *= cl_dynVisibility(sw, at, remaining);
        if (absorbs) {
            if (offShips && cl_onShip > 0.5) {
                cl_absDyn = max(cl_absDyn, light);
            } else {
                cl_absAcc = max(cl_absAcc, light);
                if (dir.w < 1.0 || dir.z < 0.5) cl_absSky = max(cl_absSky, max(light.r, max(light.g, light.b)));
            }
            continue;
        }
#ifdef CL_BLACKLIGHT
        int uvWord = i < 32 ? cl_dynUvBits.x : cl_dynUvBits.y;
        if (((uvWord >> (i & 31)) & 1) != 0) {
            cl_uvAcc = max(cl_uvAcc, max(light.r, max(light.g, light.b)) / max(max(c.r, max(c.g, c.b)), 1.0e-3));
        }
#endif
        acc = max(acc, light);
    }
    return acc;
}
#endif

#ifdef CL_VERTEX_SHADER
vec4 _cl_sample_vanilla(sampler2D lightMap, ivec2 uv) {
    return texture(lightMap, clamp(vec2(uv) / 256.0, vec2(0.5 / 16.0), vec2(15.5 / 16.0)));
}

vec4 _cl_sample_colored_common(sampler2D lightMap, uint sl4, uint red8, uint green8, uint blue8) {
    vec3 sky = _cl_sample_vanilla(lightMap, ivec2(0, int(sl4) << 4)).xyz;
    vec3 block = vec3(
        _cl_sample_vanilla(lightMap, ivec2(int(red8), 0)).r,
        _cl_sample_vanilla(lightMap, ivec2(int(green8), 0)).r,
        _cl_sample_vanilla(lightMap, ivec2(int(blue8), 0)).r
    );
    float lightFloor = _cl_sample_vanilla(lightMap, ivec2(0, 0)).r;
    block = max(block - lightFloor * (1.0 - clamp(vec3(float(red8), float(green8), float(blue8)) / 240.0, 0.0, 1.0)), vec3(0.0));

    float moonWashoutFactor = mix(1.0, 0.0, colorfullighting_mod_injected_u_NightVibrancy);
    float skyExposure = float(sl4) / 16.0;
    float effectiveSkyBrightness = sky.r * moonWashoutFactor * skyExposure;
    float washFactor = max(0.1, 1.0 - effectiveSkyBrightness);

    block = mix(vec3(length(block)), block, washFactor * 0.25 + 0.75);

    return vec4(sky + block * (max(0.1, 1.0 - sky.r) * 0.9 + 0.1), 1.0);
}

#ifdef CL_DYNAMIC_LIGHTS
// Face index packed in a_LightAndData[2] bits 4..6: 0 = unknown, 1..6 = Direction 3D value + 1
vec3 cl_facingNormal(uint faceCode) {
    if (faceCode == 0u || faceCode > 6u) return vec3(0.0);
    uint f = faceCode - 1u;
    if (f == 0u) return vec3(0.0, -1.0, 0.0);
    if (f == 1u) return vec3(0.0, 1.0, 0.0);
    if (f == 2u) return vec3(0.0, 0.0, -1.0);
    if (f == 3u) return vec3(0.0, 0.0, 1.0);
    if (f == 4u) return vec3(-1.0, 0.0, 0.0);
    return vec3(1.0, 0.0, 0.0);
}

vec4 cl_baseLight = vec4(0.0, 0.0, 0.0, -1.0);
vec3 cl_faceNormal = vec3(0.0);
vec3 cl_vertAbs = vec3(0.0);
#endif

// Decodes Colorful Lighting's zero-stride 20-bit vertex packing:
//   a_Position.x bit 31        : 1 = colored light format, 0 = stock Sodium vanilla vertex
//   a_LightAndData.x/.y (16b)  : r5 (0..4), g5 (5..9), b5[1:0] (10..11), sky4 (12..15)
//   a_Position.y bits 30..31   : b5[3:2]
//   a_Position.x bit 30        : b5[4]
//   a_LightAndData[2] bits 4..6: face normal code (0 = unknown, 1..6 = Direction + 1)
vec4 _cl_sample_lightmap(sampler2D lightMap, vec2 vanillaUv, vec3 wrel, mat3 toWorld) {
    bool isColored = (a_Position.x >> 31u) != 0u;

    vec3 dyn = vec3(0.0);
#ifdef CL_DYNAMIC_LIGHTS
    {
        uint faceCode = isColored ? ((a_LightAndData[2] >> 4u) & 7u) : 0u;
        vec3 n = cl_facingNormal(faceCode);
        if (dot(n, n) > 0.5) n = normalize(toWorld * n);
        cl_faceNormal = n;
        if (cl_dynCount > 0) {
            dyn = cl_dynamicLightRange(wrel, n, cl_dynFragSpots, cl_dynCount);
            if (cl_darkField > 0) cl_absDyn = max(cl_absDyn, cl_darkness(wrel + n * 0.5));
            dyn = max(dyn - cl_absDyn, vec3(0.0)) * 255.0;
            cl_vertAbs = max(cl_absAcc, cl_absDyn);
        }
    }
#endif
    uvec3 dyn8 = uvec3(clamp(dyn, 0.0, 255.0));
    uvec3 abs8 = uvec3(0u);
    uint absSky = 0u;
#ifdef CL_DYNAMIC_LIGHTS
    abs8 = uvec3(clamp(cl_absAcc * 255.0, 0.0, 255.0));
    absSky = uint(cl_absSky * 15.0 + 0.5);
#endif

    if (isColored) {
        uint l16 = a_LightAndData.x | (a_LightAndData.y << 8u);
        uint r5 = l16 & 31u;
        uint g5 = (l16 >> 5u) & 31u;
        uint b5 = ((l16 >> 10u) & 3u)
                | (((a_Position.y >> 30u) & 3u) << 2u)
                | (((a_Position.x >> 30u) & 1u) << 4u);
        uint skyLight4 = (l16 >> 12u) & 15u;

        // Expand 5-bit (0..31) -> 8-bit (0..255)
        uint red8 = (r5 << 3u) | (r5 >> 2u);
        uint green8 = (g5 << 3u) | (g5 >> 2u);
        uint blue8 = (b5 << 3u) | (b5 >> 2u);

        if (u_ColoredLightingEnabled < 0.5) {
            uint block8 = max(max(red8, green8), blue8);
            return _cl_sample_vanilla(lightMap, ivec2(int(block8), int(skyLight4) << 4));
        }

        uvec3 lit8 = max(uvec3(red8, green8, blue8), dyn8);
        lit8 -= min(lit8, abs8);
        skyLight4 -= min(skyLight4, absSky);
#ifdef CL_DYNAMIC_LIGHTS
        cl_baseLight = vec4(vec3(lit8), float(skyLight4));
#endif
        return _cl_sample_colored_common(lightMap, skyLight4, lit8.r, lit8.g, lit8.b);
    }

    // Stock Sodium vanilla vertex
    uint block8 = a_LightAndData.x;
    uint sky4 = a_LightAndData.y >> 4u;
    uvec3 lit8 = max(uvec3(block8), dyn8);
    lit8 -= min(lit8, abs8);
    sky4 -= min(sky4, absSky);
#ifdef CL_DYNAMIC_LIGHTS
    cl_baseLight = vec4(vec3(lit8), float(sky4));
#endif
    if (max(max(dyn8.r, dyn8.g), dyn8.b) > 0u || max(max(abs8.r, abs8.g), abs8.b) > 0u) {
        return _cl_sample_colored_common(lightMap, sky4, lit8.r, lit8.g, lit8.b);
    }
    return texture(lightMap, vanillaUv);
}
#endif
