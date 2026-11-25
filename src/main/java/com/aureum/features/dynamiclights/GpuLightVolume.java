package com.aureum.features.dynamiclights;

import com.aureum.config.AureumConfig;
import com.aureum.engine.backend.gl45.GlShaderUtils;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.GlStateManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

public final class GpuLightVolume {
    public static final int DYN_LIGHT_TEX_UNIT = 2;
    public static final int OPACITY_TEX_UNIT = 3;
    private static final int GROUP_SIZE = 4;
    private static final int GROUPS_X = OpacityVolumeGrid.SIZE_X / GROUP_SIZE;
    private static final int GROUPS_Y = OpacityVolumeGrid.SIZE_Y / GROUP_SIZE;
    private static final int GROUPS_Z = OpacityVolumeGrid.SIZE_Z / GROUP_SIZE;
    private static final int PROPAGATION_PASSES = 14;
    private static final long FAST_MODE_INTERVAL_NS = 100_000_000L;

    private final OpacityVolumeGrid opacityGrid = new OpacityVolumeGrid();

    private int seedProgram = 0;
    private int uSeedGridRelOrigin = -1;
    private int propagateProgram = 0;
    private int lightTexA = 0;
    private int lightTexB = 0;
    private int activeOutputTex = 0;
    private boolean initialized = false;

    private long lastFastDispatchNs = 0L;
    private int lastLightCount = -1;
    private long lastLightHash = 0L;
    private int lastRelOriginX = Integer.MIN_VALUE;
    private int lastRelOriginY = Integer.MIN_VALUE;
    private int lastRelOriginZ = Integer.MIN_VALUE;

    public void initialize() {
        if (initialized) {
            return;
        }
        try {
            opacityGrid.initializeGl();
            lightTexA = createLightTexture3D();
            lightTexB = createLightTexture3D();
            activeOutputTex = lightTexA;

            String seedSrc = GlShaderUtils.loadResource("/assets/aureum/shaders/light_seed.comp");
            seedProgram = GlShaderUtils.linkComputeProgram(seedSrc);
            int uboIdx = GL31.glGetUniformBlockIndex(seedProgram, "DynamicLightsUBO");
            if (uboIdx != GL31.GL_INVALID_INDEX) {
                GL31.glUniformBlockBinding(seedProgram, uboIdx, UniformLightBuffer.UBO_BINDING);
            }
            uSeedGridRelOrigin = GL20.glGetUniformLocation(seedProgram, "uGridRelOrigin");

            String propSrc = GlShaderUtils.loadResource("/assets/aureum/shaders/light_propagate.comp");
            propagateProgram = GlShaderUtils.linkComputeProgram(propSrc);
            initialized = true;
        } catch (Throwable t) {
            destroy();
            throw t;
        }
    }

    public void updateAndPropagate(
            WorldClient world,
            DynamicLightManager manager,
            UniformLightBuffer lightUbo,
            int camBlockX,
            int camBlockY,
            int camBlockZ,
            AureumConfig.DynamicLightMode mode
    ) {
        if (!initialized || world == null || manager == null || mode == AureumConfig.DynamicLightMode.OFF) {
            lastLightCount = 0;
            lastLightHash = 0L;
            return;
        }
        int activeCount = manager.getActiveCount();
        if (activeCount <= 0) {
            lastLightCount = 0;
            lastLightHash = 0L;
            return;
        }

        boolean opacityUpdated = opacityGrid.updateForCamera(world, camBlockX, camBlockY, camBlockZ);
        int relOx = opacityGrid.getOriginX() - camBlockX;
        int relOy = opacityGrid.getOriginY() - camBlockY;
        int relOz = opacityGrid.getOriginZ() - camBlockZ;
        long lightHash = computeLightFingerprint(manager, activeCount);

        boolean stateChanged = opacityUpdated
                || activeCount != lastLightCount
                || lightHash != lastLightHash
                || relOx != lastRelOriginX || relOy != lastRelOriginY || relOz != lastRelOriginZ;

        if (!stateChanged) {
            return;
        }

        long now = System.nanoTime();
        if (mode == AureumConfig.DynamicLightMode.FAST
                && !opacityUpdated
                && activeCount == lastLightCount
                && relOx == lastRelOriginX && relOy == lastRelOriginY && relOz == lastRelOriginZ
                && (now - lastFastDispatchNs) < FAST_MODE_INTERVAL_NS) {
            return;
        }

        int readTex = lightTexA;
        int writeTex = lightTexB;
        try (var ignored = com.aureum.engine.backend.GLStateTracker.pushComputeState()) {
            try {
                GL30.glBindBufferRange(
                        GL31.GL_UNIFORM_BUFFER,
                        UniformLightBuffer.UBO_BINDING,
                        lightUbo.getBufferId(),
                        lightUbo.getCurrentSlotByteOffset(),
                        UniformLightBuffer.UBO_BYTES
                );

                GL42.glBindImageTexture(0, opacityGrid.getTextureId(), 0, true, 0, GL15.GL_READ_ONLY, GL30.GL_R8UI);
                GL42.glBindImageTexture(1, lightTexA, 0, true, 0, GL15.GL_WRITE_ONLY, GL30.GL_R16F);
                GL20.glUseProgram(seedProgram);
                GL20.glUniform3i(uSeedGridRelOrigin, relOx, relOy, relOz);
                GL43.glDispatchCompute(GROUPS_X, GROUPS_Y, GROUPS_Z);
                GL42.glMemoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);

                GL20.glUseProgram(propagateProgram);
                for (int pass = 0; pass < PROPAGATION_PASSES; pass++) {
                    GL42.glBindImageTexture(1, readTex, 0, true, 0, GL15.GL_READ_ONLY, GL30.GL_R16F);
                    GL42.glBindImageTexture(2, writeTex, 0, true, 0, GL15.GL_WRITE_ONLY, GL30.GL_R16F);
                    GL43.glDispatchCompute(GROUPS_X, GROUPS_Y, GROUPS_Z);
                    GL42.glMemoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
                    int tmp = readTex;
                    readTex = writeTex;
                    writeTex = tmp;
                }
                activeOutputTex = readTex;
                GL42.glMemoryBarrier(GL42.GL_TEXTURE_FETCH_BARRIER_BIT);
            } finally {
                GL42.glBindImageTexture(0, 0, 0, true, 0, GL15.GL_READ_ONLY, GL30.GL_R8UI);
                GL42.glBindImageTexture(1, 0, 0, true, 0, GL15.GL_READ_ONLY, GL30.GL_R16F);
                GL42.glBindImageTexture(2, 0, 0, true, 0, GL15.GL_WRITE_ONLY, GL30.GL_R16F);
            }
        }

