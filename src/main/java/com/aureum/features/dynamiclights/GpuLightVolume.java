package com.aureum.features.dynamiclights;

import com.aureum.config.EngineConfig;
import com.aureum.engine.EngineConstants;
import com.aureum.engine.backend.GLStateTracker;
import com.aureum.engine.backend.gl45.GlShaderUtils;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.GlStateManager;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

public final class GpuLightVolume {
    public static final int DYN_LIGHT_TEX_UNIT = 2;
    public static final int OPACITY_TEX_UNIT = 3;
    public static final int READBACK_SLOTS = EngineConstants.FRAMES_IN_FLIGHT;
    private static final int GROUP_SIZE = 4;
    private static final int GROUPS_X = OpacityVolumeGrid.SIZE_X / GROUP_SIZE;
    private static final int GROUPS_Y = OpacityVolumeGrid.SIZE_Y / GROUP_SIZE;
    private static final int GROUPS_Z = OpacityVolumeGrid.SIZE_Z / GROUP_SIZE;
    private static final int PROPAGATION_PASSES_MAX = 14;
    private static final long REALTIME_MODE_INTERVAL_NS = 25_000_000L;
    private static final long FAST_MODE_INTERVAL_NS = 100_000_000L;
    private static final int EMERGENCY_SHIFT_BLOCKS = 8;

    public enum SyncOutcome {
        READY,
        PENDING,
        FAILED
    }

    private final OpacityVolumeGrid opacityGrid = new OpacityVolumeGrid();

    private int seedProgram = 0;
    private int uSeedGridRelOrigin = -1;
    private int propagateProgram = 0;
    private int uWriteReadback = -1;
    private int uReadbackBase = -1;
    private int lightTexA = 0;
    private int lightTexB = 0;
    private int activeOutputTex = 0;
    private boolean initialized = false;

    private int readbackBufferId = 0;
    private long readbackMappedAddr = 0L;
    private final int[] slotOriginX = new int[READBACK_SLOTS];
    private final int[] slotOriginY = new int[READBACK_SLOTS];
    private final int[] slotOriginZ = new int[READBACK_SLOTS];
    private final long[] slotFence = new long[READBACK_SLOTS];
    private final long[] slotGen = new long[READBACK_SLOTS];
    private long nextSlotGen = 1L;
    private long lastReadyGen = 0L;
    private int writeSlot = 0;
    private int lastReadySlot = -1;
    private boolean hasPendingReadbackFence = false;

    private long lastDispatchNs = 0L;
    private int lastLightCount = -1;
    private long lastLightHash = 0L;
    private int lastGridOriginX = Integer.MIN_VALUE;
    private int lastGridOriginY = Integer.MIN_VALUE;
    private int lastGridOriginZ = Integer.MIN_VALUE;

    public static SyncOutcome classifySyncStatus(int status) {
        if (status == GL32.GL_ALREADY_SIGNALED || status == GL32.GL_CONDITION_SATISFIED) {
            return SyncOutcome.READY;
        }
        if (status == GL32.GL_TIMEOUT_EXPIRED) {
            return SyncOutcome.PENDING;
        }
        return SyncOutcome.FAILED;
    }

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
            uWriteReadback = GL20.glGetUniformLocation(propagateProgram, "uWriteReadback");
            uReadbackBase = GL20.glGetUniformLocation(propagateProgram, "uReadbackBase");

