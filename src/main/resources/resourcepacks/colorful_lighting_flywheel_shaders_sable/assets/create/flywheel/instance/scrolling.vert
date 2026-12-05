#include "flywheel:util/quaternion.glsl"
#include "flywheel:util/matrix.glsl"
// START colorful lighting
#include "colorful_lighting:colored_light.glsl"
// END colorful lighting

void flw_instanceVertex(in FlwInstance instance) {
    flw_vertexPos = vec4(rotateByQuaternion(flw_vertexPos.xyz - .5, instance.rotation) + instance.pos + .5, 1.);

    flw_vertexNormal = rotateByQuaternion(flw_vertexNormal, instance.rotation);

    vec2 scroll = fract(instance.speed * flw_renderTicks + instance.offset) * instance.scale;

    flw_vertexTexCoord = flw_vertexTexCoord + instance.diff + scroll;
    flw_vertexOverlay = instance.overlay;
    flw_vertexLight = max(cl_vanillaVertexLight(ivec2(instance.light)), flw_vertexLight); // colorful lighting: packed light

    // START colorful lighting
    #ifdef FLW_EMBEDDED
    if (cl_lightingSceneId != 0u) {
        v_lightColor.data = vertexLightColor(cl_lightingSceneId, ivec2(instance.light), (cl_lightingSceneMatrix * flw_vertexPos).xyz);
    } else {
        v_lightColor.data = vertexLightColor(0u, ivec2(instance.light), (modelMatrix * flw_vertexPos).xyz + vec3(flw_renderOrigin));
    }
    #else
    v_lightColor.data = vertexLightColor(0u, ivec2(instance.light), flw_vertexPos.xyz + vec3(flw_renderOrigin));
    #endif
    // END colorful lighting
}
