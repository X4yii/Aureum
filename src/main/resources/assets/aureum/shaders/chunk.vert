#version 430 compatibility

layout(location = 0) in vec3 aPosRaw;
layout(location = 1) in vec2 aLightNorm;
layout(location = 2) in vec4 aColor;
layout(location = 3) in vec2 aTexCoord;
layout(location = 4) in vec4 aNormalFlags;
layout(location = 5) in ivec4 aSectionOrigin;

#ifdef DYNAMIC_LIGHTS_VERTEX
layout(std140, binding = 1) uniform DynamicLightsUBO {
    ivec4 uLightCount;
    vec4 uLightPosRadius[64];
    vec4 uLightColorIntensity[64];
};

uniform sampler3D uDynLightGrid;
uniform usampler3D uOpacityGrid;
uniform ivec3 uLightGridRelOrigin;
uniform int uSmoothLight;
uniform int uHasLightVolume;

float evalTorchLightAt(int i, vec3 worldRelBlock) {
    vec4 posRadSq = uLightPosRadius[i];
    vec3 diff = posRadSq.xyz - worldRelBlock;
    if (dot(diff, diff) >= posRadSq.w) {
        return 0.0;
    }
    vec4 colInt = uLightColorIntensity[i];
    vec3 ad = abs(diff);
    float effectiveDist = max(0.0, (ad.x + ad.y + ad.z) - 0.5);
    return max(0.0, (colInt.y - effectiveDist) * colInt.x);
}

float evalAnalyticalDynLights(uint mask, vec3 worldRelBlock) {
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
            dynLight = max(dynLight, evalTorchLightAt(i, worldRelBlock));
        }
    }
    if ((mask & 0x80000000u) != 0u) {
        for (int i = 31; i < count; i++) {
            dynLight = max(dynLight, evalTorchLightAt(i, worldRelBlock));
        }
    }
    return min(1.0, dynLight);
}

float sampleGrid4Tap(vec3 p, vec3 n, ivec3 gridDim) {
    vec3 absN = abs(n);
    vec3 t1;
    vec3 t2;
    if (absN.y >= absN.x && absN.y >= absN.z) {
        t1 = vec3(0.25, 0.0, 0.0);
        t2 = vec3(0.0, 0.0, 0.25);
    } else if (absN.x >= absN.z) {
        t1 = vec3(0.0, 0.25, 0.0);
        t2 = vec3(0.0, 0.0, 0.25);
    } else {
        t1 = vec3(0.25, 0.0, 0.0);
        t2 = vec3(0.0, 0.25, 0.0);
    }

    float sum = 0.0;
    float cnt = 0.0;
    ivec3 maxIdx = gridDim - 1;
    for (int s1 = -1; s1 <= 1; s1 += 2) {
        for (int s2 = -1; s2 <= 1; s2 += 2) {
            ivec3 vc = clamp(ivec3(floor(p + float(s1) * t1 + float(s2) * t2)), ivec3(0), maxIdx);
            uint op = texelFetch(uOpacityGrid, vc, 0).r;
            if (op < 15u) {
                sum += texelFetch(uDynLightGrid, vc, 0).r;
                cnt += 1.0;
            }
        }
    }
    if (cnt > 0.0) {
        return sum / cnt;
    }
    ivec3 fallbackVc = clamp(ivec3(floor(p)), ivec3(0), maxIdx);
    return texelFetch(uDynLightGrid, fallbackVc, 0).r;
}

float sampleNonOpaqueTrilinear(vec3 p, ivec3 gridDim) {
    vec3 sp = p - vec3(0.5);
    ivec3 base = ivec3(floor(sp));
    vec3 f = clamp(sp - vec3(base), 0.0, 1.0);
    ivec3 maxIdx = gridDim - 1;
    float sum = 0.0;
    float weightSum = 0.0;
    for (int dz = 0; dz <= 1; dz++) {
        float wz = dz == 0 ? (1.0 - f.z) : f.z;
        for (int dy = 0; dy <= 1; dy++) {
            float wyz = wz * (dy == 0 ? (1.0 - f.y) : f.y);
            for (int dx = 0; dx <= 1; dx++) {
                float w = wyz * (dx == 0 ? (1.0 - f.x) : f.x);
                ivec3 vc = clamp(base + ivec3(dx, dy, dz), ivec3(0), maxIdx);
                if (texelFetch(uOpacityGrid, vc, 0).r < 15u) {
                    sum += texelFetch(uDynLightGrid, vc, 0).r * w;
                    weightSum += w;
                }
            }
        }
    }
    if (weightSum > 1e-4) {
        return sum / weightSum;
    }
    ivec3 fallbackVc = clamp(ivec3(floor(p)), ivec3(0), maxIdx);
    return texelFetch(uDynLightGrid, fallbackVc, 0).r;
}

