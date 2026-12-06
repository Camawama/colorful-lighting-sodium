varying vec3 colorful_lighting_color;
varying vec4 cl_blockLightTint;
uniform float cl_skyWash;
vec3 cl_tint = vec3(1.0);
float cl_blockW = 0.0;
float cl_washW = 0.0;
float cl_colored = 0.0;
float cl_decoded = 0.0;

vec4 colorful_lighting_decodeLight(vec4 cl_raw) {
    cl_decoded = 1.0;
    float cl_x = cl_raw.x;
    float cl_y = cl_raw.y;
    if (cl_x < 0.0) cl_x += 65536.0;
    if (cl_y < 0.0) cl_y += 65536.0;
    if (cl_y < 32768.0) {
        colorful_lighting_color = vec3(1.0);
        cl_tint = vec3(1.0);
        cl_colored = 0.0;
        cl_blockW = 0.0;
        cl_washW = 0.0;
        cl_blockLightTint = vec4(0.0);
        return cl_raw;
    }

    float cl_sky4 = mod(cl_y, 16.0);
    float cl_b = floor(mod(cl_y, 4096.0) * 0.0625);
    float cl_g = floor(cl_x * 0.00390625);
    float cl_r = cl_x - cl_g * 256.0;
    float cl_m = max(cl_r, max(cl_g, cl_b));
    colorful_lighting_color = vec3(cl_r, cl_g, cl_b) / 255.0;

    if (cl_m > 0.5) {
        cl_tint = vec3(cl_r, cl_g, cl_b) / cl_m;
        cl_colored = 1.0;
        cl_washW = max(0.35, 1.0 - cl_skyWash * cl_sky4 * 0.0666667);
        float cl_w = max(cl_m * 0.00392157, 0.002);
        cl_blockLightTint = vec4(mix(vec3(1.0), cl_tint, cl_washW) * cl_w, cl_w);
    } else {
        cl_tint = vec3(1.0);
        cl_colored = 0.0;
        cl_washW = 0.0;
        cl_blockLightTint = vec4(0.0);
    }
    float cl_albedoWash = clamp(1.0 - cl_skyWash * cl_sky4 * 0.0666667, 0.0, 1.0);
    cl_blockW = clamp(cl_m * 0.00392157, 0.0, 1.0) * cl_albedoWash;
    return vec4(cl_m * 0.94117647, cl_sky4 * 16.0, cl_raw.z, cl_raw.w);
}
