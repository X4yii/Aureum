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
uniform vec4 uFogColor;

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
    color.rgb = mix(uFogColor.rgb, color.rgb, vFogFactor);

    fragColor = color;
}
