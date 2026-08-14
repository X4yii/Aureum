package com.aureum.engine.backend.gl45;

import com.aureum.AureumMod;
import com.aureum.config.AureumConfig;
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
    private ProgramVariant solidLitVariant;
    private ProgramVariant cutoutLitVariant;

    public void initialize() {
        initialize(AureumMod.getConfig().dynamicLightMode);
    }

    public void initialize(AureumConfig.DynamicLightMode lightMode) {
        String baseVertSrc = prepareBaseVertexSource(GlShaderUtils.loadResource("/assets/aureum/shaders/chunk.vert"));
        String baseFragSrc = GlShaderUtils.loadResource("/assets/aureum/shaders/chunk.frag");

        ProgramVariant nextSolidFast = null;
        ProgramVariant nextCutoutFast = null;
        ProgramVariant nextSolidLit = null;
        ProgramVariant nextCutoutLit = null;
        try {
            nextSolidFast = linkVariant(baseVertSrc, baseFragSrc, false);
            nextCutoutFast = linkVariant(baseVertSrc, GlShaderUtils.injectDefines(baseFragSrc, "#define ALPHA_CUTOUT"), true);

            AureumConfig.DynamicLightMode effectiveMode = lightMode != null ? lightMode : AureumConfig.DynamicLightMode.REALTIME;
            if (effectiveMode == AureumConfig.DynamicLightMode.OFF) {
                nextSolidLit = nextSolidFast;
                nextCutoutLit = nextCutoutFast;
            } else {
                String litVertSrc = GlShaderUtils.injectDefines(baseVertSrc, "#define DYNAMIC_LIGHTS_VERTEX");
                String litCutoutFragSrc = GlShaderUtils.injectDefines(baseFragSrc, "#define ALPHA_CUTOUT");
                nextSolidLit = linkVariant(litVertSrc, baseFragSrc, false);
                nextCutoutLit = linkVariant(litVertSrc, litCutoutFragSrc, true);
            }
        } catch (RuntimeException e) {
            deleteVariants(nextSolidFast, nextCutoutFast, nextSolidLit, nextCutoutLit);
            throw e;
        }

        ProgramVariant oldSolidFast = this.solidFastVariant;
        ProgramVariant oldCutoutFast = this.cutoutFastVariant;
        ProgramVariant oldSolidLit = this.solidLitVariant;
        ProgramVariant oldCutoutLit = this.cutoutLitVariant;
        this.solidFastVariant = nextSolidFast;
        this.cutoutFastVariant = nextCutoutFast;
        this.solidLitVariant = nextSolidLit;
        this.cutoutLitVariant = nextCutoutLit;
        deleteVariants(oldSolidFast, oldCutoutFast, oldSolidLit, oldCutoutLit);
    }

    private static void deleteVariants(
            ProgramVariant solidFast,
            ProgramVariant cutoutFast,
            ProgramVariant solidLit,
            ProgramVariant cutoutLit
    ) {
        if (solidLit != null && solidLit != solidFast) {
            GL20.glDeleteProgram(solidLit.programId);
        }
        if (cutoutLit != null && cutoutLit != cutoutFast) {
            GL20.glDeleteProgram(cutoutLit.programId);
        }
        if (solidFast != null) {
            GL20.glDeleteProgram(solidFast.programId);
        }
        if (cutoutFast != null) {
            GL20.glDeleteProgram(cutoutFast.programId);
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
        ProgramVariant variant = alphaCutoff > 0.0f
                ? (useLitVariant ? cutoutLitVariant : cutoutFastVariant)
                : (useLitVariant ? solidLitVariant : solidFastVariant);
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
        int opaqueFlag = forceOpaqueAlpha ? 1 : 0;
        if (variant.uForceOpaqueAlpha >= 0 && variant.lastForceOpaqueAlpha != opaqueFlag) {
            GL20.glUniform1i(variant.uForceOpaqueAlpha, opaqueFlag);
            variant.lastForceOpaqueAlpha = opaqueFlag;
        }
        if (variant.lastFogMode != fogMode
                || variant.lastFogR != fogR || variant.lastFogG != fogG || variant.lastFogB != fogB
                || variant.lastFogStart != fogStart || variant.lastFogEnd != fogEnd || variant.lastFogDensity != fogDensity) {
            GL20.glUniform1i(variant.uFogMode, fogMode);
            GL20.glUniform4f(variant.uFogColor, fogR, fogG, fogB, 1.0f);
            GL20.glUniform1f(variant.uFogStart, fogStart);
            GL20.glUniform1f(variant.uFogEnd, fogEnd);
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
        if (solidLitVariant != null && solidLitVariant != solidFastVariant) {
            GL20.glDeleteProgram(solidLitVariant.programId);
        }
        if (cutoutLitVariant != null && cutoutLitVariant != cutoutFastVariant) {
            GL20.glDeleteProgram(cutoutLitVariant.programId);
        }
        if (solidFastVariant != null) {
            GL20.glDeleteProgram(solidFastVariant.programId);
        }
        if (cutoutFastVariant != null) {
            GL20.glDeleteProgram(cutoutFastVariant.programId);
        }
        solidLitVariant = null;
        cutoutLitVariant = null;
        solidFastVariant = null;
        cutoutFastVariant = null;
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
                GL20.glGetUniformLocation(programId, "uForceOpaqueAlpha"),
                GL20.glGetUniformLocation(programId, "uFogMode"),
                GL20.glGetUniformLocation(programId, "uFogColor"),
                GL20.glGetUniformLocation(programId, "uFogStart"),
                GL20.glGetUniformLocation(programId, "uFogEnd"),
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
        final int uForceOpaqueAlpha;
        final int uFogMode;
        final int uFogColor;
        final int uFogStart;
        final int uFogEnd;
        final int uFogDensity;

        long lastCameraFrame = -1L;
        final float[] lastMvp = new float[16];
        int lastCamBlockX = Integer.MIN_VALUE, lastCamBlockY = Integer.MIN_VALUE, lastCamBlockZ = Integer.MIN_VALUE;
        float lastCamFracX = Float.NaN, lastCamFracY = Float.NaN, lastCamFracZ = Float.NaN;
        float lastAlphaCutoff = Float.NaN;
        int lastForceOpaqueAlpha = -1;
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
                int uForceOpaqueAlpha,
                int uFogMode,
                int uFogColor,
                int uFogStart,
                int uFogEnd,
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
            this.uForceOpaqueAlpha = uForceOpaqueAlpha;
            this.uFogMode = uFogMode;
            this.uFogColor = uFogColor;
            this.uFogStart = uFogStart;
            this.uFogEnd = uFogEnd;
            this.uFogDensity = uFogDensity;
        }
    }
}
