package com.aureum.features.dynamiclights;

import com.aureum.engine.EngineConstants;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL44;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Triple-buffered persistent coherent mapped UBO for zero-latency GPU dynamic light updates.
 * Each frame slot writes directly to its own mapped GPU memory range synchronized via FrameSyncManager.
 */
public final class UniformLightBuffer {
    public static final int UBO_BINDING = 1;
    public static final int FRAMES_IN_FLIGHT = EngineConstants.FRAMES_IN_FLIGHT;
    // ivec4 uLightCount (x = count) + 2 * vec4[64] (posRadSq, inv15_level_intensity_rad) = 2064 bytes
    public static final int UBO_BYTES = 16 + DynamicLightManager.MAX_LIGHTS * 16 * 2;
    // Aligned to 256 bytes (maximum GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT across all OpenGL vendors)
    public static final int SLOT_STRIDE_BYTES = (UBO_BYTES + 255) & ~255;
    private static final float INV_15 = 1.0f / 15.0f;

    private int bufferId;
    private ByteBuffer mapped;
    private long mappedAddress;
    private int activeFrameSlot = 0;

    public void initialize() {
        if (bufferId != 0) {
            return;
        }
        int flags = GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
        long totalBytes = (long) SLOT_STRIDE_BYTES * FRAMES_IN_FLIGHT;
        bufferId = GL15.glGenBuffers();
        GL15.glBindBuffer(GL31.GL_UNIFORM_BUFFER, bufferId);
        GL44.glBufferStorage(GL31.GL_UNIFORM_BUFFER, totalBytes, flags);
        mapped = GL30.glMapBufferRange(GL31.GL_UNIFORM_BUFFER, 0L, totalBytes, flags)
                .order(ByteOrder.nativeOrder());
        mappedAddress = MemoryUtil.memAddress(mapped);
        GL15.glBindBuffer(GL31.GL_UNIFORM_BUFFER, 0);
    }

    public void beginFrame(int frameSlot) {
        this.activeFrameSlot = Math.floorMod(frameSlot, FRAMES_IN_FLIGHT);
    }

    public long getCurrentSlotByteOffset() {
        return (long) activeFrameSlot * SLOT_STRIDE_BYTES;
    }

    public void upload(DynamicLightManager manager, int camBlockX, int camBlockY, int camBlockZ) {
        if (bufferId == 0 || mappedAddress == 0L) {
            return;
        }
        int count = manager != null ? Math.min(DynamicLightManager.MAX_LIGHTS, manager.getActiveCount()) : 0;
        int selfLevel = manager != null ? manager.getSelfLightLevel() : 0;
        long baseAddr = mappedAddress + getCurrentSlotByteOffset();

        MemoryUtil.memPutInt(baseAddr, count);
        MemoryUtil.memPutInt(baseAddr + 4, selfLevel);
        MemoryUtil.memPutInt(baseAddr + 8, 0);
        MemoryUtil.memPutInt(baseAddr + 12, 0);

        int strideArr = DynamicLightManager.MAX_LIGHTS * 16;
        long posBase = baseAddr + 16L;
        long colBase = posBase + strideArr;
        for (int i = 0; i < count; i++) {
            float rx = (float) (manager.getPosX(i) - camBlockX);
            float ry = (float) (manager.getPosY(i) - camBlockY);
            float rz = (float) (manager.getPosZ(i) - camBlockZ);
            float rad = manager.getRadius(i);
            float intensity = manager.getIntensity(i);
            float level = manager.getLightLevel(i);

            long pOff = posBase + (long) i * 16L;
            MemoryUtil.memPutFloat(pOff, rx);
            MemoryUtil.memPutFloat(pOff + 4, ry);
            MemoryUtil.memPutFloat(pOff + 8, rz);
            MemoryUtil.memPutFloat(pOff + 12, rad * rad);

            long cOff = colBase + (long) i * 16L;
            MemoryUtil.memPutFloat(cOff, INV_15);
            MemoryUtil.memPutFloat(cOff + 4, level);
            MemoryUtil.memPutFloat(cOff + 8, intensity);
            MemoryUtil.memPutFloat(cOff + 12, rad);
        }
    }

    public int getBufferId() {
        return bufferId;
    }

    public void destroy() {
        if (bufferId != 0) {
            GL15.glBindBuffer(GL31.GL_UNIFORM_BUFFER, bufferId);
            GL15.glUnmapBuffer(GL31.GL_UNIFORM_BUFFER);
            GL15.glBindBuffer(GL31.GL_UNIFORM_BUFFER, 0);
            GL15.glDeleteBuffers(bufferId);
            bufferId = 0;
        }
        mapped = null;
        mappedAddress = 0L;
    }
}
