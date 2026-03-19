#version 450 compatibility

in vec2 vTexCoord;
in vec2 vLightCoord;
in vec4 vColor;
in float vFogDistance;

uniform sampler2D uBlockAtlas;
uniform sampler2D uLightmap;
#ifdef ALPHA_CUTOUT
uniform float uAlphaCutoff;
#endif
uniform int uFogMode; // 0 = off, 1 = linear, 2 = exp, 3 = exp2
uniform vec4 uFogColor;
uniform float uFogStart;
uniform float uFogEnd;
uniform float uFogDensity;

out vec4 fragColor;

void main() {
    vec4 tex = texture(uBlockAtlas, vTexCoord);
#ifdef ALPHA_CUTOUT
    if (tex.a < uAlphaCutoff) {
        discard;
    }
#endif

    vec3 light = texture(uLightmap, vLightCoord).rgb;
    vec4 color = vec4(tex.rgb * vColor.rgb * light, tex.a * vColor.a);

    if (uFogMode == 1 && uFogEnd > uFogStart) {
        float fogFactor = clamp((uFogEnd - vFogDistance) / (uFogEnd - uFogStart), 0.0, 1.0);
        color.rgb = mix(uFogColor.rgb, color.rgb, fogFactor);
    } else if (uFogMode == 2) {
        float fogFactor = clamp(exp(-uFogDensity * vFogDistance), 0.0, 1.0);
        color.rgb = mix(uFogColor.rgb, color.rgb, fogFactor);
    } else if (uFogMode == 3) {
        float d = uFogDensity * vFogDistance;
        float fogFactor = clamp(exp(-(d * d)), 0.0, 1.0);
        color.rgb = mix(uFogColor.rgb, color.rgb, fogFactor);
    }

    fragColor = color;
}