float evalVolumeDynLight(uint mask, vec3 worldRelBlock, vec3 normalFlagsXYZ, float diffuseFlag) {
    if (uLightCount.x <= 0) {
        return 0.0;
    }
    ivec3 gridDim = textureSize(uDynLightGrid, 0);
    vec3 gridCoord = worldRelBlock - vec3(uLightGridRelOrigin);
    if (all(greaterThanEqual(gridCoord, vec3(0.5))) && all(lessThan(gridCoord, vec3(gridDim) - 0.5))) {
        float val;
        if (diffuseFlag >= 0.5) {
            float nLenSq = dot(normalFlagsXYZ, normalFlagsXYZ);
            vec3 surfNormal = nLenSq > 1e-4 ? normalFlagsXYZ * inversesqrt(nLenSq) : vec3(0.0, 1.0, 0.0);
            vec3 samplePos = gridCoord + surfNormal * 0.5;
            val = sampleGrid4Tap(samplePos, surfNormal, gridDim);
        } else {
            val = sampleNonOpaqueTrilinear(gridCoord + vec3(0.0, 0.25, 0.0), gridDim);
        }
        return clamp(val, 0.0, 1.0);
    }
    return evalAnalyticalDynLights(mask, worldRelBlock);
}
#endif

uniform mat4 uModelViewProj;
uniform ivec3 uCameraBlock;
uniform vec3 uCameraFrac;
uniform int uFogMode;
uniform float uFogScale;
uniform float uFogBias;
uniform float uFogDensity;
uniform int uCustomFogEnabled;

out vec2 vTexCoord;
out vec2 vLightCoord;
out vec4 vColor;
out vec3 vRelPos;
#ifdef DYNAMIC_LIGHTS_VERTEX
out vec3 vDynGridPos;
out vec3 vDynWorldRel;
flat out uint vDynMask;
#endif
#ifndef PACK_FOG_IN_ALPHA
out float vFogFactor;
#endif

void main() {
    ivec4 meta = aSectionOrigin;
    vec3 localPos = -8.0 + aPosRaw * (1.0 / 2048.0);
    vec3 worldRelBlock = vec3(meta.xyz - uCameraBlock) + localPos;
    vec3 relPos = worldRelBlock - uCameraFrac;

    gl_Position = uModelViewProj * vec4(relPos, 1.0);
    if (aNormalFlags.w < -0.5) {
        gl_Position.z -= 2.5e-5 * abs(gl_Position.w);
    }
    vTexCoord = aTexCoord;
    vRelPos = relPos;

    float blockLight = aLightNorm.x;
#ifdef DYNAMIC_LIGHTS_VERTEX
    vDynGridPos = vec3(0.0);
    vDynWorldRel = vec3(0.0);
    vDynMask = 0u;
    uint mask = uint(meta.w);
    if (mask != 0u) {
        if (uSmoothLight == 0) {
            vec3 faceOffset;
            if (aNormalFlags.w >= 0.5) {
                float nLenSq = dot(aNormalFlags.xyz, aNormalFlags.xyz);
                vec3 surfNormal = nLenSq > 1e-4 ? aNormalFlags.xyz * inversesqrt(nLenSq) : vec3(0.0, 1.0, 0.0);
                faceOffset = surfNormal * 0.5;
            } else {
                faceOffset = vec3(0.0, 0.25, 0.0);
            }
            vDynGridPos = (worldRelBlock - vec3(uLightGridRelOrigin)) + faceOffset;
            vDynWorldRel = worldRelBlock + faceOffset;
            vDynMask = mask;
        } else if (blockLight < 0.999) {
            if (uHasLightVolume != 0) {
                blockLight = max(blockLight, evalVolumeDynLight(mask, worldRelBlock, aNormalFlags.xyz, aNormalFlags.w));
            } else {
                blockLight = max(blockLight, evalAnalyticalDynLights(mask, worldRelBlock));
            }
        }
    }
#endif

    vLightCoord = vec2(blockLight, aLightNorm.y) * (15.0 / 16.0) + (0.5 / 16.0);

    float fogFactor = 1.0;
    if (uFogMode == 1) {
        float fogDist = length(relPos);
        float t = clamp(fogDist * uFogScale + uFogBias, 0.0, 1.0);
        if (uCustomFogEnabled != 0) {
            if (uFogDensity > 0.0 && abs(uFogDensity - 1.0) > 1e-4) {
                t = pow(t, 1.0 / max(0.05, uFogDensity));
            }
            fogFactor = 1.0 - smoothstep(0.0, 1.0, t);
        } else {
            fogFactor = 1.0 - t;
        }
    } else if (uFogMode == 2) {
        float fogDist = max(length(relPos.xz), abs(relPos.y));
        fogFactor = clamp(exp(-uFogDensity * fogDist), 0.0, 1.0);
    } else if (uFogMode == 3) {
        float fogDist = max(length(relPos.xz), abs(relPos.y));
        float d = uFogDensity * fogDist;
        fogFactor = clamp(exp(-(d * d)), 0.0, 1.0);
    }
#ifdef PACK_FOG_IN_ALPHA
    vColor = vec4(aColor.rgb, fogFactor);
#else
    vColor = aColor;
    vFogFactor = fogFactor;
#endif
}
