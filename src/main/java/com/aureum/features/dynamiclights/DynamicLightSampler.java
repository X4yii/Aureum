package com.aureum.features.dynamiclights;

import net.minecraft.entity.Entity;

public final class DynamicLightSampler {
    private DynamicLightSampler() {
    }

    public static double computeSelfLightAnchorY(double baseY, float eyeHeight, float height) {
        double safeEye = Double.isFinite(eyeHeight) ? eyeHeight : 1.62;
        double safeHeight = Double.isFinite(height) && height > 0.0f ? height : 1.8;
        double maxAnchor = Math.max(0.25, safeHeight - 0.25);
        double offset = Math.max(0.25, Math.min(maxAnchor, safeEye * 0.72));
        return baseY + offset;
    }

    public static double computeEntitySampleYOffset(float eyeHeight, float height) {
        double safeHeight = Double.isFinite(height) && height > 0.0f ? height : 0.5;
        double safeEye = Double.isFinite(eyeHeight) && eyeHeight > 0.0f ? eyeHeight : safeHeight * 0.8;
        double maxOffset = Math.max(0.12, safeEye * 0.75);
        return Math.max(0.12, Math.min(maxOffset, safeHeight * 0.5));
    }

    public static double computeEntitySampleYOffset(Entity entity) {
        if (entity == null) {
            return 0.25;
        }
        return computeEntitySampleYOffset(entity.getEyeHeight(), entity.height);
    }

    public static float evalContinuousLight(
            double[] posX,
            double[] posY,
            double[] posZ,
            float[] lightLevel,
            int activeCount,
            double x,
            double y,
            double z,
            OpacityVolumeGrid opacityGrid
    ) {
        if (activeCount <= 0 || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            return 0.0f;
        }
        float maxLight = 0.0f;
        for (int i = 0; i < activeCount; i++) {
            double adx = Math.abs(posX[i] - x);
            double ady = Math.abs(posY[i] - y);
            double adz = Math.abs(posZ[i] - z);
            float effectiveDist = Math.max(0.0f, (float) (adx + ady + adz) - 0.5f);
            float contrib = lightLevel[i] - effectiveDist;
            if (contrib > maxLight) {
                maxLight = contrib;
            }
        }
        return Math.max(0.0f, Math.min(15.0f, maxLight));
    }

    public static int combineLightmapCoord(int baseCombined, int dynCoord) {
        if (dynCoord <= 0) {
            return baseCombined;
        }
        int clampedDyn = Math.min(240, dynCoord);
        int blockCoord = baseCombined & 0xFFFF;
        if (clampedDyn > blockCoord) {
            return (baseCombined & 0xFFFF0000) | clampedDyn;
        }
        return baseCombined;
    }
}
