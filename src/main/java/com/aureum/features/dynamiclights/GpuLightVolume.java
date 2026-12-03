package com.aureum.features.dynamiclights;

import com.aureum.config.EngineConfig;
import com.aureum.engine.backend.GLStateTracker;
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
    private static final int PROPAGATION_PASSES_MAX = 14;
    private static final long REALTIME_MODE_INTERVAL_NS = 25_000_000L;
    private static final long FAST_MODE_INTERVAL_NS = 100_000_000L;
    private static final int EMERGENCY_SHIFT_BLOCKS = 8;

    private final OpacityVolumeGrid opacityGrid = new OpacityVolumeGrid();

    private int seedProgram = 0;
    private int uSeedGridRelOrigin = -1;
    private int propagateProgram = 0;
    private int lightTexA = 0;
    private int lightTexB = 0;
    private int activeOutputTex = 0;
    private boolean initialized = false;

    private long lastDispatchNs = 0L;
    private int lastLightCount = -1;
    private long lastLightHash = 0L;
    private int lastGridOriginX = Integer.MIN_VALUE;
    private int lastGridOriginY = Integer.MIN_VALUE;
    private int lastGridOriginZ = Integer.MIN_VALUE;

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
            EngineConfig.DynamicLightMode mode
    ) {
        if (mode == EngineConfig.DynamicLightMode.OFF) {
            if (opacityGrid.isValid()) {
                invalidate();
            }
            lastLightCount = 0;
            lastLightHash = 0L;
            return;
        }
        if (!initialized || world == null || manager == null) {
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

        long now = System.nanoTime();
        long minIntervalNs = mode == EngineConfig.DynamicLightMode.FAST
                ? FAST_MODE_INTERVAL_NS
                : REALTIME_MODE_INTERVAL_NS;
        int targetOx = camBlockX - OpacityVolumeGrid.HALF_X;
        int targetOy = camBlockY - OpacityVolumeGrid.HALF_Y;
        int targetOz = camBlockZ - OpacityVolumeGrid.HALF_Z;
        boolean emergencyShift = lastGridOriginX == Integer.MIN_VALUE
                || Math.abs(targetOx - lastGridOriginX) >= EMERGENCY_SHIFT_BLOCKS
                || Math.abs(targetOy - lastGridOriginY) >= EMERGENCY_SHIFT_BLOCKS
                || Math.abs(targetOz - lastGridOriginZ) >= EMERGENCY_SHIFT_BLOCKS;

        if (lastLightCount > 0 && !emergencyShift && (now - lastDispatchNs) < minIntervalNs) {
            return;
        }

        boolean opacityUpdated = opacityGrid.updateForCamera(world, camBlockX, camBlockY, camBlockZ);
        int gridOx = opacityGrid.getOriginX();
        int gridOy = opacityGrid.getOriginY();
        int gridOz = opacityGrid.getOriginZ();
        int relOx = gridOx - camBlockX;
        int relOy = gridOy - camBlockY;
        int relOz = gridOz - camBlockZ;
        long lightHash = computeLightFingerprint(manager, activeCount);

        boolean stateChanged = opacityUpdated
                || activeCount != lastLightCount
                || lightHash != lastLightHash
                || gridOx != lastGridOriginX
                || gridOy != lastGridOriginY
                || gridOz != lastGridOriginZ;

        if (!stateChanged) {
            return;
        }

        int passes = computePropagationPasses(manager, activeCount);

        int readTex = lightTexA;
        int writeTex = lightTexB;
        try (var ignored = GLStateTracker.pushComputeState()) {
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
                for (int pass = 0; pass < passes; pass++) {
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

        lastDispatchNs = now;
        lastLightCount = activeCount;
        lastLightHash = lightHash;
        lastGridOriginX = gridOx;
        lastGridOriginY = gridOy;
        lastGridOriginZ = gridOz;
    }

    public static int computePropagationPasses(DynamicLightManager manager, int count) {
        float maxLevel = 0.0f;
        for (int i = 0; i < count; i++) {
            float lv = manager.getLightLevel(i);
            if (lv > maxLevel) {
                maxLevel = lv;
            }
        }
        int needed = (int) Math.ceil(maxLevel);
        return Math.max(4, Math.min(PROPAGATION_PASSES_MAX, needed));
    }

    private static long computeLightFingerprint(DynamicLightManager manager, int count) {
        long h = 0x9E3779B97F4A7C15L ^ count;
        for (int i = 0; i < count; i++) {
            int qx = (int) Math.floor(manager.getPosX(i) * 4.0);
            int qy = (int) Math.floor(manager.getPosY(i) * 4.0);
            int qz = (int) Math.floor(manager.getPosZ(i) * 4.0);
            int lv = Math.round(manager.getLightLevel(i) * 4.0f);
            h = (h * 31L) ^ ((long) qx * 0x9E3779B1L) ^ ((long) qy * 0x85EBCA77L) ^ ((long) qz * 0xC2B2AE3DL) ^ lv;
        }
        return h;
    }

    public void bindTexturesForSampling() {
        if (!initialized) {
            return;
        }
        setActiveTextureUnit(GL13.GL_TEXTURE0 + DYN_LIGHT_TEX_UNIT);
        GL11.glBindTexture(GL12.GL_TEXTURE_3D, activeOutputTex != 0 ? activeOutputTex : lightTexA);
        setActiveTextureUnit(GL13.GL_TEXTURE0 + OPACITY_TEX_UNIT);
        GL11.glBindTexture(GL12.GL_TEXTURE_3D, opacityGrid.getTextureId());
        setActiveTextureUnit(GL13.GL_TEXTURE0);
    }

    public void unbindTexturesForSampling() {
        setActiveTextureUnit(GL13.GL_TEXTURE0 + DYN_LIGHT_TEX_UNIT);
        GL11.glBindTexture(GL12.GL_TEXTURE_3D, 0);
        setActiveTextureUnit(GL13.GL_TEXTURE0 + OPACITY_TEX_UNIT);
        GL11.glBindTexture(GL12.GL_TEXTURE_3D, 0);
        setActiveTextureUnit(GL13.GL_TEXTURE0);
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
        lastDispatchNs = 0L;
        lastGridOriginX = Integer.MIN_VALUE;
        lastGridOriginY = Integer.MIN_VALUE;
        lastGridOriginZ = Integer.MIN_VALUE;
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
        lastDispatchNs = 0L;
        lastGridOriginX = Integer.MIN_VALUE;
        lastGridOriginY = Integer.MIN_VALUE;
        lastGridOriginZ = Integer.MIN_VALUE;
    }

    private static int createLightTexture3D() {
        int tex = GL11.glGenTextures();
        setActiveTextureUnit(GL13.GL_TEXTURE0);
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
