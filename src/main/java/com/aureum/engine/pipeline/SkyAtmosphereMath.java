package com.aureum.engine.pipeline;

public final class SkyAtmosphereMath {
    public static final float SKY_FOG_BLEND_END = 0.35f;

    private SkyAtmosphereMath() {
    }

    public static void computeSunDirection(float celestialAngle, float[] out3) {
        double rad = celestialAngle * (Math.PI * 2.0);
        out3[0] = (float) -Math.sin(rad);
        out3[1] = (float) Math.cos(rad);
        out3[2] = 0.0f;
    }

    public static float computeSkyMixWeight(int renderDistanceChunks) {
        float ratio = 0.25f + 0.75f * Math.max(1, renderDistanceChunks) / 32.0f;
        return 1.0f - (float) Math.pow(Math.min(1.0f, ratio), 0.25);
    }

    public static float computeSkyPlaneInvDist(int renderDistanceChunks) {
        float farPlane = Math.max(16.0f, renderDistanceChunks * 16.0f);
        return 16.0f / farPlane;
    }

    public static float evaluateSkyPlaneMix(float dirY, float skyPlaneInvDist) {
        if (!Float.isFinite(dirY) || !Float.isFinite(skyPlaneInvDist) || dirY <= 1e-4f) {
            return 0.0f;
        }
        float mix = 1.0f - Math.max(0.0f, skyPlaneInvDist) / dirY;
        return Math.max(0.0f, Math.min(1.0f, mix));
    }

    public static float evaluateFarSkyBlendWeight(float fogFactor) {
        if (!Float.isFinite(fogFactor) || fogFactor >= SKY_FOG_BLEND_END) {
            return 0.0f;
        }
        if (fogFactor <= 0.0f) {
            return 1.0f;
        }
        float t = fogFactor / SKY_FOG_BLEND_END;
        float smooth = t * t * (3.0f - 2.0f * t);
        return 1.0f - smooth;
    }

    public static float evaluateAnalyticalSunriseAlpha(
            float dirX,
            float dirY,
            float dirZ,
            float sunDirX,
            float sunriseAlpha
    ) {
        if (!Float.isFinite(dirX) || !Float.isFinite(dirY) || !Float.isFinite(dirZ)
                || !Float.isFinite(sunDirX) || !Float.isFinite(sunriseAlpha) || sunriseAlpha <= 0.001f) {
            return 0.0f;
        }
        double a = sunriseAlpha;
        double sunX = sunDirX < 0.0f ? -1.0 : 1.0;
        double num = a * (sunX * dirX) - 3.0 * dirY;
        if (num <= 0.0) {
            return 0.0f;
        }
        double k = Math.hypot(3.0 * dirY, a * (double) dirZ);
        double denom = num + (5.0 / 6.0) * k;
        if (denom <= 0.0) {
            return 0.0f;
        }
        double alpha = (num / denom) * a;
        return (float) Math.max(0.0, Math.min(1.0, alpha));
    }

    public static void computeMoonPhaseUvRect(int moonPhase, float[] out4) {
        if (out4 == null || out4.length < 4) {
            return;
        }
        int phase = Math.floorMod(moonPhase, 8);
        int col = phase & 3;
        int row = (phase >>> 2) & 1;
        out4[0] = col / 4.0f;
        out4[1] = row / 2.0f;
        out4[2] = (col + 1) / 4.0f;
        out4[3] = (row + 1) / 2.0f;
    }

    public static float computeCelestialAlpha(
            float rainStrength,
            float caveFogFactor,
            boolean customFogEnabled,
            boolean skyFogEnabled,
            boolean customColormapApplied,
            boolean hasCustomSkyRenderer
    ) {
        if (!customFogEnabled || !skyFogEnabled || customColormapApplied || hasCustomSkyRenderer) {
            return 0.0f;
        }
        if (!Float.isFinite(caveFogFactor) || caveFogFactor >= 0.85f) {
            return 0.0f;
        }
        float safeRain = Float.isFinite(rainStrength) ? Math.max(0.0f, Math.min(1.0f, rainStrength)) : 0.0f;
        float safeCave = Math.max(0.0f, Math.min(1.0f, caveFogFactor));
        return (1.0f - safeRain) * (1.0f - safeCave);
    }
}
