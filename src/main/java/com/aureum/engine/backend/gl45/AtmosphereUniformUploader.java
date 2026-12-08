package com.aureum.engine.backend.gl45;

import com.aureum.engine.pipeline.FogStateController;
import org.lwjgl.opengl.GL20;

public final class AtmosphereUniformUploader {
    private int uFogMode = -1;
    private int uFogStart = -1;
    private int uFogEnd = -1;
    private int uFogScale = -1;
    private int uFogBias = -1;
    private int uFogDensity = -1;
    private int uCustomFogEnabled = -1;
    private int uFogColor = -1;
    private int uSkyFogEnabled = -1;
    private int uSkyColor = -1;
    private int uSkyPlaneInvDist = -1;
    private int uSunriseColor = -1;
    private int uSunDir = -1;
    private int uCelestialAlpha = -1;
    private int uMoonUvRect = -1;

    private int cachedFogMode = -1;
    private float cachedFogR = Float.NaN;
    private float cachedFogG = Float.NaN;
    private float cachedFogB = Float.NaN;
    private float cachedFogStart = Float.NaN;
    private float cachedFogEnd = Float.NaN;
    private float cachedFogDensity = Float.NaN;
    private int cachedCustomFogEnabled = -1;
    private int cachedSkyFogEnabled = -1;
    private float cachedSkyR = Float.NaN;
    private float cachedSkyG = Float.NaN;
    private float cachedSkyB = Float.NaN;
    private float cachedSkyPlaneInvDist = Float.NaN;
    private float cachedSunriseR = Float.NaN;
    private float cachedSunriseG = Float.NaN;
    private float cachedSunriseB = Float.NaN;
    private float cachedSunriseA = Float.NaN;
    private float cachedSunDirX = Float.NaN;
    private float cachedSunDirY = Float.NaN;
    private float cachedSunDirZ = Float.NaN;
    private float cachedCelestialAlpha = Float.NaN;
    private float cachedMoonUMin = Float.NaN;
    private float cachedMoonVMin = Float.NaN;
    private float cachedMoonUMax = Float.NaN;
    private float cachedMoonVMax = Float.NaN;

    public static float computeFogScale(float fogStart, float fogEnd) {
        if (!Float.isFinite(fogStart) || !Float.isFinite(fogEnd) || fogEnd <= fogStart) {
            return 0.0f;
        }
        float diff = fogEnd - fogStart;
        return Float.isFinite(diff) && diff > 0.0f ? (1.0f / diff) : 0.0f;
    }

    public static float computeFogBias(float fogStart, float fogEnd) {
        float scale = computeFogScale(fogStart, fogEnd);
        if (scale == 0.0f) {
            return 1.0f;
        }
        float bias = -fogStart * scale;
        return Float.isFinite(bias) ? bias : 1.0f;
    }

    public void queryLocations(int programId) {
        uFogMode = GL20.glGetUniformLocation(programId, "uFogMode");
        uFogStart = GL20.glGetUniformLocation(programId, "uFogStart");
        uFogEnd = GL20.glGetUniformLocation(programId, "uFogEnd");
        uFogScale = GL20.glGetUniformLocation(programId, "uFogScale");
        uFogBias = GL20.glGetUniformLocation(programId, "uFogBias");
        uFogDensity = GL20.glGetUniformLocation(programId, "uFogDensity");
        uCustomFogEnabled = GL20.glGetUniformLocation(programId, "uCustomFogEnabled");
        uFogColor = GL20.glGetUniformLocation(programId, "uFogColor");
        uSkyFogEnabled = GL20.glGetUniformLocation(programId, "uSkyFogEnabled");
        uSkyColor = GL20.glGetUniformLocation(programId, "uSkyColor");
        uSkyPlaneInvDist = GL20.glGetUniformLocation(programId, "uSkyPlaneInvDist");
        uSunriseColor = GL20.glGetUniformLocation(programId, "uSunriseColor");
        uSunDir = GL20.glGetUniformLocation(programId, "uSunDir");
        uCelestialAlpha = GL20.glGetUniformLocation(programId, "uCelestialAlpha");
        uMoonUvRect = GL20.glGetUniformLocation(programId, "uMoonUvRect");
        resetCache();
    }

