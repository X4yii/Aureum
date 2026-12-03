#version 430 compatibility

#ifndef ALPHA_CUTOUT
layout(early_fragment_tests) in;
#endif

in vec2 vTexCoord;
in vec2 vLightCoord;
in vec4 vColor;
in vec3 vRelPos;
#ifndef PACK_FOG_IN_ALPHA
in float vFogFactor;
#endif

uniform sampler2D uBlockAtlas;
uniform sampler2D uLightmap;
#ifdef ALPHA_CUTOUT
uniform float uAlphaCutoff;
#endif
uniform vec4 uFogColor;
uniform int uSkyFogEnabled;
uniform vec3 uSkyColor;
uniform vec4 uSunriseColor;
uniform vec3 uSunDir;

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
    float fogFac = vColor.a;
#else
    float fogFac = vFogFactor;
#endif
    vec3 fogCol = uFogColor.rgb;
    if (uSkyFogEnabled != 0 && fogFac < 0.999) {
        float lenSq = dot(vRelPos, vRelPos);
        if (lenSq > 1e-6) {
            vec3 dir = vRelPos * inversesqrt(lenSq);
            float horizonMix = smoothstep(0.0, 0.35, max(0.0, dir.y));
            fogCol = mix(fogCol, uSkyColor, horizonMix);
            if (uSunriseColor.a > 0.001) {
                float sunDot = max(0.0, dot(dir, uSunDir));
                float horizonBand = 1.0 - smoothstep(0.0, 0.45, abs(dir.y));
                float sunriseFactor = sunDot * sunDot * sunDot * horizonBand * uSunriseColor.a;
                fogCol = mix(fogCol, uSunriseColor.rgb, clamp(sunriseFactor, 0.0, 1.0));
            }
        }
    }
    vec3 rgb = mix(fogCol, tex.rgb * vColor.rgb * light, fogFac);
#ifdef PACK_FOG_IN_ALPHA
    fragColor = vec4(rgb, 1.0);
#else
    fragColor = vec4(rgb, tex.a * vColor.a);
#endif
}
