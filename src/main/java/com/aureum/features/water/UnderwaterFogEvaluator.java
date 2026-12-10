package com.aureum.features.water;

public final class UnderwaterFogEvaluator {
    public static final float ADAPTATION_DURATION_SEC = 2.0f;
    public static final float FOG_START_BLOCKS = -4.0f;
    public static final float MIN_FOG_END_BLOCKS = 16.0f;
    public static final float BASE_INITIAL_FOG_END_BLOCKS = 20.0f;
    public static final float MAX_ADAPTED_FOG_END_BLOCKS = 48.0f;
    public static final float DEEP_WATER_MIN_SCALE = 0.55f;
    public static final float RESPIRATION_BONUS_PER_LEVEL = 6.0f;
    public static final float WATER_BREATHING_BONUS = 10.0f;
    public static final float NIGHT_VISION_MULTIPLIER = 1.25f;

    private float adaptation = 0.0f;

    public void reset() {
        adaptation = 0.0f;
    }

    public void resetOnSurface() {
        adaptation = 0.0f;
    }

    public float getAdaptation() {
        return adaptation;
    }

    public float advanceAdaptation(float dtSec) {
        if (!Float.isFinite(dtSec) || dtSec <= 0.0f) {
            return adaptation;
        }
        float clampedDt = Math.min(0.25f, dtSec);
        adaptation = Math.min(1.0f, adaptation + clampedDt / ADAPTATION_DURATION_SEC);
        return adaptation;
    }

    public static float computeFogEnd(
            int renderDistChunks,
            float adaptationFactor,
            int respirationLevel,
            boolean hasWaterBreathing,
            boolean hasNightVision
    ) {
        return computeFogEnd(renderDistChunks, adaptationFactor, 1.0f, respirationLevel, hasWaterBreathing, hasNightVision);
    }

    public static float computeFogEnd(
            int renderDistChunks,
            float adaptationFactor,
            float skyLightFactor,
            int respirationLevel,
            boolean hasWaterBreathing,
            boolean hasNightVision
    ) {
        int clampedRd = Math.max(1, Math.min(64, renderDistChunks));
        float farPlane = clampedRd * 16.0f;
        float clampedAdapt = Float.isFinite(adaptationFactor)
                ? Math.max(0.0f, Math.min(1.0f, adaptationFactor))
                : 0.0f;
        float clampedSky = Float.isFinite(skyLightFactor)
                ? Math.max(0.0f, Math.min(1.0f, skyLightFactor))
                : 0.0f;
        int clampedResp = Math.max(0, Math.min(5, respirationLevel));
        float depthScale = DEEP_WATER_MIN_SCALE + (1.0f - DEEP_WATER_MIN_SCALE) * clampedSky;
        float targetMax = Math.min(farPlane, MAX_ADAPTED_FOG_END_BLOCKS * depthScale);
        float startEnd = Math.min(targetMax, BASE_INITIAL_FOG_END_BLOCKS);
        float end = startEnd + (targetMax - startEnd) * clampedAdapt;
        end += clampedResp * RESPIRATION_BONUS_PER_LEVEL;
        if (hasWaterBreathing) {
            end += WATER_BREATHING_BONUS;
        }
        if (hasNightVision) {
            end *= NIGHT_VISION_MULTIPLIER;
        }
        float ceiling = Math.max(MIN_FOG_END_BLOCKS, Math.min(farPlane, MAX_ADAPTED_FOG_END_BLOCKS * NIGHT_VISION_MULTIPLIER));
        return Math.max(MIN_FOG_END_BLOCKS, Math.min(ceiling, end));
    }

    public static void resolveDeepWaterFogColor(float r, float g, float b, float skyLightFactor, float[] outRgb) {
        if (outRgb == null || outRgb.length < 3) {
            return;
        }
        float safeR = Float.isFinite(r) ? Math.max(0.0f, Math.min(1.0f, r)) : 0.0f;
        float safeG = Float.isFinite(g) ? Math.max(0.0f, Math.min(1.0f, g)) : 0.0f;
        float safeB = Float.isFinite(b) ? Math.max(0.0f, Math.min(1.0f, b)) : 0.0f;
        float sky = Float.isFinite(skyLightFactor) ? Math.max(0.0f, Math.min(1.0f, skyLightFactor)) : 0.0f;

        float floorR = 0.015f + 0.025f * sky;
        float floorG = 0.055f + 0.085f * sky;
        float floorB = 0.140f + 0.180f * sky;

        float outR = Math.max(safeR, floorR);
        float outG = Math.max(safeG, floorG);
        float outB = Math.max(safeB, floorB);
        float minBlue = Math.max(outR + 0.06f, outG + 0.04f);
        if (outB < minBlue) {
            outB = Math.min(1.0f, minBlue);
        }
        outRgb[0] = outR;
        outRgb[1] = outG;
        outRgb[2] = outB;
    }
}
