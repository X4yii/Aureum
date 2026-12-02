package com.aureum.engine.backend.gl45;

import com.aureum.AureumMod;
import com.aureum.config.EngineConfig;
import com.aureum.config.HardwareDetector;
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

    public void initialize() {
        initialize(AureumMod.getConfig().dynamicLightMode);
    }

    public void initialize(EngineConfig.DynamicLightMode lightMode) {
        String baseVertSrc = prepareBaseVertexSource(GlShaderUtils.loadResource("/assets/aureum/shaders/chunk.vert"));
        String baseFragSrc = GlShaderUtils.loadResource("/assets/aureum/shaders/chunk.frag");

        String packedVertSrc = GlShaderUtils.injectDefines(baseVertSrc, "#define PACK_FOG_IN_ALPHA");
        String solidFragSrc = GlShaderUtils.injectDefines(baseFragSrc, "#define PACK_FOG_IN_ALPHA");
        String cutoutFragSrc = GlShaderUtils.injectDefines(baseFragSrc, "#define PACK_FOG_IN_ALPHA\n#define ALPHA_CUTOUT");

        ProgramVariant nextSolidFast = null;
        ProgramVariant nextCutoutFast = null;
        ProgramVariant nextTranslucentFast = null;
        ProgramVariant nextSolidLit = null;
        ProgramVariant nextCutoutLit = null;
        ProgramVariant nextTranslucentLit = null;
        try {
            nextSolidFast = linkVariant(packedVertSrc, solidFragSrc, false);
            nextCutoutFast = linkVariant(packedVertSrc, cutoutFragSrc, true);
            nextTranslucentFast = linkVariant(baseVertSrc, baseFragSrc, false);

            EngineConfig.DynamicLightMode effectiveMode = lightMode != null ? lightMode : EngineConfig.DynamicLightMode.FAST;
            if (effectiveMode == EngineConfig.DynamicLightMode.OFF) {
                nextSolidLit = nextSolidFast;
                nextCutoutLit = nextCutoutFast;
                nextTranslucentLit = nextTranslucentFast;
            } else {
                String packedLitVertSrc = GlShaderUtils.injectDefines(baseVertSrc, "#define PACK_FOG_IN_ALPHA\n#define DYNAMIC_LIGHTS_VERTEX");
                String translucentLitVertSrc = GlShaderUtils.injectDefines(baseVertSrc, "#define DYNAMIC_LIGHTS_VERTEX");
                nextSolidLit = linkVariant(packedLitVertSrc, solidFragSrc, false);
                nextCutoutLit = linkVariant(packedLitVertSrc, cutoutFragSrc, true);
                nextTranslucentLit = linkVariant(translucentLitVertSrc, baseFragSrc, false);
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

    private static String prepareBaseVertexSource(String rawSrc) {
        HardwareDetector.HardwareReport hw = AureumMod.getHardwareReport();
        boolean useCore46 = hw != null && (hw.glMajor() > 4 || (hw.glMajor() == 4 && hw.glMinor() >= 6))
                && !hw.hasArbDrawParametersExtension();
        if (useCore46) {
            return rawSrc
                    .replace("#version 430 compatibility", "#version 460 compatibility")
                    .replace("#extension GL_ARB_shader_draw_parameters : enable", "")
                    .replace("gl_BaseInstanceARB", "gl_BaseInstance");
        }
        return rawSrc.replace(
                "#extension GL_ARB_shader_draw_parameters : enable",
                "#extension GL_ARB_shader_draw_parameters : require"
        );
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

    private static ProgramVariant linkVariant(String vertSrc, String fragSrc, boolean hasCutoff) {
        int programId = GlShaderUtils.linkProgram(vertSrc, fragSrc);

        int uBlockAtlas = GL20.glGetUniformLocation(programId, "uBlockAtlas");
        int uLightmap = GL20.glGetUniformLocation(programId, "uLightmap");
        int uDynLightGrid = GL20.glGetUniformLocation(programId, "uDynLightGrid");
        int uOpacityGrid = GL20.glGetUniformLocation(programId, "uOpacityGrid");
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
                GL20.glGetUniformLocation(programId, "uFogDensity")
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

        long lastCameraFrame = -1L;
        final float[] lastMvp = new float[16];
        int lastCamBlockX = Integer.MIN_VALUE, lastCamBlockY = Integer.MIN_VALUE, lastCamBlockZ = Integer.MIN_VALUE;
        float lastCamFracX = Float.NaN, lastCamFracY = Float.NaN, lastCamFracZ = Float.NaN;
        float lastAlphaCutoff = Float.NaN;
        int lastFogMode = -1;
        float lastFogR = Float.NaN, lastFogG = Float.NaN, lastFogB = Float.NaN;
        float lastFogStart = Float.NaN, lastFogEnd = Float.NaN, lastFogDensity = Float.NaN;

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
                int uFogDensity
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
        }
    }
}
