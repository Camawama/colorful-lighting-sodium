#include "flywheel:util/quaternion.glsl"
// START colorful lighting
#include "colorful_lighting:colored_light.glsl"
// END colorful lighting

void flw_instanceVertex(in FlwInstance instance) {
    float degrees = instance.offset + flw_renderSeconds * instance.speed;

    vec4 kineticRot = quaternionDegrees(instance.axis, degrees);
    vec3 rotated = rotateByQuaternion(flw_vertexPos.xyz - .5, instance.rotation);

    flw_vertexPos.xyz = rotateByQuaternion(rotated, kineticRot) + instance.pos + .5;
    flw_vertexNormal = rotateByQuaternion(rotateByQuaternion(flw_vertexNormal, instance.rotation), kineticRot);
    flw_vertexColor *= instance.color;
    flw_vertexLight = max(cl_vanillaVertexLight(ivec2(instance.light)), flw_vertexLight); // colorful lighting: packed light
    flw_vertexOverlay = instance.overlay;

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
