#include "flywheel:internal/material.glsl"
#include "flywheel:internal/api_impl.glsl"
#include "flywheel:internal/uniforms/uniforms.glsl"

out vec4 flw_vertexPos;
out vec4 flw_vertexColor;
out vec2 flw_vertexTexCoord;
flat out ivec2 flw_vertexOverlay;
out vec2 flw_vertexLight;
out vec3 flw_vertexNormal;

out float flw_distance;

// START colorful lighting
#include "colorful_lighting:colored_light_types.glsl"

out VertexLightData {
    ColoredLightFloatData data;
} v_lightColor;

#ifdef FLW_EMBEDDED
// Contraption/sublevel matrices and Sable lighting scene ID, populated at the top of _flw_main
// (common.vert) so instance vertex shaders can sample colored light in either world or sublevel space.
mat4 modelMatrix;
uint cl_lightingSceneId;
mat4 cl_lightingSceneMatrix;
#endif
// END colorful lighting

FlwMaterial flw_material;

uint flw_vertexId;