            initReadbackBuffer();
            initialized = true;
        } catch (Throwable t) {
            destroy();
            throw t;
        }
    }

    private void initReadbackBuffer() {
        GLCapabilities caps = GL.getCapabilities();
        boolean supportsStorage = caps != null && (caps.OpenGL44 || caps.GL_ARB_buffer_storage);
        if (!supportsStorage) {
            return;
        }
        long totalBytes = (long) READBACK_SLOTS * OpacityVolumeGrid.VOXEL_COUNT * 4L;
        int buf = GL15.glGenBuffers();
        if (buf == 0) {
            return;
        }
        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, buf);
        try {
            int storageFlags = GL30.GL_MAP_READ_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
            GL44.glBufferStorage(GL43.GL_SHADER_STORAGE_BUFFER, totalBytes, storageFlags);
            ByteBuffer mapped = GL30.glMapBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, 0L, totalBytes, storageFlags, null);
            if (mapped == null) {
                GL15.glDeleteBuffers(buf);
                return;
            }
            readbackBufferId = buf;
            readbackMappedAddr = MemoryUtil.memAddress(mapped);
        } finally {
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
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
        pollCompletedReadbacks();
        int activeCount = manager.getActiveCount();
        if (activeCount <= 0) {
            lastLightCount = 0;
            lastLightHash = 0L;
            lastReadySlot = -1;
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
        int targetSlot = (readbackBufferId != 0 && readbackMappedAddr != 0L) ? selectWritableReadbackSlot() : -1;
        boolean doReadback = targetSlot >= 0;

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
                if (doReadback) {
                    GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 3, readbackBufferId);
                    if (uReadbackBase >= 0) {
                        GL30.glUniform1ui(uReadbackBase, targetSlot * OpacityVolumeGrid.VOXEL_COUNT);
                    }
                }
                for (int pass = 0; pass < passes; pass++) {
                    boolean writeThisPass = doReadback && (pass == passes - 1);
                    if (uWriteReadback >= 0) {
                        GL20.glUniform1i(uWriteReadback, writeThisPass ? 1 : 0);
                    }
                    GL42.glBindImageTexture(1, readTex, 0, true, 0, GL15.GL_READ_ONLY, GL30.GL_R16F);
                    GL42.glBindImageTexture(2, writeTex, 0, true, 0, GL15.GL_WRITE_ONLY, GL30.GL_R16F);
                    GL43.glDispatchCompute(GROUPS_X, GROUPS_Y, GROUPS_Z);
                    GL42.glMemoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
                    int tmp = readTex;
                    readTex = writeTex;
                    writeTex = tmp;
                }
                activeOutputTex = readTex;
                int finalBarrier = GL42.GL_TEXTURE_FETCH_BARRIER_BIT;
                if (doReadback) {
                    finalBarrier |= GL44.GL_CLIENT_MAPPED_BUFFER_BARRIER_BIT;
                }
                GL42.glMemoryBarrier(finalBarrier);
                if (doReadback) {
                    long fence = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
                    if (fence != 0L) {
                        GL11.glFlush();
                        slotOriginX[targetSlot] = gridOx;
                        slotOriginY[targetSlot] = gridOy;
                        slotOriginZ[targetSlot] = gridOz;
                        slotGen[targetSlot] = nextSlotGen++;
                        slotFence[targetSlot] = fence;
                        hasPendingReadbackFence = true;
                        writeSlot = (targetSlot + 1) % READBACK_SLOTS;
                    }
                }
            } finally {
                GL42.glBindImageTexture(0, 0, 0, true, 0, GL15.GL_READ_ONLY, GL30.GL_R8UI);
                GL42.glBindImageTexture(1, 0, 0, true, 0, GL15.GL_READ_ONLY, GL30.GL_R16F);
                GL42.glBindImageTexture(2, 0, 0, true, 0, GL15.GL_WRITE_ONLY, GL30.GL_R16F);
                if (doReadback) {
                    GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 3, 0);
                }
                GL30.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, UniformLightBuffer.UBO_BINDING, 0);
                GL15.glBindBuffer(GL31.GL_UNIFORM_BUFFER, 0);
            }
        }

        lastDispatchNs = now;
        lastLightCount = activeCount;
        lastLightHash = lightHash;
        lastGridOriginX = gridOx;
        lastGridOriginY = gridOy;
        lastGridOriginZ = gridOz;
    }

    private int selectWritableReadbackSlot() {
        for (int i = 0; i < READBACK_SLOTS; i++) {
            int candidate = (writeSlot + i) % READBACK_SLOTS;
            if (slotFence[candidate] == 0L && candidate != lastReadySlot) {
                return candidate;
            }
        }
        return -1;
    }

    private void pollCompletedReadbacks() {
        if (!hasPendingReadbackFence) {
            return;
        }
        boolean anyStillPending = false;
        for (int i = 0; i < READBACK_SLOTS; i++) {
            int s = (writeSlot + i) % READBACK_SLOTS;
            long fence = slotFence[s];
            if (fence == 0L) {
                continue;
            }
            int status = GL32.glClientWaitSync(fence, 0, 0L);
            SyncOutcome outcome = classifySyncStatus(status);
            if (outcome == SyncOutcome.READY) {
                GL32.glDeleteSync(fence);
                slotFence[s] = 0L;
                if (slotGen[s] > lastReadyGen) {
                    lastReadySlot = s;
                    lastReadyGen = slotGen[s];
                }
            } else if (outcome == SyncOutcome.FAILED) {
                GL32.glDeleteSync(fence);
                slotFence[s] = 0L;
                slotGen[s] = 0L;
            } else {
                anyStillPending = true;
            }
        }
        hasPendingReadbackFence = anyStillPending;
    }

    public int sampleReadbackLightmapCoord(double worldX, double worldY, double worldZ, boolean smoothLight) {
        if (!initialized || readbackMappedAddr == 0L || lastLightCount <= 0) {
            return 0;
        }
        if (hasPendingReadbackFence) {
            pollCompletedReadbacks();
        }
        int slot = lastReadySlot;
        if (slot < 0) {
            return 0;
        }
        int idx = computeReadbackIndex(worldX, worldY, worldZ, slotOriginX[slot], slotOriginY[slot], slotOriginZ[slot]);
        if (idx < 0) {
            return 0;
        }
        long byteOffset = ((long) slot * OpacityVolumeGrid.VOXEL_COUNT + idx) * 4L;
        int raw = MemoryUtil.memGetInt(readbackMappedAddr + byteOffset);
        return clampAndQuantizeReadback(raw, smoothLight);
    }

    public static int computeReadbackIndex(
            double worldX, double worldY, double worldZ,
            int originX, int originY, int originZ
    ) {
        if (!Double.isFinite(worldX) || !Double.isFinite(worldY) || !Double.isFinite(worldZ)) {
            return -1;
        }
        double lxD = Math.floor(worldX) - (double) originX;
        double lyD = Math.floor(worldY) - (double) originY;
        double lzD = Math.floor(worldZ) - (double) originZ;
        if (lxD < 0.0 || lxD >= OpacityVolumeGrid.SIZE_X
                || lyD < 0.0 || lyD >= OpacityVolumeGrid.SIZE_Y
                || lzD < 0.0 || lzD >= OpacityVolumeGrid.SIZE_Z) {
            return -1;
        }
        int lx = (int) lxD;
        int ly = (int) lyD;
        int lz = (int) lzD;
        return (lz * OpacityVolumeGrid.SIZE_Y + ly) * OpacityVolumeGrid.SIZE_X + lx;
    }

    public static int clampAndQuantizeReadback(int rawCoord, boolean smoothLight) {
        int clamped = Math.max(0, Math.min(240, rawCoord));
        if (!smoothLight) {
            return (clamped >> 4) << 4;
        }
        return clamped;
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
        for (int i = 0; i < READBACK_SLOTS; i++) {
            if (slotFence[i] != 0L) {
                GL32.glDeleteSync(slotFence[i]);
                slotFence[i] = 0L;
            }
            slotGen[i] = 0L;
        }
        hasPendingReadbackFence = false;
        lastLightCount = -1;
        lastLightHash = 0L;
        lastDispatchNs = 0L;
        lastGridOriginX = Integer.MIN_VALUE;
        lastGridOriginY = Integer.MIN_VALUE;
        lastGridOriginZ = Integer.MIN_VALUE;
        lastReadySlot = -1;
        lastReadyGen = 0L;
        writeSlot = 0;
    }

    public void destroy() {
        for (int i = 0; i < READBACK_SLOTS; i++) {
            if (slotFence[i] != 0L) {
                GL32.glDeleteSync(slotFence[i]);
                slotFence[i] = 0L;
            }
        }
        hasPendingReadbackFence = false;
        lastReadySlot = -1;
        writeSlot = 0;
        if (readbackBufferId != 0) {
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, readbackBufferId);
            GL15.glUnmapBuffer(GL43.GL_SHADER_STORAGE_BUFFER);
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
            GL15.glDeleteBuffers(readbackBufferId);
            readbackBufferId = 0;
            readbackMappedAddr = 0L;
        }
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
