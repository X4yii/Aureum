#version 450 compatibility
#extension GL_ARB_shader_draw_parameters : enable

layout(location = 0) in vec3 aPosRaw;       // uint16 [0..65535] -> [-8, 23.9995] at 1/2048
layout(location = 1) in vec2 aLightNorm;    // uint8 normalized [0..1]
layout(location = 2) in vec4 aColor;        // RGBA8 normalized
layout(location = 3) in vec2 aTexCoord;     // uint16 normalized [0..1]
layout(location = 4) in vec4 aNormalFlags;  // int8 normalized

layout(std430, binding = 0) readonly buffer SectionMetaBuffer {
    ivec4 sectionOrigins[];
};

uniform mat4 uModelViewProj;
uniform ivec3 uCameraBlock;
uniform vec3 uCameraFrac;

out vec2 vTexCoord;
out vec2 vLightCoord;
out vec4 vColor;
out float vFogDistance;

void main() {
    ivec4 meta = sectionOrigins[gl_BaseInstanceARB];
    vec3 localPos = -8.0 + aPosRaw * (1.0 / 2048.0);
    vec3 relPos = vec3(meta.xyz - uCameraBlock) + localPos - uCameraFrac;

    gl_Position = uModelViewProj * vec4(relPos, 1.0);
    vTexCoord = aTexCoord;
    vLightCoord = aLightNorm * (15.0 / 16.0) + (0.5 / 16.0);
    vColor = aColor;
    vFogDistance = max(length(relPos.xz), abs(relPos.y));
}