    public void resetCache() {
        cachedFogMode = -1;
        cachedFogR = Float.NaN;
        cachedFogG = Float.NaN;
        cachedFogB = Float.NaN;
        cachedFogStart = Float.NaN;
        cachedFogEnd = Float.NaN;
        cachedFogDensity = Float.NaN;
        cachedCustomFogEnabled = -1;
        cachedSkyFogEnabled = -1;
        cachedSkyR = Float.NaN;
        cachedSkyG = Float.NaN;
        cachedSkyB = Float.NaN;
        cachedSkyPlaneInvDist = Float.NaN;
        cachedSunriseR = Float.NaN;
        cachedSunriseG = Float.NaN;
        cachedSunriseB = Float.NaN;
        cachedSunriseA = Float.NaN;
        cachedSunDirX = Float.NaN;
        cachedSunDirY = Float.NaN;
        cachedSunDirZ = Float.NaN;
        cachedCelestialAlpha = Float.NaN;
        cachedMoonUMin = Float.NaN;
        cachedMoonVMin = Float.NaN;
        cachedMoonUMax = Float.NaN;
        cachedMoonVMax = Float.NaN;
    }

    public void upload(FogStateController fog) {
        if (fog == null) {
            return;
        }
        upload(
                fog.getActiveMode(),
                fog.getActiveR(), fog.getActiveG(), fog.getActiveB(),
                fog.getActiveStart(), fog.getActiveEnd(), fog.getActiveDensity(),
                fog.isActiveCustomFogEnabled(),
                fog.isActiveSkyFogEnabled(),
                fog.getActiveSkyR(), fog.getActiveSkyG(), fog.getActiveSkyB(),
                fog.getActiveSkyPlaneInvDist(),
                fog.getActiveSunriseR(), fog.getActiveSunriseG(), fog.getActiveSunriseB(), fog.getActiveSunriseA(),
                fog.getActiveSunDirX(), fog.getActiveSunDirY(), fog.getActiveSunDirZ(),
                fog.getActiveCelestialAlpha(),
                fog.getActiveMoonUMin(), fog.getActiveMoonVMin(), fog.getActiveMoonUMax(), fog.getActiveMoonVMax()
        );
    }

