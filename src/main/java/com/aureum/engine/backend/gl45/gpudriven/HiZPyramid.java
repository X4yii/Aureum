package com.aureum.engine.backend.gl45.gpudriven;

import com.aureum.AureumMod;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.backend.GLStateTracker;
import com.aureum.engine.backend.gl45.GlShaderUtils;
import net.minecraft.client.renderer.GlStateManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

public final class HiZPyramid {
    private static final int WORKGROUP_DIM = 16;

    private int downsampleProgram = 0;
    private int uSrcDepth = -1;
    private int uSrcSize = -1;
    private int uDstSize = -1;
    private int uSrcMip = -1;
    private int uIsCopyPass = -1;
    private int uBatchMips = -1;

    private int blitFboId = 0;
    private int depthCopyTexId = 0;
    private int depthCopyFormat = 0;
    private SourceDepthInfo cachedDepthInfo = null;
    private int cachedSourceFboId = -1;
    private int cachedSourceWidth = -1;
    private int cachedSourceHeight = -1;
    private int cachedSourceAttachType = 0;
    private int cachedSourceAttachName = -1;
    private int cachedSourceSamples = -1;
    private boolean blitFboComplete = false;
    private boolean blitVerified = false;
    private int pyramidTexId = 0;

    private int width = 0;
    private int height = 0;
    private int mipLevels = 0;
    private boolean initialized = false;
    private boolean compileFailed = false;

    private final float[] prevMvp = new float[16];
    private double prevCamX = Double.NaN;
    private double prevCamY = Double.NaN;
    private double prevCamZ = Double.NaN;
    private float prevCamYaw = Float.NaN;
    private float prevCamPitch = Float.NaN;
    private int prevCamBlockX = 0;
    private int prevCamBlockY = 0;
    private int prevCamBlockZ = 0;
    private float prevCamFracX = 0.0f;
    private float prevCamFracY = 0.0f;
    private float prevCamFracZ = 0.0f;
    private boolean validForSampling = false;

    private record SourceDepthInfo(int attachType, int attachName, int format, int samples) {
    }

    public static boolean isSourceDepthCacheValid(
            int cachedFboId,
            int cachedW,
            int cachedH,
            int sourceFboId,
            int fbWidth,
            int fbHeight,
            boolean hasResources
    ) {
        return hasResources
                && cachedFboId >= 0
                && sourceFboId >= 0
                && cachedFboId == sourceFboId
                && cachedW == fbWidth
                && cachedH == fbHeight
                && fbWidth > 0
                && fbHeight > 0;
    }

    public boolean initialize() {
        if (initialized) {
            return true;
        }
        if (compileFailed) {
            return false;
        }
        try {
            String src = GlShaderUtils.loadResource("/assets/aureum/shaders/hiz_downsample.comp");
            downsampleProgram = GlShaderUtils.linkComputeProgram(src);
            uSrcDepth = GL20.glGetUniformLocation(downsampleProgram, "uSrcDepth");
            uSrcSize = GL20.glGetUniformLocation(downsampleProgram, "uSrcSize");
            uDstSize = GL20.glGetUniformLocation(downsampleProgram, "uDstSize");
            uSrcMip = GL20.glGetUniformLocation(downsampleProgram, "uSrcMip");
            uIsCopyPass = GL20.glGetUniformLocation(downsampleProgram, "uIsCopyPass");
            uBatchMips = GL20.glGetUniformLocation(downsampleProgram, "uBatchMips");
            blitFboId = GL30.glGenFramebuffers();
            initialized = true;
            return true;
        } catch (Throwable t) {
            AureumMod.LOGGER.warn("Hi-Z depth pyramid initialization failed; Hi-Z occlusion disabled.", t);
            compileFailed = true;
            destroy();
            return false;
        }
    }

    public boolean isReady() {
        return initialized && !compileFailed;
    }

    public boolean isValidForSampling() {
        return isReady() && validForSampling && pyramidTexId != 0 && width > 0 && height > 0;
    }

    public void invalidate() {
        validForSampling = false;
        cachedDepthInfo = null;
        cachedSourceFboId = -1;
        cachedSourceWidth = -1;
        cachedSourceHeight = -1;
    }

    public void validateCameraContinuity(CameraState currentCamera) {
        if (!validForSampling || currentCamera == null) {
            return;
        }
        if (GpuCullMath.shouldInvalidateHiZOnCameraJump(
                prevCamX, prevCamY, prevCamZ,
                currentCamera.x(), currentCamera.y(), currentCamera.z())) {
            validForSampling = false;
            return;
        }
        if (!Float.isFinite(currentCamera.yaw()) || !Float.isFinite(currentCamera.pitch())) {
            validForSampling = false;
            return;
        }
        if (Float.isFinite(prevCamYaw) && Float.isFinite(prevCamPitch)) {
            float dYaw = Math.abs(wrapDegrees(currentCamera.yaw() - prevCamYaw));
            float dPitch = Math.abs(currentCamera.pitch() - prevCamPitch);
            if (!Float.isFinite(dYaw) || !Float.isFinite(dPitch) || dYaw > 45.0f || dPitch > 45.0f) {
                validForSampling = false;
            }
        }
    }

