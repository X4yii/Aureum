#version 430 compatibility

layout(location = 0) in vec3 aRelPos;
layout(location = 1) in float aScale;
layout(location = 2) in vec4 aUvRect;
layout(location = 3) in vec4 aColor;
layout(location = 4) in vec2 aLight;
layout(location = 5) in float aAngle;

layout(std140, binding = 1) uniform DynamicLightsUBO {
    ivec4 uLightCount;
    vec4 uLightPosRadius[64];
    vec4 uLightColorIntensity[64];
};

uniform mat4 uModelViewProj;
uniform vec3 uCamRight;
uniform vec3 uCamUp;
uniform vec3 uCameraFrac;
uniform int uHasDynLights;
uniform sampler3D uDynLightGrid;
uniform usampler3D uOpacityGrid;
uniform ivec3 uLightGridRelOrigin;
uniform vec3 uParticleToCamBlock;
uniform int uSmoothLight;
uniform int uFogMode;
uniform float uFogStart;
uniform float uFogEnd;
uniform float uFogDensity;
uniform int uCustomFogEnabled;

out vec2 vTexCoord;
out vec2 vLightCoord;
out vec4 vColor;
out vec3 vRelPos;
out float vFogFactor;

float sampleParticleGridNonOpaque(vec3 p, ivec3 gridDim) {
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

float evalParticleDynLight(vec3 relPos) {
    int count = uLightCount.x;
    if (count <= 0) {
        return 0.0;
    }
    ivec3 gridDim = textureSize(uDynLightGrid, 0);
    vec3 worldRelBlock = relPos + uCameraFrac;
    vec3 gridCoord = worldRelBlock - vec3(uLightGridRelOrigin);
    if (all(greaterThanEqual(gridCoord, vec3(0.5))) && all(lessThan(gridCoord, vec3(gridDim) - 0.5))) {
        float val = sampleParticleGridNonOpaque(gridCoord, gridDim);
        if (uSmoothLight == 0) {
            val = floor(val * 15.0 + 0.001) / 15.0;
        }
        return clamp(val, 0.0, 1.0);
    }
    float dynLight = 0.0;
    vec3 camRelPos = relPos - uParticleToCamBlock;
    for (int i = 0; i < count; i++) {
        vec4 posRadSq = uLightPosRadius[i];
        vec3 diff = posRadSq.xyz - camRelPos;
        if (dot(diff, diff) >= posRadSq.w) {
            continue;
        }
        vec4 colInt = uLightColorIntensity[i];
        vec3 ad = abs(diff);
        float effectiveDist = max(0.0, (ad.x + ad.y + ad.z) - 0.5);
        dynLight = max(dynLight, (colInt.y - effectiveDist) * colInt.x);
    }
    dynLight = min(1.0, dynLight);
    if (uSmoothLight == 0) {
        dynLight = floor(dynLight * 15.0 + 0.001) / 15.0;
    }
    return dynLight;
}

void main() {
    int vid = gl_VertexID & 3;
    float sx = (vid >= 2) ? 1.0 : -1.0;
    float sy = (vid == 1 || vid == 2) ? 1.0 : -1.0;

    float size = 0.1 * aScale;
    vec3 offset;
    if (abs(aAngle) < 0.0001) {
        offset = (uCamRight * sx + uCamUp * sy) * size;
    } else {
        float rad = aAngle * 3.14159265;
        float c = cos(rad);
        float s = sin(rad);
        float rx = sx * c - sy * s;
        float ry = sx * s + sy * c;
        offset = (uCamRight * rx + uCamUp * ry) * size;
    }

    vec3 pos = aRelPos + offset;
    gl_Position = uModelViewProj * vec4(pos, 1.0);
    vRelPos = pos;

    float u = (vid >= 2) ? aUvRect.x : aUvRect.z;
    float v = (vid == 1 || vid == 2) ? aUvRect.y : aUvRect.w;
    vTexCoord = vec2(u, v);
    float blockLight = aLight.x;
    if (uHasDynLights != 0 && blockLight < 0.999) {
        blockLight = max(blockLight, evalParticleDynLight(aRelPos));
    }
    vLightCoord = vec2(blockLight, aLight.y) * (15.0 / 16.0) + (0.5 / 16.0);
    vColor = aColor;

    float fogFactor = 1.0;
    if (uFogMode == 1) {
        if (uFogEnd <= uFogStart) {
            fogFactor = 0.0;
        } else {
            float fogDist = length(pos);
            float t = clamp((fogDist - uFogStart) / (uFogEnd - uFogStart), 0.0, 1.0);
            if (uCustomFogEnabled != 0) {
                if (uFogDensity > 0.0 && abs(uFogDensity - 1.0) > 1e-4) {
                    t = pow(t, 1.0 / max(0.05, uFogDensity));
                }
                fogFactor = 1.0 - smoothstep(0.0, 1.0, t);
            } else {
                fogFactor = 1.0 - t;
            }
        }
    } else if (uFogMode == 2) {
        float fogDist = max(length(pos.xz), abs(pos.y));
        fogFactor = clamp(exp(-uFogDensity * fogDist), 0.0, 1.0);
    } else if (uFogMode == 3) {
        float fogDist = max(length(pos.xz), abs(pos.y));
        float d = uFogDensity * fogDist;
        fogFactor = clamp(exp(-(d * d)), 0.0, 1.0);
    }
    vFogFactor = fogFactor;
}
