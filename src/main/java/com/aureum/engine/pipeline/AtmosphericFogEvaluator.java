package com.aureum.engine.pipeline;

import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumSkyBlock;

final class AtmosphericFogEvaluator {
    private float smoothCaveFogFactor = 0.0f;
    private int lastFogBlockX = Integer.MIN_VALUE;
    private int lastFogBlockY = Integer.MIN_VALUE;
    private int lastFogBlockZ = Integer.MIN_VALUE;
    private float cachedRainStrength = -1.0f;
    private boolean cachedSnowBiome = false;
    private boolean cachedCanPrecipitate = false;
    private float cachedTargetCave = 0.0f;

    void reset() {
        smoothCaveFogFactor = 0.0f;
        lastFogBlockX = Integer.MIN_VALUE;
        lastFogBlockY = Integer.MIN_VALUE;
        lastFogBlockZ = Integer.MIN_VALUE;
        cachedRainStrength = -1.0f;
        cachedSnowBiome = false;
        cachedCanPrecipitate = false;
        cachedTargetCave = 0.0f;
    }

    void resetDynamic(float rainStrength) {
        smoothCaveFogFactor = 0.0f;
        lastFogBlockX = Integer.MIN_VALUE;
        lastFogBlockY = Integer.MIN_VALUE;
        lastFogBlockZ = Integer.MIN_VALUE;
        cachedRainStrength = Float.isFinite(rainStrength) ? Math.max(0.0f, Math.min(1.0f, rainStrength)) : 0.0f;
        cachedTargetCave = 0.0f;
    }

    float getSmoothCaveFogFactor() {
        return smoothCaveFogFactor;
    }

    void evaluate(
            WorldClient world,
            BlockPos.MutableBlockPos samplePos,
            int camX,
            int camY,
            int camZ,
            int mode,
            float rain,
            float dtSec,
            FogStateController.MutableFogParams params
    ) {
        float safeRain = Float.isFinite(rain) ? Math.max(0.0f, Math.min(1.0f, rain)) : 0.0f;
        float safeDt = (Float.isFinite(dtSec) && dtSec > 0.0f) ? dtSec : 0.0f;

        samplePos.setPos(camX, camY, camZ);
        if (!world.provider.hasSkyLight()) {
            params.density *= 1.15f;
        }

        if (safeRain > 0.01f && world.provider.hasSkyLight()) {
            if (camX != lastFogBlockX || camY != lastFogBlockY || camZ != lastFogBlockZ || cachedRainStrength <= 0.01f) {
                var biome = world.getBiome(samplePos);
                boolean canPrecipitate = biome != null && (biome.getEnableSnow() || biome.canRain());
                if (canPrecipitate) {
                    var biomeProvider = world.getBiomeProvider();
                    float baseTemp = biome.getTemperature(samplePos);
                    float adjustedTemp = biomeProvider != null
                            ? biomeProvider.getTemperatureAtHeight(baseTemp, camY)
                            : baseTemp;
                    cachedSnowBiome = adjustedTemp < 0.15f;
                    cachedCanPrecipitate = true;
                } else {
                    cachedSnowBiome = false;
                    cachedCanPrecipitate = false;
                }
            }
            if (cachedCanPrecipitate) {
                boolean snowBiome = cachedSnowBiome;
                float endScale = snowBiome ? (1.0f - 0.30f * safeRain) : (1.0f - 0.22f * safeRain);
                float startScale = snowBiome ? (1.0f - 0.38f * safeRain) : (1.0f - 0.30f * safeRain);
                if (mode == 1) {
                    params.end = Math.max(8.0f, params.end * endScale);
                    params.start = Math.max(0.0f, Math.min(params.end - 4.0f, params.start * startScale));
                    params.density *= (1.0f + 0.12f * safeRain);
                } else {
                    params.density *= (1.0f + 0.25f * safeRain);
                }
            }
        }
        cachedRainStrength = safeRain;

        if (camX != lastFogBlockX || camY != lastFogBlockY || camZ != lastFogBlockZ) {
            lastFogBlockX = camX;
            lastFogBlockY = camY;
            lastFogBlockZ = camZ;
            float targetCave = 0.0f;
            if (world.provider.hasSkyLight()) {
                int skyLight = world.getLightFor(EnumSkyBlock.SKY, samplePos);
                if (skyLight <= 2) {
                    int surfaceY = world.getHeight(camX, camZ);
                    int overheadDepth = surfaceY - camY;
                    int seaLevel = world.getSeaLevel();
                    if ((overheadDepth >= 12 && camY < surfaceY - 10) || (camY < seaLevel - 8 && overheadDepth >= 6)) {
                        targetCave = Math.min(1.0f, Math.max(0.0f, (overheadDepth - 8) / 16.0f));
                    }
                }
            }
            cachedTargetCave = targetCave;
        }
        if (safeDt > 0.0f) {
            float alpha = 1.0f - (float) Math.exp(-3.0 * safeDt);
            smoothCaveFogFactor = Math.max(0.0f, Math.min(1.0f, smoothCaveFogFactor + (cachedTargetCave - smoothCaveFogFactor) * alpha));
        }
        if (smoothCaveFogFactor > 0.01f && mode == 1) {
            params.end = Math.max(16.0f, params.end * (1.0f - 0.55f * smoothCaveFogFactor));
            params.start = Math.max(0.0f, Math.min(params.end - 4.0f, params.start * (1.0f - 0.65f * smoothCaveFogFactor)));
            params.density *= (1.0f + 0.35f * smoothCaveFogFactor);
            float dimTint = 1.0f - 0.22f * smoothCaveFogFactor;
            params.r *= dimTint;
            params.g *= dimTint;
            params.b *= dimTint;
        }
    }
}
