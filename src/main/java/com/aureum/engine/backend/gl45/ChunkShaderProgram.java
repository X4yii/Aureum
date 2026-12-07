package com.aureum.engine.backend.gl45;

import com.aureum.AureumMod;
import com.aureum.config.EngineConfig;
import com.aureum.engine.pipeline.FogStateController;
import com.aureum.features.dynamiclights.GpuLightVolume;
import com.aureum.features.dynamiclights.UniformLightBuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL31;

import java.util.Arrays;

public final class ChunkShaderProgram {
    private ProgramVariant solidFastVariant;
    private ProgramVariant cutoutFastVariant;
    private ProgramVariant translucentFastVariant;
    private ProgramVariant solidLitVariant;
    private ProgramVariant cutoutLitVariant;
    private ProgramVariant translucentLitVariant;

    private boolean lastHasLightVolume = true;
    private boolean customFogEnabled = false;
    private boolean skyFogEnabled = false;
    private float skyR, skyG, skyB;
    private float skyPlaneInvDist = 0.0f;
    private float sunriseR, sunriseG, sunriseB, sunriseA;
    private float sunDirX, sunDirY = 1.0f, sunDirZ;
    private float celestialAlpha = 0.0f;
    private float moonUMin = 0.0f, moonVMin = 0.0f, moonUMax = 0.0f, moonVMax = 0.0f;

    public void setCustomFogEnabled(boolean enabled) {
        this.customFogEnabled = enabled;
    }

    public void setSkyFogState(
            boolean enabled,
            float skyR, float skyG, float skyB,
            float skyPlaneInvDist,
            float sunriseR, float sunriseG, float sunriseB, float sunriseA,
            float sunDirX, float sunDirY, float sunDirZ
    ) {
        this.skyFogEnabled = enabled;
        this.skyR = skyR;
        this.skyG = skyG;
        this.skyB = skyB;
        this.skyPlaneInvDist = skyPlaneInvDist;
        this.sunriseR = sunriseR;
        this.sunriseG = sunriseG;
        this.sunriseB = sunriseB;
        this.sunriseA = sunriseA;
        this.sunDirX = sunDirX;
        this.sunDirY = sunDirY;
        this.sunDirZ = sunDirZ;
    }

    public void setCelestialFogState(
            float celestialAlpha,
            float moonUMin, float moonVMin, float moonUMax, float moonVMax
    ) {
        this.celestialAlpha = celestialAlpha;
        this.moonUMin = moonUMin;
        this.moonVMin = moonVMin;
        this.moonUMax = moonUMax;
        this.moonVMax = moonVMax;
    }

    public boolean shouldBindCelestialTextures() {
        return skyFogEnabled && celestialAlpha > 0.001f;
    }

    public void initialize() {
        initialize(AureumMod.getConfig().dynamicLightMode, lastHasLightVolume);
    }

    public void initialize(EngineConfig.DynamicLightMode lightMode) {
        initialize(lightMode, lastHasLightVolume);
    }

