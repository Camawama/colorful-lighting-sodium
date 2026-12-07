#version 150 core

// Colorful Lighting replacement for Distant Horizons' terrain vertex shader (DH 3.1.2 to 3.4.0).
// Same inputs, same clip-space output; instead of baking the lightmap colour per vertex it forwards
// the raw sky/block light and albedo so the fragment shader can recolour block light per fragment.

in uvec4 vPosition; // xyz: block pos local to the buffer, w: meta (low byte lights, bits 8-13 micro offset)
in vec4 color;      // albedo
// DH 3.2 only (attribute array disabled under 3.1.2, where these bytes are unused padding):
// y = face normal index, zw = block texture tile id (little endian)
in uvec4 irisData;
// DH 3.4 only (attribute arrays enabled only for its 24-byte vertex format, uClHasOffsetData = 1):
// xyz = offset inside the block in 256ths, w = flags (1: model UVs and signed positions, 2: flat model);
// xy = model texture position in 255ths, zw = packed normal (unused here)
in uvec4 offsetData;
in uvec4 uvNormal;

out vec3 vertexWorldPos;   // camera-relative world position
out float vertexYPos;      // absolute world Y
out vec4 vertexAlbedo;
out vec2 vertexLightCoord; // lightmap coords: x = high nibble (block light), y = low nibble (sky light)
out vec3 vBlockPos;        // buffer-local position, fract() repeats per block (DH 3.2 texture UVs)
flat out uint vNormalIndex;
flat out uint vTextureTileId;
out vec2 vModelUv;         // DH 3.4 block models: the quad's own texture position
flat out uint vUsesModelUv;

uniform mat4 uCombinedMatrix; // dhProjection * dhModelView
uniform vec3 uModelOffset;    // buffer min corner minus exact camera position
uniform float uWorldYOffset;
uniform float uMircoOffset;
uniform int uClHasOffsetData; // DH 3.4's POS_META_COLOR_MATERIAL_NORMAL_TEXTURE_OFFSET format is bound

// DH 3.4: the fraction of their distance flat models are pulled toward the camera (no z-fighting with the block behind)
const float FLAT_MODEL_PULL = 0.001;

void main()
{
    // DH 3.4's block models and sloped water: a sub-block offset per vertex, model positions signed
    vec3 position = vec3(vPosition.xyz);
    vModelUv = vec2(0.0);
    vUsesModelUv = 0u;
    if (uClHasOffsetData != 0)
    {
        position += vec3(offsetData.xyz) / 256.0;
        if ((offsetData.w & 1u) != 0u)
        {
            position -= vec3(greaterThan(vPosition.xyz, uvec3(32767u))) * 65536.0;
        }
        vModelUv = vec2(uvNormal.xy) / 255.0;
        vUsesModelUv = offsetData.w & 1u;
    }

    vertexWorldPos = position + uModelOffset;
    vertexYPos = position.y + uWorldYOffset;

    uint meta = vPosition.a;

    // micro offset, identical to DH: 2 bits per axis, 0b01 positive, 0b11 negative (y unused)
    uint mirco = (meta & 0xFF00u) >> 8u;
    float mx = (mirco & 1u) != 0u ? uMircoOffset : 0.0;
    mx = (mirco & 2u) != 0u ? -mx : mx;
    float mz = (mirco & 16u) != 0u ? uMircoOffset : 0.0;
    mz = (mirco & 32u) != 0u ? -mz : mz;
    vertexWorldPos.x += mx;
    vertexWorldPos.z += mz;

    // Same decode as DH's standard.vert. Note DH's names are swapped: the high nibble it calls
    // "skyLight" is actually block light (the lightmap's u axis), the low nibble is sky light.
    uint lights = meta & 0xFFu;
    float highNibble = (float(lights / 16u) + 0.5) / 16.0;
    float lowNibble = (mod(float(lights), 16.0) + 0.5) / 16.0;
    vertexLightCoord = vec2(highNibble, lowNibble);

    vertexAlbedo = color;

    vBlockPos = position;
    vNormalIndex = irisData.y;
    vTextureTileId = irisData.z | (irisData.w << 8u);

    // DH pulls flat models toward the camera; only the drawn position here, so the colour lookup stays on the block
    vec3 drawnPos = vertexWorldPos;
    if (uClHasOffsetData != 0 && (offsetData.w & 2u) != 0u)
    {
        drawnPos *= 1.0 - FLAT_MODEL_PULL;
    }

    gl_Position = uCombinedMatrix * vec4(drawnPos, 1.0);
}
