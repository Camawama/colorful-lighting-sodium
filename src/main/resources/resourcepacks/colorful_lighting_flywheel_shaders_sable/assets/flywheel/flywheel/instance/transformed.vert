#include "colorful_lighting:colored_light.glsl"

void flw_instanceVertex(in FlwInstance i) {
    flw_vertexPos = i.pose * flw_vertexPos;
    flw_vertexNormal = mat3(transpose(inverse(i.pose))) * flw_vertexNormal;
    flw_vertexColor *= i.color;
    flw_vertexOverlay = i.overlay;
    // Some drivers have a bug where uint over float division is invalid, so use an explicit cast.
    flw_vertexLight = max(cl_vanillaVertexLight(ivec2(i.light)), flw_vertexLight); // colorful lighting: packed light

    // START colorful lighting
    #ifdef FLW_EMBEDDED
    if (cl_lightingSceneId != 0u) {
        v_lightColor.data = vertexLightColor(cl_lightingSceneId, ivec2(i.light), (cl_lightingSceneMatrix * flw_vertexPos).xyz);
    } else {
        v_lightColor.data = vertexLightColor(0u, ivec2(i.light), (modelMatrix * flw_vertexPos).xyz + vec3(flw_renderOrigin));
    }
    #else
    v_lightColor.data = vertexLightColor(0u, ivec2(i.light), flw_vertexPos.xyz + vec3(flw_renderOrigin));
    #endif
    // END colorful lighting
}