    public void initialize(EngineConfig.DynamicLightMode lightMode, boolean hasLightVolume) {
        this.lastHasLightVolume = hasLightVolume;
        String baseVertSrc = GlShaderUtils.loadResource("/assets/aureum/shaders/chunk.vert");
        String baseFragSrc = GlShaderUtils.loadResource("/assets/aureum/shaders/chunk.frag");

        String packedVertSrc = GlShaderUtils.injectDefines(baseVertSrc, "#define PACK_FOG_IN_ALPHA");
        String solidFragSrc = GlShaderUtils.injectSkyFogDefines(baseFragSrc, FogStateController.SKY_FOG_BLEND_END, "#define PACK_FOG_IN_ALPHA");
        String cutoutFragSrc = GlShaderUtils.injectSkyFogDefines(baseFragSrc, FogStateController.SKY_FOG_BLEND_END, "#define PACK_FOG_IN_ALPHA\n#define ALPHA_CUTOUT");
        String translucentFragSrc = GlShaderUtils.injectSkyFogDefines(baseFragSrc, FogStateController.SKY_FOG_BLEND_END, null);

        ProgramVariant nextSolidFast = null;
        ProgramVariant nextCutoutFast = null;
        ProgramVariant nextTranslucentFast = null;
        ProgramVariant nextSolidLit = null;
        ProgramVariant nextCutoutLit = null;
        ProgramVariant nextTranslucentLit = null;
        try {
            nextSolidFast = linkVariant(packedVertSrc, solidFragSrc, false, hasLightVolume);
            nextCutoutFast = linkVariant(packedVertSrc, cutoutFragSrc, true, hasLightVolume);
            nextTranslucentFast = linkVariant(baseVertSrc, translucentFragSrc, false, hasLightVolume);

            EngineConfig.DynamicLightMode effectiveMode = lightMode != null ? lightMode : EngineConfig.DynamicLightMode.FAST;
            if (effectiveMode == EngineConfig.DynamicLightMode.OFF) {
                nextSolidLit = nextSolidFast;
                nextCutoutLit = nextCutoutFast;
                nextTranslucentLit = nextTranslucentFast;
            } else {
                String packedLitVertSrc = GlShaderUtils.injectDefines(baseVertSrc, "#define PACK_FOG_IN_ALPHA\n#define DYNAMIC_LIGHTS_VERTEX");
                String translucentLitVertSrc = GlShaderUtils.injectDefines(baseVertSrc, "#define DYNAMIC_LIGHTS_VERTEX");
                nextSolidLit = linkVariant(packedLitVertSrc, solidFragSrc, false, hasLightVolume);
                nextCutoutLit = linkVariant(packedLitVertSrc, cutoutFragSrc, true, hasLightVolume);
                nextTranslucentLit = linkVariant(translucentLitVertSrc, translucentFragSrc, false, hasLightVolume);
            }
        } catch (RuntimeException e) {
            deleteVariants(nextSolidFast, nextCutoutFast, nextTranslucentFast, nextSolidLit, nextCutoutLit, nextTranslucentLit);
            throw e;
        }

        ProgramVariant oldSolidFast = this.solidFastVariant;
        ProgramVariant oldCutoutFast = this.cutoutFastVariant;
        ProgramVariant oldTranslucentFast = this.translucentFastVariant;
        ProgramVariant oldSolidLit = this.solidLitVariant;
        ProgramVariant oldCutoutLit = this.cutoutLitVariant;
        ProgramVariant oldTranslucentLit = this.translucentLitVariant;
        this.solidFastVariant = nextSolidFast;
        this.cutoutFastVariant = nextCutoutFast;
        this.translucentFastVariant = nextTranslucentFast;
        this.solidLitVariant = nextSolidLit;
        this.cutoutLitVariant = nextCutoutLit;
        this.translucentLitVariant = nextTranslucentLit;
        deleteVariants(oldSolidFast, oldCutoutFast, oldTranslucentFast, oldSolidLit, oldCutoutLit, oldTranslucentLit);
    }

    private static void deleteVariants(
            ProgramVariant solidFast,
            ProgramVariant cutoutFast,
            ProgramVariant translucentFast,
            ProgramVariant solidLit,
            ProgramVariant cutoutLit,
            ProgramVariant translucentLit
    ) {
        if (solidLit != null && solidLit != solidFast) {
            GL20.glDeleteProgram(solidLit.programId);
        }
        if (cutoutLit != null && cutoutLit != cutoutFast) {
            GL20.glDeleteProgram(cutoutLit.programId);
        }
        if (translucentLit != null && translucentLit != translucentFast) {
            GL20.glDeleteProgram(translucentLit.programId);
        }
        if (solidFast != null) {
            GL20.glDeleteProgram(solidFast.programId);
        }
        if (cutoutFast != null) {
            GL20.glDeleteProgram(cutoutFast.programId);
        }
        if (translucentFast != null) {
            GL20.glDeleteProgram(translucentFast.programId);
        }
    }

