#version 430 compatibility

#ifndef ALPHA_CUTOUT
layout(early_fragment_tests) in;
#endif

in vec2 vTexCoord;
in vec2 vLightCoord;
in vec4 vColor;
in float vFogFactor;

uniform sampler2D uBlockAtlas;
uniform sampler2D uLightmap;
#ifdef ALPHA_CUTOUT
uniform float uAlphaCutoff;
#endif
uniform int uForceOpaqueAlpha;
uniform vec4 uFogColor;

out vec4 fragColor;

void main() {
    vec4 tex = texture(uBlockAtlas, vTexCoord);
    float alpha = tex.a * vColor.a;
#ifdef ALPHA_CUTOUT
    if (alpha < uAlphaCutoff) {
        discard;
    }
#endif

    vec3 light = texture(uLightmap, vLightCoord).rgb;
    vec3 rgb = mix(uFogColor.rgb, tex.rgb * vColor.rgb * light, vFogFactor);
    fragColor = vec4(rgb, uForceOpaqueAlpha != 0 ? 1.0 : alpha);
}