        lastFastDispatchNs = now;
        lastLightCount = activeCount;
        lastLightHash = lightHash;
        lastRelOriginX = relOx;
        lastRelOriginY = relOy;
        lastRelOriginZ = relOz;
    }

    private static long computeLightFingerprint(DynamicLightManager manager, int count) {
        long h = 0x9E3779B97F4A7C15L ^ count;
        for (int i = 0; i < count; i++) {
            int qx = (int) Math.floor(manager.getPosX(i) * 16.0);
            int qy = (int) Math.floor(manager.getPosY(i) * 16.0);
            int qz = (int) Math.floor(manager.getPosZ(i) * 16.0);
            int lv = Math.round(manager.getLightLevel(i) * 16.0f);
            h = (h * 31L) ^ ((long) qx * 0x9E3779B1L) ^ ((long) qy * 0x85EBCA77L) ^ ((long) qz * 0xC2B2AE3DL) ^ lv;
        }
        return h;
    }

    public void bindTexturesForSampling() {
        if (!initialized) {
            return;
        }
        int prevActive = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        setActiveTextureUnit(GL13.GL_TEXTURE0 + DYN_LIGHT_TEX_UNIT);
        GL11.glBindTexture(GL12.GL_TEXTURE_3D, activeOutputTex != 0 ? activeOutputTex : lightTexA);
        setActiveTextureUnit(GL13.GL_TEXTURE0 + OPACITY_TEX_UNIT);
        GL11.glBindTexture(GL12.GL_TEXTURE_3D, opacityGrid.getTextureId());
        setActiveTextureUnit(prevActive);
    }

    public void unbindTexturesForSampling() {
        int prevActive = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        setActiveTextureUnit(GL13.GL_TEXTURE0 + DYN_LIGHT_TEX_UNIT);
        GL11.glBindTexture(GL12.GL_TEXTURE_3D, 0);
        setActiveTextureUnit(GL13.GL_TEXTURE0 + OPACITY_TEX_UNIT);
        GL11.glBindTexture(GL12.GL_TEXTURE_3D, 0);
        setActiveTextureUnit(prevActive);
    }

    private static void setActiveTextureUnit(int unit) {
        GlStateManager.setActiveTexture(unit);
        GL13.glActiveTexture(unit);
    }

    public OpacityVolumeGrid getOpacityGrid() {
        return opacityGrid;
    }

    public int getLightTextureId() {
        return activeOutputTex != 0 ? activeOutputTex : lightTexA;
    }

    public void invalidate() {
        opacityGrid.invalidate();
        lastLightCount = -1;
        lastLightHash = 0L;
        lastFastDispatchNs = 0L;
    }

    public void destroy() {
        opacityGrid.destroy();
        if (lightTexA != 0) {
            GL11.glDeleteTextures(lightTexA);
            lightTexA = 0;
        }
        if (lightTexB != 0) {
            GL11.glDeleteTextures(lightTexB);
            lightTexB = 0;
        }
        activeOutputTex = 0;
        if (seedProgram != 0) {
            GL20.glDeleteProgram(seedProgram);
            seedProgram = 0;
        }
        if (propagateProgram != 0) {
            GL20.glDeleteProgram(propagateProgram);
            propagateProgram = 0;
        }
        initialized = false;
        lastLightCount = -1;
        lastLightHash = 0L;
    }

    private static int createLightTexture3D() {
        int tex = GL11.glGenTextures();
        GL11.glBindTexture(GL12.GL_TEXTURE_3D, tex);
        GL42.glTexStorage3D(GL12.GL_TEXTURE_3D, 1, GL30.GL_R16F,
                OpacityVolumeGrid.SIZE_X, OpacityVolumeGrid.SIZE_Y, OpacityVolumeGrid.SIZE_Z);
        GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL12.GL_TEXTURE_WRAP_R, GL12.GL_CLAMP_TO_EDGE);
        GL11.glBindTexture(GL12.GL_TEXTURE_3D, 0);
        return tex;
    }
}