    public void bind(
            long frameNumber,
            float[] mvpMatrix,
            int camBlockX, int camBlockY, int camBlockZ,
            float camFracX, float camFracY, float camFracZ,
            int gridRelOx, int gridRelOy, int gridRelOz,
            int smoothLight,
            float alphaCutoff,
            boolean forceOpaqueAlpha,
            int fogMode,
            float fogR, float fogG, float fogB,
            float fogStart, float fogEnd, float fogDensity,
            boolean useLitVariant
    ) {
        ProgramVariant variant;
        if (alphaCutoff > 0.0f) {
            variant = useLitVariant ? cutoutLitVariant : cutoutFastVariant;
        } else if (forceOpaqueAlpha) {
            variant = useLitVariant ? solidLitVariant : solidFastVariant;
        } else {
            variant = useLitVariant ? translucentLitVariant : translucentFastVariant;
        }
        GL20.glUseProgram(variant.programId);

        boolean cameraDirty = variant.lastCameraFrame != frameNumber
                || variant.lastCamBlockX != camBlockX
                || variant.lastCamBlockY != camBlockY
                || variant.lastCamBlockZ != camBlockZ
                || variant.lastCamFracX != camFracX
                || variant.lastCamFracY != camFracY
                || variant.lastCamFracZ != camFracZ
                || !Arrays.equals(variant.lastMvp, mvpMatrix);

        if (cameraDirty) {
            GL20.glUniformMatrix4fv(variant.uModelViewProj, false, mvpMatrix);
            GL20.glUniform3i(variant.uCameraBlock, camBlockX, camBlockY, camBlockZ);
            GL20.glUniform3f(variant.uCameraFrac, camFracX, camFracY, camFracZ);
            if (variant.uLightGridRelOrigin >= 0) {
                GL20.glUniform3i(variant.uLightGridRelOrigin, gridRelOx, gridRelOy, gridRelOz);
            }
            if (variant.uSmoothLight >= 0) {
                GL20.glUniform1i(variant.uSmoothLight, smoothLight);
            }
            System.arraycopy(mvpMatrix, 0, variant.lastMvp, 0, 16);
            variant.lastCamBlockX = camBlockX;
            variant.lastCamBlockY = camBlockY;
            variant.lastCamBlockZ = camBlockZ;
            variant.lastCamFracX = camFracX;
            variant.lastCamFracY = camFracY;
            variant.lastCamFracZ = camFracZ;
            variant.lastCameraFrame = frameNumber;
        }
        if (variant.hasCutoff && variant.lastAlphaCutoff != alphaCutoff) {
            GL20.glUniform1f(variant.uAlphaCutoff, alphaCutoff);
            variant.lastAlphaCutoff = alphaCutoff;
        }
        if (variant.lastFogMode != fogMode
                || variant.lastFogR != fogR || variant.lastFogG != fogG || variant.lastFogB != fogB
                || variant.lastFogStart != fogStart || variant.lastFogEnd != fogEnd || variant.lastFogDensity != fogDensity) {
            float fogScale;
            float fogBias;
            if (fogEnd <= fogStart) {
                fogScale = 0.0f;
                fogBias = 1.0f;
            } else {
                fogScale = 1.0f / (fogEnd - fogStart);
                fogBias = -fogStart * fogScale;
            }
            GL20.glUniform1i(variant.uFogMode, fogMode);
            GL20.glUniform4f(variant.uFogColor, fogR, fogG, fogB, 1.0f);
            GL20.glUniform1f(variant.uFogScale, fogScale);
            GL20.glUniform1f(variant.uFogBias, fogBias);
            GL20.glUniform1f(variant.uFogDensity, fogDensity);
            variant.lastFogMode = fogMode;
            variant.lastFogR = fogR;
            variant.lastFogG = fogG;
            variant.lastFogB = fogB;
            variant.lastFogStart = fogStart;
            variant.lastFogEnd = fogEnd;
            variant.lastFogDensity = fogDensity;
        }
        int customFogInt = customFogEnabled ? 1 : 0;
        if (variant.uCustomFogEnabled >= 0 && variant.lastCustomFogEnabled != customFogInt) {
            GL20.glUniform1i(variant.uCustomFogEnabled, customFogInt);
            variant.lastCustomFogEnabled = customFogInt;
        }
        int skyEnabledInt = skyFogEnabled ? 1 : 0;
        if (variant.uSkyFogEnabled >= 0 && (variant.lastSkyFogEnabled != skyEnabledInt
                || (skyFogEnabled && (variant.lastSkyR != skyR || variant.lastSkyG != skyG || variant.lastSkyB != skyB
                || variant.lastSkyPlaneInvDist != skyPlaneInvDist
                || variant.lastSunriseR != sunriseR || variant.lastSunriseG != sunriseG
                || variant.lastSunriseB != sunriseB || variant.lastSunriseA != sunriseA
                || variant.lastSunDirX != sunDirX || variant.lastSunDirY != sunDirY || variant.lastSunDirZ != sunDirZ
                || variant.lastCelestialAlpha != celestialAlpha
                || variant.lastMoonUMin != moonUMin || variant.lastMoonVMin != moonVMin
                || variant.lastMoonUMax != moonUMax || variant.lastMoonVMax != moonVMax)))) {
            GL20.glUniform1i(variant.uSkyFogEnabled, skyEnabledInt);
            if (skyFogEnabled) {
                if (variant.uSkyColor >= 0) {
                    GL20.glUniform3f(variant.uSkyColor, skyR, skyG, skyB);
                }
                if (variant.uSkyPlaneInvDist >= 0) {
                    GL20.glUniform1f(variant.uSkyPlaneInvDist, skyPlaneInvDist);
                }
                if (variant.uSunriseColor >= 0) {
                    GL20.glUniform4f(variant.uSunriseColor, sunriseR, sunriseG, sunriseB, sunriseA);
                }
                if (variant.uSunDir >= 0) {
                    GL20.glUniform3f(variant.uSunDir, sunDirX, sunDirY, sunDirZ);
                }
                if (variant.uCelestialAlpha >= 0) {
                    GL20.glUniform1f(variant.uCelestialAlpha, celestialAlpha);
                }
                if (variant.uMoonUvRect >= 0) {
                    GL20.glUniform4f(variant.uMoonUvRect, moonUMin, moonVMin, moonUMax, moonVMax);
                }
                variant.lastSkyR = skyR;
                variant.lastSkyG = skyG;
                variant.lastSkyB = skyB;
                variant.lastSkyPlaneInvDist = skyPlaneInvDist;
                variant.lastSunriseR = sunriseR;
                variant.lastSunriseG = sunriseG;
                variant.lastSunriseB = sunriseB;
                variant.lastSunriseA = sunriseA;
                variant.lastSunDirX = sunDirX;
                variant.lastSunDirY = sunDirY;
                variant.lastSunDirZ = sunDirZ;
                variant.lastCelestialAlpha = celestialAlpha;
                variant.lastMoonUMin = moonUMin;
                variant.lastMoonVMin = moonVMin;
                variant.lastMoonUMax = moonUMax;
                variant.lastMoonVMax = moonVMax;
            } else if (variant.uCelestialAlpha >= 0 && variant.lastCelestialAlpha != 0.0f) {
                GL20.glUniform1f(variant.uCelestialAlpha, 0.0f);
                variant.lastCelestialAlpha = 0.0f;
            }
            variant.lastSkyFogEnabled = skyEnabledInt;
        }
    }