    private static float wrapDegrees(float deg) {
        float wrapped = deg % 360.0f;
        if (wrapped >= 180.0f) {
            wrapped -= 360.0f;
        } else if (wrapped < -180.0f) {
            wrapped += 360.0f;
        }
        return wrapped;
    }

    private static boolean isDepthStencilFormat(int format) {
        return format == GL30.GL_DEPTH24_STENCIL8 || format == GL30.GL_DEPTH32F_STENCIL8;
    }

    private static int normalizeDepthFormat(int format) {
        return switch (format) {
            case GL14.GL_DEPTH_COMPONENT16,
                    GL14.GL_DEPTH_COMPONENT24,
                    GL14.GL_DEPTH_COMPONENT32,
                    GL30.GL_DEPTH_COMPONENT32F,
                    GL30.GL_DEPTH24_STENCIL8,
                    GL30.GL_DEPTH32F_STENCIL8 -> format;
            default -> GL14.GL_DEPTH_COMPONENT24;
        };
    }

    private static SourceDepthInfo querySourceDepthInfo(int sourceFboId) {
        if (sourceFboId == 0) {
            int samples = Math.max(0, GL11.glGetInteger(GL13.GL_SAMPLES));
            return new SourceDepthInfo(GL11.GL_NONE, 0, GL14.GL_DEPTH_COMPONENT24, samples);
        }
        int prevReadFbo = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        try {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, sourceFboId);
            int type = GL30.glGetFramebufferAttachmentParameteri(
                    GL30.GL_READ_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
            int name = GL30.glGetFramebufferAttachmentParameteri(
                    GL30.GL_READ_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
            if (name == 0 || type == GL11.GL_NONE) {
                return new SourceDepthInfo(type, name, GL14.GL_DEPTH_COMPONENT24, 0);
            }
            if (type == GL30.GL_RENDERBUFFER) {
                int prevRb = GL11.glGetInteger(GL30.GL_RENDERBUFFER_BINDING);
                try {
                    GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, name);
                    int fmt = GL30.glGetRenderbufferParameteri(GL30.GL_RENDERBUFFER, GL30.GL_RENDERBUFFER_INTERNAL_FORMAT);
                    int samples = GL30.glGetRenderbufferParameteri(GL30.GL_RENDERBUFFER, GL30.GL_RENDERBUFFER_SAMPLES);
                    return new SourceDepthInfo(type, name, normalizeDepthFormat(fmt), Math.max(0, samples));
                } finally {
                    GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, prevRb);
                }
            }
            if (type == GL11.GL_TEXTURE) {
                int prevTex2d = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
                try {
                    GL11.glBindTexture(GL11.GL_TEXTURE_2D, name);
                    int fmt = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT);
                    int samples = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL32.GL_TEXTURE_SAMPLES);
                    return new SourceDepthInfo(type, name, normalizeDepthFormat(fmt), Math.max(0, samples));
                } finally {
                    GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex2d);
                }
            }
            return new SourceDepthInfo(type, name, GL14.GL_DEPTH_COMPONENT24, 0);
        } finally {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevReadFbo);
        }
    }

    private void ensureTextures(int fbWidth, int fbHeight, int targetDepthFormat) {
        int targetW = Math.max(1, fbWidth);
        int targetH = Math.max(1, fbHeight);
        if (targetW == width && targetH == height && targetDepthFormat == depthCopyFormat
                && depthCopyTexId != 0 && pyramidTexId != 0) {
            return;
        }
        deleteTextures();
        this.width = targetW;
        this.height = targetH;
        this.depthCopyFormat = targetDepthFormat;
        this.mipLevels = GpuCullMath.computeHiZMipLevels(targetW, targetH);
        this.validForSampling = false;
        this.blitFboComplete = false;

        int prevActiveTex = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GlStateManager.setActiveTexture(GL13.GL_TEXTURE0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        int prevTex2D = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int prevDrawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        try {
            depthCopyTexId = GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, depthCopyTexId);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);
            GL42.glTexStorage2D(GL11.GL_TEXTURE_2D, 1, targetDepthFormat, targetW, targetH);

            pyramidTexId = GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, pyramidTexId);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST_MIPMAP_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_BASE_LEVEL, 0);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, mipLevels - 1);
            GL42.glTexStorage2D(GL11.GL_TEXTURE_2D, mipLevels, GL30.GL_R32F, targetW, targetH);

            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, blitFboId);
            GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_DEPTH_STENCIL_ATTACHMENT, GL11.GL_TEXTURE_2D, 0, 0);
            int attachment = isDepthStencilFormat(targetDepthFormat)
                    ? GL30.GL_DEPTH_STENCIL_ATTACHMENT
                    : GL30.GL_DEPTH_ATTACHMENT;
            GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, attachment, GL11.GL_TEXTURE_2D, depthCopyTexId, 0);
            GL11.glDrawBuffer(GL11.GL_NONE);
            GL11.glReadBuffer(GL11.GL_NONE);
            int status = GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER);
            this.blitFboComplete = (status == GL30.GL_FRAMEBUFFER_COMPLETE);
            if (!this.blitFboComplete) {
                AureumMod.LOGGER.warn("Hi-Z depth copy FBO incomplete (status=0x{}, format=0x{}); disabling Hi-Z sampling.",
                        Integer.toHexString(status), Integer.toHexString(targetDepthFormat));
            }
        } finally {
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex2D);
            GlStateManager.bindTexture(prevTex2D);
            int restoreUnit = prevActiveTex >= GL13.GL_TEXTURE0 ? prevActiveTex : GL13.GL_TEXTURE0;
            GlStateManager.setActiveTexture(restoreUnit);
            GL13.glActiveTexture(restoreUnit);
        }
    }

    public void captureAndBuild(
            int sourceFboId,
            int fbWidth,
            int fbHeight,
            CameraState camera,
            float[] mvpMatrix
    ) {
        if (!isReady() || fbWidth <= 0 || fbHeight <= 0 || camera == null || mvpMatrix == null) {
            return;
        }
        boolean cacheHit = isSourceDepthCacheValid(
                cachedSourceFboId, cachedSourceWidth, cachedSourceHeight,
                sourceFboId, fbWidth, fbHeight,
                cachedDepthInfo != null && depthCopyTexId != 0 && pyramidTexId != 0);
        SourceDepthInfo depthInfo;
        if (cacheHit) {
            depthInfo = cachedDepthInfo;
        } else {
            depthInfo = querySourceDepthInfo(sourceFboId);
            cachedDepthInfo = depthInfo;
            cachedSourceFboId = sourceFboId;
            cachedSourceWidth = fbWidth;
            cachedSourceHeight = fbHeight;
        }
        if (depthInfo.samples() > 1) {
            this.validForSampling = false;
            return;
        }
        boolean attachmentChanged = !cacheHit
                || depthInfo.attachType() != cachedSourceAttachType
                || depthInfo.attachName() != cachedSourceAttachName
                || depthInfo.format() != depthCopyFormat
                || depthInfo.samples() != cachedSourceSamples
                || fbWidth != width
                || fbHeight != height
                || depthCopyTexId == 0
                || pyramidTexId == 0;
        if (attachmentChanged) {
            ensureTextures(fbWidth, fbHeight, depthInfo.format());
            cachedDepthInfo = depthInfo;
            cachedSourceFboId = sourceFboId;
            cachedSourceWidth = fbWidth;
            cachedSourceHeight = fbHeight;
            cachedSourceAttachType = depthInfo.attachType();
            cachedSourceAttachName = depthInfo.attachName();
            cachedSourceSamples = depthInfo.samples();
            blitVerified = false;
        }
        if (!blitFboComplete) {
            this.validForSampling = false;
            return;
        }

        int prevReadFbo = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int prevDrawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        boolean scissorWasEnabled = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        boolean blitOk = true;
        try {
            if (scissorWasEnabled) {
                GL11.glDisable(GL11.GL_SCISSOR_TEST);
            }
            if (!blitVerified) {
                while (GL11.glGetError() != GL11.GL_NO_ERROR) {
                }
            }
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, sourceFboId);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, blitFboId);
            GL30.glBlitFramebuffer(
                    0, 0, fbWidth, fbHeight,
                    0, 0, width, height,
                    GL11.GL_DEPTH_BUFFER_BIT,
                    GL11.GL_NEAREST
            );
            if (!blitVerified) {
                int err = GL11.glGetError();
                if (err != GL11.GL_NO_ERROR) {
                    AureumMod.LOGGER.warn("Hi-Z depth blit failed with GL error 0x{}; skipping Hi-Z update.",
                            Integer.toHexString(err));
                    blitOk = false;
                } else {
                    blitVerified = true;
                }
            }
        } finally {
            if (scissorWasEnabled) {
                GL11.glEnable(GL11.GL_SCISSOR_TEST);
            }
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevReadFbo);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
        }
        if (!blitOk) {
            this.validForSampling = false;
            this.cachedDepthInfo = null;
            return;
        }

        try (GLStateTracker.Scope ignored = GLStateTracker.pushComputeState()) {
            GlStateManager.setActiveTexture(GL13.GL_TEXTURE0);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            int prevTex2D = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            try {
                GL20.glUseProgram(downsampleProgram);
                GL20.glUniform1i(uSrcDepth, 0);

                int mip = 0;
                while (mip < mipLevels) {
                    int batch = GpuCullMath.computeHiZBatchMipCount(width, height, mip, mipLevels);
                    int dstW = GpuCullMath.mipExtent(width, mip);
                    int dstH = GpuCullMath.mipExtent(height, mip);
                    int srcW = mip == 0 ? width : GpuCullMath.mipExtent(width, mip - 1);
                    int srcH = mip == 0 ? height : GpuCullMath.mipExtent(height, mip - 1);

                    GL11.glBindTexture(GL11.GL_TEXTURE_2D, mip == 0 ? depthCopyTexId : pyramidTexId);
                    for (int k = 0; k < 4; k++) {
                        if (k < batch) {
                            GL42.glBindImageTexture(k, pyramidTexId, mip + k, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_R32F);
                        } else {
                            GL42.glBindImageTexture(k, 0, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_R32F);
                        }
                    }

                    GL20.glUniform2i(uSrcSize, srcW, srcH);
                    GL20.glUniform2i(uDstSize, dstW, dstH);
                    GL20.glUniform1i(uSrcMip, Math.max(0, mip - 1));
                    GL20.glUniform1i(uIsCopyPass, mip == 0 ? 1 : 0);
                    GL20.glUniform1i(uBatchMips, batch);
                    GL43.glDispatchCompute(
                            GpuCullMath.computeWorkgroupCount(dstW, WORKGROUP_DIM),
                            GpuCullMath.computeWorkgroupCount(dstH, WORKGROUP_DIM),
                            1
                    );
                    GL42.glMemoryBarrier(GL42.GL_TEXTURE_FETCH_BARRIER_BIT | GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
                    mip += batch;
                }
            } finally {
                for (int k = 0; k < 4; k++) {
                    GL42.glBindImageTexture(k, 0, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_R32F);
                }
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex2D);
                GlStateManager.bindTexture(prevTex2D);
            }
        }

        System.arraycopy(mvpMatrix, 0, prevMvp, 0, 16);
        this.prevCamX = camera.x();
        this.prevCamY = camera.y();
        this.prevCamZ = camera.z();
        this.prevCamYaw = camera.yaw();
        this.prevCamPitch = camera.pitch();
        this.prevCamBlockX = (int) Math.floor(camera.x());
        this.prevCamBlockY = (int) Math.floor(camera.y());
        this.prevCamBlockZ = (int) Math.floor(camera.z());
        this.prevCamFracX = (float) (camera.x() - prevCamBlockX);
        this.prevCamFracY = (float) (camera.y() - prevCamBlockY);
        this.prevCamFracZ = (float) (camera.z() - prevCamBlockZ);
        this.validForSampling = true;
    }

    public int getPyramidTextureId() {
        return pyramidTexId;
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }

    public int getMaxMipLevel() {
        return Math.max(0, mipLevels - 1);
    }

    public float[] getPrevMvp() {
        return prevMvp;
    }

    public int getPrevCamBlockX() {
        return prevCamBlockX;
    }

    public int getPrevCamBlockY() {
        return prevCamBlockY;
    }

    public int getPrevCamBlockZ() {
        return prevCamBlockZ;
    }

    public float getPrevCamFracX() {
        return prevCamFracX;
    }

    public float getPrevCamFracY() {
        return prevCamFracY;
    }

    public float getPrevCamFracZ() {
        return prevCamFracZ;
    }

    private void deleteTextures() {
        if (depthCopyTexId != 0) {
            GL11.glDeleteTextures(depthCopyTexId);
            depthCopyTexId = 0;
        }
        if (pyramidTexId != 0) {
            GL11.glDeleteTextures(pyramidTexId);
            pyramidTexId = 0;
        }
        width = 0;
        height = 0;
        mipLevels = 0;
        depthCopyFormat = 0;
        cachedDepthInfo = null;
        cachedSourceFboId = -1;
        cachedSourceWidth = -1;
        cachedSourceHeight = -1;
        cachedSourceAttachType = 0;
        cachedSourceAttachName = -1;
        cachedSourceSamples = -1;
        blitFboComplete = false;
        blitVerified = false;
    }

    public void destroy() {
        deleteTextures();
        if (blitFboId != 0) {
            GL30.glDeleteFramebuffers(blitFboId);
            blitFboId = 0;
        }
        if (downsampleProgram != 0) {
            GL20.glDeleteProgram(downsampleProgram);
            downsampleProgram = 0;
        }
        validForSampling = false;
        initialized = false;
    }
}
