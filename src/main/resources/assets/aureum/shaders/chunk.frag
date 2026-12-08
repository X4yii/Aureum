#version 430 compatibility

#ifndef SKY_FOG_BLEND_END
#define SKY_FOG_BLEND_END 0.35
#endif

#ifdef EARLY_Z
layout(early_fragment_tests) in;
#endif

in vec2 vTexCoord;
in vec2 vLightCoord;
in vec4 vColor;
in vec3 vRelPos;
#ifndef PACK_FOG_IN_ALPHA
in float vFogFactor;
#endif
#ifdef DYNAMIC_LIGHTS_VERTEX
in vec3 vDynGridPos;
in vec3 vDynWorldRel;
flat in uint vDynMask;

layout(std140, binding = 1) uniform DynamicLightsUBO {
    ivec4 uLightCount;
    vec4 uLightPosRadius[64];
    vec4 uLightColorIntensity[64];
};

uniform sampler3D uDynLightGrid;
uniform int uSmoothLight;
uniform int uHasLightVolume;

float evalFlatTorchLightAt(int i, vec3 voxelCenter) {
    vec4 posRadSq = uLightPosRadius[i];
    vec3 diff = posRadSq.xyz - voxelCenter;
    if (dot(diff, diff) >= posRadSq.w) {
        return 0.0;
    }
    vec4 colInt = uLightColorIntensity[i];
    vec3 ad = abs(diff);
    float effectiveDist = max(0.0, (ad.x + ad.y + ad.z) - 0.5);
    return max(0.0, (colInt.y - effectiveDist) * colInt.x);
}

float evalFlatAnalyticalDynLights(uint mask, vec3 voxelCenter) {
    int count = uLightCount.x;
    if (count <= 0) {
        return 0.0;
    }
    float dynLight = 0.0;
    uint lowMask = mask & 0x7FFFFFFFu;
    while (lowMask != 0u) {
        int i = findLSB(lowMask);
        lowMask &= lowMask - 1u;
        if (i < count) {
            dynLight = max(dynLight, evalFlatTorchLightAt(i, voxelCenter));
        }
    }
    if ((mask & 0x80000000u) != 0u) {
        for (int i = 31; i < count; i++) {
            dynLight = max(dynLight, evalFlatTorchLightAt(i, voxelCenter));
        }
    }
    return min(1.0, dynLight);
}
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
    vec2 lightCoord = vLightCoord;
#ifdef DYNAMIC_LIGHTS_VERTEX
    if (uSmoothLight == 0 && vDynMask != 0u) {
        float flatDyn = 0.0;
        if (uHasLightVolume != 0) {
            ivec3 gridDim = textureSize(uDynLightGrid, 0);
            ivec3 vc = ivec3(floor(vDynGridPos));
            if (all(greaterThanEqual(vc, ivec3(0))) && all(lessThan(vc, gridDim))) {
                flatDyn = texelFetch(uDynLightGrid, vc, 0).r;
            } else {
                flatDyn = evalFlatAnalyticalDynLights(vDynMask, floor(vDynWorldRel) + vec3(0.5));
            }
        } else {
            flatDyn = evalFlatAnalyticalDynLights(vDynMask, floor(vDynWorldRel) + vec3(0.5));
        }
        flatDyn = floor(clamp(flatDyn, 0.0, 1.0) * 15.0 + 0.001) / 15.0;
        float dynU = flatDyn * (15.0 / 16.0) + (0.5 / 16.0);
        lightCoord.x = max(lightCoord.x, dynU);
    }
#endif
    vec3 light = texture(uLightmap, lightCoord).rgb;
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
