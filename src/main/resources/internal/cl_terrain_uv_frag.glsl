// --- Colorful Lighting: blacklight on vanilla terrain & Sable sublevels ---
// Samples the world blacklight field, moving sublevel/ship UV fields, and dynamic UV lights
// per-fragment using the exact same glow curve as Sodium's cl_light_frag.glsl.
#define CL_DYN_MAX 64
uniform int cl_dynCount;
uniform vec4 cl_dynPos[CL_DYN_MAX];
uniform vec4 cl_dynColor[CL_DYN_MAX];
uniform vec4 cl_dynDir[CL_DYN_MAX];
uniform ivec2 cl_dynUvBits;
uniform float cl_uvStrength;
uniform int cl_uvField;
uniform sampler3D cl_uvFieldTex;
uniform vec3 cl_uvFieldOrigin;
uniform float cl_uvFieldSize;
uniform int cl_uvShips;
uniform sampler3D cl_uvShipTex;
uniform mat4 cl_uvShipFromRel[4];

in vec3 cl_v_Wrel;
in vec3 cl_v_Normal;
in vec4 cl_v_Vert;

float cl_terrainUltraviolet(vec3 at) {
    float uv = 0.0;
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
    if (cl_dynUvBits.x != 0 || cl_dynUvBits.y != 0) {
        for (int i = 0; i < cl_dynCount; i++) {
            int uvWord = i < 32 ? cl_dynUvBits.x : cl_dynUvBits.y;
            if (((uvWord >> (i & 31)) & 1) == 0) continue;
            vec4 p = cl_dynPos[i];
            vec3 d = cl_v_Wrel - p.xyz;
            float range = cl_dynColor[i].w;
            float dist2 = dot(d, d);
            if (dist2 > range * range) continue;
            float falloff = floor(p.w / 32.0);
            float level = p.w - falloff * 32.0;
            vec4 dir = cl_dynDir[i];
            float l;
            if (dir.w < 1.0) {
                float dist = sqrt(dist2);
                float cosA = dist > 1.0e-4 ? dot(d, dir.xyz) / dist : 1.0;
                float innerCos = 1.0 - (1.0 - dir.w) * 0.36;
                float cone = cosA <= dir.w ? 0.0 : innerCos <= dir.w ? 1.0 : clamp((cosA - dir.w) / (innerCos - dir.w), 0.0, 1.0);
                if (cone <= 0.0) continue;
                l = level * ((range - dist) / range) * cone;
            } else {
                float stretch = dir.x > 0.0 ? dir.x : 1.0;
                float distVal = falloff > 0.5 ? sqrt(dist2) : (abs(d.x) + abs(d.y) + abs(d.z));
                l = (level * stretch - distVal) / stretch;
            }
            if (l > 0.0) uv = max(uv, min(l, 15.0) / 15.0);
        }
    }
    return clamp(uv, 0.0, 1.0);
}

vec3 cl_terrainUvGlow(vec4 tex) {
    vec3 n = cl_v_Normal;
    float nn = dot(n, n);
    n = nn > 1.0e-4 ? n * inversesqrt(nn) : vec3(0.0);
    float uv = cl_terrainUltraviolet(cl_v_Wrel + n * 0.5);
    if (uv <= 0.002) return vec3(0.0);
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
    return tex.rgb * (vert * (vivid * 1.25 / mx) + vec3(0.55, 0.7, 1.0) * (white * 0.4)) * (uv * cl_uvStrength);
}
// --- end of Colorful Lighting's part ---
