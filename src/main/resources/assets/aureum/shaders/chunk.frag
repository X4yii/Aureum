#version 430 compatibility

#ifndef SKY_FOG_BLEND_END
#define SKY_FOG_BLEND_END 0.35
#endif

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
uniform sampler2D uSunTex;
uniform sampler2D uMoonTex;
#ifdef ALPHA_CUTOUT
uniform float uAlphaCutoff;
#endif
uniform vec4 uFogColor;
uniform int uSkyFogEnabled;
uniform vec3 uSkyColor;
uniform float uSkyPlaneInvDist;
uniform vec4 uSunriseColor;
uniform vec3 uSunDir;
uniform float uCelestialAlpha;
uniform vec4 uMoonUvRect;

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
    if (uSkyFogEnabled != 0 && fogFac < SKY_FOG_BLEND_END) {
        float lenSq = dot(vRelPos, vRelPos);
        if (lenSq > 1e-6) {
            vec3 dir = vRelPos * inversesqrt(lenSq);
            vec3 skyCol = fogCol;
            if (dir.y > 1e-4) {
                float horizonMix = clamp(1.0 - uSkyPlaneInvDist / dir.y, 0.0, 1.0);
                skyCol = mix(skyCol, uSkyColor, horizonMix);
            }
            if (uSunriseColor.a > 0.001) {
                float sunX = uSunDir.x < 0.0 ? -1.0 : 1.0;
                float num = uSunriseColor.a * (sunX * dir.x) - 3.0 * dir.y;
                if (num > 0.0) {
                    float k = length(vec2(3.0 * dir.y, uSunriseColor.a * dir.z));
                    float invU = num / (num + 0.8333333 * k);
                    skyCol = mix(skyCol, uSunriseColor.rgb, clamp(invU * uSunriseColor.a, 0.0, 1.0));
                }
            }
            skyCol = clamp(skyCol + evalCelestialPngSky(dir, uSunDir, uCelestialAlpha, uMoonUvRect, uSunTex, uMoonTex), 0.0, 1.0);
            float skyBlend = 1.0 - smoothstep(0.0, SKY_FOG_BLEND_END, fogFac);
            fogCol = mix(fogCol, skyCol, skyBlend);
        }
    }
    vec3 rgb = mix(fogCol, tex.rgb * vColor.rgb * light, fogFac);
#ifdef PACK_FOG_IN_ALPHA
    fragColor = vec4(rgb, 1.0);
#else
    fragColor = vec4(rgb, tex.a * vColor.a);
#endif
}