    public void upload(
            int fogMode,
            float fogR, float fogG, float fogB,
            float fogStart, float fogEnd, float fogDensity,
            boolean customFogEnabled,
            boolean skyFogEnabled,
            float skyR, float skyG, float skyB,
            float skyPlaneInvDist,
            float sunriseR, float sunriseG, float sunriseB, float sunriseA,
            float sunDirX, float sunDirY, float sunDirZ,
            float celestialAlpha,
            float moonUMin, float moonVMin, float moonUMax, float moonVMax
    ) {
        if (fogMode != cachedFogMode || fogR != cachedFogR || fogG != cachedFogG || fogB != cachedFogB
                || fogStart != cachedFogStart || fogEnd != cachedFogEnd || fogDensity != cachedFogDensity) {
            if (uFogMode >= 0) {
                GL20.glUniform1i(uFogMode, fogMode);
            }
            if (uFogColor >= 0) {
                GL20.glUniform4f(uFogColor, fogR, fogG, fogB, 1.0f);
            }
            if (uFogStart >= 0) {
                GL20.glUniform1f(uFogStart, fogStart);
            }
            if (uFogEnd >= 0) {
                GL20.glUniform1f(uFogEnd, fogEnd);
            }
            if (uFogScale >= 0 || uFogBias >= 0) {
                float fogScale = computeFogScale(fogStart, fogEnd);
                float fogBias = computeFogBias(fogStart, fogEnd);
                if (uFogScale >= 0) {
                    GL20.glUniform1f(uFogScale, fogScale);
                }
                if (uFogBias >= 0) {
                    GL20.glUniform1f(uFogBias, fogBias);
                }
            }
            if (uFogDensity >= 0) {
                GL20.glUniform1f(uFogDensity, fogDensity);
            }
            cachedFogMode = fogMode;
            cachedFogR = fogR;
            cachedFogG = fogG;
            cachedFogB = fogB;
            cachedFogStart = fogStart;
            cachedFogEnd = fogEnd;
            cachedFogDensity = fogDensity;
        }
        int customFogInt = customFogEnabled ? 1 : 0;
        if (uCustomFogEnabled >= 0 && customFogInt != cachedCustomFogEnabled) {
            GL20.glUniform1i(uCustomFogEnabled, customFogInt);
            cachedCustomFogEnabled = customFogInt;
        }
        int skyEnabledInt = skyFogEnabled ? 1 : 0;
        if (uSkyFogEnabled >= 0 && (skyEnabledInt != cachedSkyFogEnabled
                || (skyFogEnabled && (skyR != cachedSkyR || skyG != cachedSkyG || skyB != cachedSkyB
                || skyPlaneInvDist != cachedSkyPlaneInvDist
                || sunriseR != cachedSunriseR || sunriseG != cachedSunriseG || sunriseB != cachedSunriseB || sunriseA != cachedSunriseA
                || sunDirX != cachedSunDirX || sunDirY != cachedSunDirY || sunDirZ != cachedSunDirZ
                || celestialAlpha != cachedCelestialAlpha
                || moonUMin != cachedMoonUMin || moonVMin != cachedMoonVMin
                || moonUMax != cachedMoonUMax || moonVMax != cachedMoonVMax)))) {
            GL20.glUniform1i(uSkyFogEnabled, skyEnabledInt);
            if (skyFogEnabled) {
                if (uSkyColor >= 0) {
                    GL20.glUniform3f(uSkyColor, skyR, skyG, skyB);
                }
                if (uSkyPlaneInvDist >= 0) {
                    GL20.glUniform1f(uSkyPlaneInvDist, skyPlaneInvDist);
                }
                if (uSunriseColor >= 0) {
                    GL20.glUniform4f(uSunriseColor, sunriseR, sunriseG, sunriseB, sunriseA);
                }
                if (uSunDir >= 0) {
                    GL20.glUniform3f(uSunDir, sunDirX, sunDirY, sunDirZ);
                }
                if (uCelestialAlpha >= 0) {
                    GL20.glUniform1f(uCelestialAlpha, celestialAlpha);
                }
                if (uMoonUvRect >= 0) {
                    GL20.glUniform4f(uMoonUvRect, moonUMin, moonVMin, moonUMax, moonVMax);
                }
                cachedSkyR = skyR;
                cachedSkyG = skyG;
                cachedSkyB = skyB;
                cachedSkyPlaneInvDist = skyPlaneInvDist;
                cachedSunriseR = sunriseR;
                cachedSunriseG = sunriseG;
                cachedSunriseB = sunriseB;
                cachedSunriseA = sunriseA;
                cachedSunDirX = sunDirX;
                cachedSunDirY = sunDirY;
                cachedSunDirZ = sunDirZ;
                cachedCelestialAlpha = celestialAlpha;
                cachedMoonUMin = moonUMin;
                cachedMoonVMin = moonVMin;
                cachedMoonUMax = moonUMax;
                cachedMoonVMax = moonVMax;
            } else if (uCelestialAlpha >= 0 && cachedCelestialAlpha != 0.0f) {
                GL20.glUniform1f(uCelestialAlpha, 0.0f);
                cachedCelestialAlpha = 0.0f;
            }
            cachedSkyFogEnabled = skyEnabledInt;
        }
    }
}