    public void destroy() {
        deleteVariants(solidFastVariant, cutoutFastVariant, translucentFastVariant, solidLitVariant, cutoutLitVariant, translucentLitVariant);
        solidLitVariant = null;
        cutoutLitVariant = null;
        translucentLitVariant = null;
        solidFastVariant = null;
        cutoutFastVariant = null;
        translucentFastVariant = null;
    }

    private static ProgramVariant linkVariant(String vertSrc, String fragSrc, boolean hasCutoff, boolean hasLightVolume) {
        int programId = GlShaderUtils.linkProgram(vertSrc, fragSrc);

        int uBlockAtlas = GL20.glGetUniformLocation(programId, "uBlockAtlas");
        int uLightmap = GL20.glGetUniformLocation(programId, "uLightmap");
        int uSunTex = GL20.glGetUniformLocation(programId, "uSunTex");
        int uMoonTex = GL20.glGetUniformLocation(programId, "uMoonTex");
        int uDynLightGrid = GL20.glGetUniformLocation(programId, "uDynLightGrid");
        int uOpacityGrid = GL20.glGetUniformLocation(programId, "uOpacityGrid");
        int uHasLightVolume = GL20.glGetUniformLocation(programId, "uHasLightVolume");
        int uboIdx = GL31.glGetUniformBlockIndex(programId, "DynamicLightsUBO");
        if (uboIdx != GL31.GL_INVALID_INDEX) {
            GL31.glUniformBlockBinding(programId, uboIdx, UniformLightBuffer.UBO_BINDING);
        }
        int prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        GL20.glUseProgram(programId);
        try {
            if (uBlockAtlas >= 0) {
                GL20.glUniform1i(uBlockAtlas, 0);
            }
            if (uLightmap >= 0) {
                GL20.glUniform1i(uLightmap, 1);
            }
            if (uDynLightGrid >= 0) {
                GL20.glUniform1i(uDynLightGrid, GpuLightVolume.DYN_LIGHT_TEX_UNIT);
            }
            if (uOpacityGrid >= 0) {
                GL20.glUniform1i(uOpacityGrid, GpuLightVolume.OPACITY_TEX_UNIT);
            }
            if (uSunTex >= 0) {
                GL20.glUniform1i(uSunTex, FogStateController.SUN_TEX_UNIT);
            }
            if (uMoonTex >= 0) {
                GL20.glUniform1i(uMoonTex, FogStateController.MOON_TEX_UNIT);
            }
            if (uHasLightVolume >= 0) {
                GL20.glUniform1i(uHasLightVolume, hasLightVolume ? 1 : 0);
            }
        } finally {
            GL20.glUseProgram(prevProgram);
        }

        return new ProgramVariant(
                programId,
                hasCutoff,
                GL20.glGetUniformLocation(programId, "uModelViewProj"),
                GL20.glGetUniformLocation(programId, "uCameraBlock"),
                GL20.glGetUniformLocation(programId, "uCameraFrac"),
                GL20.glGetUniformLocation(programId, "uLightGridRelOrigin"),
                GL20.glGetUniformLocation(programId, "uSmoothLight"),
                hasCutoff ? GL20.glGetUniformLocation(programId, "uAlphaCutoff") : -1,
                GL20.glGetUniformLocation(programId, "uFogMode"),
                GL20.glGetUniformLocation(programId, "uFogColor"),
                GL20.glGetUniformLocation(programId, "uFogScale"),
                GL20.glGetUniformLocation(programId, "uFogBias"),
                GL20.glGetUniformLocation(programId, "uFogDensity"),
                GL20.glGetUniformLocation(programId, "uCustomFogEnabled"),
                GL20.glGetUniformLocation(programId, "uSkyFogEnabled"),
                GL20.glGetUniformLocation(programId, "uSkyColor"),
                GL20.glGetUniformLocation(programId, "uSkyPlaneInvDist"),
                GL20.glGetUniformLocation(programId, "uSunriseColor"),
                GL20.glGetUniformLocation(programId, "uSunDir"),
                GL20.glGetUniformLocation(programId, "uCelestialAlpha"),
                GL20.glGetUniformLocation(programId, "uMoonUvRect")
        );
    }

