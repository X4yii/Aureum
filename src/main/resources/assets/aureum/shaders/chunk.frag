#version 430 compatibility

#ifndef ALPHA_CUTOUT
layout(early_fragment_tests) in;
#endif

in vec2 vTexCoord;
in vec2 vLightCoord;
in vec4 vColor;
#ifndef PACK_FOG_IN_ALPHA
in float vFogFactor;
#endif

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
#ifdef PACK_FOG_IN_ALPHA
    vec3 rgb = mix(uFogColor.rgb, tex.rgb * vColor.rgb * light, vColor.a);
    fragColor = vec4(rgb, 1.0);
#else
    vec3 rgb = mix(uFogColor.rgb, tex.rgb * vColor.rgb * light, vFogFactor);
    fragColor = vec4(rgb, tex.a * vColor.a);
#endif
}