    private static final class ProgramVariant {
        final int programId;
        final boolean hasCutoff;
        final int uModelViewProj;
        final int uCameraBlock;
        final int uCameraFrac;
        final int uLightGridRelOrigin;
        final int uSmoothLight;
        final int uAlphaCutoff;
        final int uFogMode;
        final int uFogColor;
        final int uFogScale;
        final int uFogBias;
        final int uFogDensity;
        final int uCustomFogEnabled;
        final int uSkyFogEnabled;
        final int uSkyColor;
        final int uSkyPlaneInvDist;
        final int uSunriseColor;
        final int uSunDir;
        final int uCelestialAlpha;
        final int uMoonUvRect;

        long lastCameraFrame = -1L;
        final float[] lastMvp = new float[16];
        int lastCamBlockX = Integer.MIN_VALUE, lastCamBlockY = Integer.MIN_VALUE, lastCamBlockZ = Integer.MIN_VALUE;
        float lastCamFracX = Float.NaN, lastCamFracY = Float.NaN, lastCamFracZ = Float.NaN;
        float lastAlphaCutoff = Float.NaN;
        int lastFogMode = -1;
        float lastFogR = Float.NaN, lastFogG = Float.NaN, lastFogB = Float.NaN;
        float lastFogStart = Float.NaN, lastFogEnd = Float.NaN, lastFogDensity = Float.NaN;
        int lastCustomFogEnabled = -1;
        int lastSkyFogEnabled = -1;
        float lastSkyR = Float.NaN, lastSkyG = Float.NaN, lastSkyB = Float.NaN;
        float lastSkyPlaneInvDist = Float.NaN;
        float lastSunriseR = Float.NaN, lastSunriseG = Float.NaN, lastSunriseB = Float.NaN, lastSunriseA = Float.NaN;
        float lastSunDirX = Float.NaN, lastSunDirY = Float.NaN, lastSunDirZ = Float.NaN;
        float lastCelestialAlpha = Float.NaN;
        float lastMoonUMin = Float.NaN, lastMoonVMin = Float.NaN, lastMoonUMax = Float.NaN, lastMoonVMax = Float.NaN;

        ProgramVariant(
                int programId,
                boolean hasCutoff,
                int uModelViewProj,
                int uCameraBlock,
                int uCameraFrac,
                int uLightGridRelOrigin,
                int uSmoothLight,
                int uAlphaCutoff,
                int uFogMode,
                int uFogColor,
                int uFogScale,
                int uFogBias,
                int uFogDensity,
                int uCustomFogEnabled,
                int uSkyFogEnabled,
                int uSkyColor,
                int uSkyPlaneInvDist,
                int uSunriseColor,
                int uSunDir,
                int uCelestialAlpha,
                int uMoonUvRect
        ) {
            this.programId = programId;
            this.hasCutoff = hasCutoff;
            this.uModelViewProj = uModelViewProj;
            this.uCameraBlock = uCameraBlock;
            this.uCameraFrac = uCameraFrac;
            this.uLightGridRelOrigin = uLightGridRelOrigin;
            this.uSmoothLight = uSmoothLight;
            this.uAlphaCutoff = uAlphaCutoff;
            this.uFogMode = uFogMode;
            this.uFogColor = uFogColor;
            this.uFogScale = uFogScale;
            this.uFogBias = uFogBias;
            this.uFogDensity = uFogDensity;
            this.uCustomFogEnabled = uCustomFogEnabled;
            this.uSkyFogEnabled = uSkyFogEnabled;
            this.uSkyColor = uSkyColor;
            this.uSkyPlaneInvDist = uSkyPlaneInvDist;
            this.uSunriseColor = uSunriseColor;
            this.uSunDir = uSunDir;
            this.uCelestialAlpha = uCelestialAlpha;
            this.uMoonUvRect = uMoonUvRect;
        }
    }
}
