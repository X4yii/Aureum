package com.aureum.features.dynamiclights;

import com.aureum.engine.EngineConstants;
import com.aureum.engine.backend.gl45.PersistentGlBuffer;
import org.lwjgl.opengl.GL31;
import org.lwjgl.system.MemoryUtil;

public final class UniformLightBuffer {
    public static final int UBO_BINDING = 1;
    public static final int FRAMES_IN_FLIGHT = EngineConstants.FRAMES_IN_FLIGHT;
    public static final int UBO_BYTES = 16 + DynamicLightManager.MAX_LIGHTS * 16 * 2;
    public static final int SLOT_STRIDE_BYTES = (UBO_BYTES + 255) & ~255;
    private static final float INV_15 = 1.0f / 15.0f;

    private final PersistentGlBuffer buffer = new PersistentGlBuffer();
    private final boolean[] slotNeedsZeroWrite = new boolean[FRAMES_IN_FLIGHT];
    private int activeFrameSlot = 0;

    public void initialize() {
        if (buffer.isAllocated()) {
            return;
        }
        long totalBytes = (long) SLOT_STRIDE_BYTES * FRAMES_IN_FLIGHT;
        buffer.allocate(GL31.GL_UNIFORM_BUFFER, totalBytes);
        java.util.Arrays.fill(slotNeedsZeroWrite, true);
    }

    public void beginFrame(int frameSlot) {
        this.activeFrameSlot = Math.floorMod(frameSlot, FRAMES_IN_FLIGHT);
    }

    public long getCurrentSlotByteOffset() {
        return (long) activeFrameSlot * SLOT_STRIDE_BYTES;
    }

    public void upload(DynamicLightManager manager, int camBlockX, int camBlockY, int camBlockZ) {
        if (!buffer.isAllocated()) {
            return;
        }
        int count = manager != null ? Math.min(DynamicLightManager.MAX_LIGHTS, manager.getActiveCount()) : 0;
        if (count == 0 && !slotNeedsZeroWrite[activeFrameSlot]) {
            return;
        }
        long baseAddr = buffer.getMappedAddress() + getCurrentSlotByteOffset();

        MemoryUtil.memPutInt(baseAddr, count);
        MemoryUtil.memPutInt(baseAddr + 4L, 0);
        MemoryUtil.memPutInt(baseAddr + 8L, 0);
        MemoryUtil.memPutInt(baseAddr + 12L, 0);

        int strideArr = DynamicLightManager.MAX_LIGHTS * 16;
        long posBase = baseAddr + 16L;
        long colBase = posBase + strideArr;
        for (int i = 0; i < count; i++) {
            float rx = (float) (manager.getPosX(i) - camBlockX);
            float ry = (float) (manager.getPosY(i) - camBlockY);
            float rz = (float) (manager.getPosZ(i) - camBlockZ);
            float rad = manager.getRadius(i);
            float level = manager.getLightLevel(i);

            long pOff = posBase + (long) i * 16L;
            MemoryUtil.memPutFloat(pOff, rx);
            MemoryUtil.memPutFloat(pOff + 4L, ry);
            MemoryUtil.memPutFloat(pOff + 8L, rz);
            MemoryUtil.memPutFloat(pOff + 12L, rad * rad);

            long cOff = colBase + (long) i * 16L;
            MemoryUtil.memPutFloat(cOff, INV_15);
            MemoryUtil.memPutFloat(cOff + 4L, level);
            MemoryUtil.memPutFloat(cOff + 8L, 0.0f);
            MemoryUtil.memPutFloat(cOff + 12L, 0.0f);
        }
        buffer.flushRange(getCurrentSlotByteOffset(), count > 0 ? UBO_BYTES : 16L);
        slotNeedsZeroWrite[activeFrameSlot] = count > 0;
    }

    public int getBufferId() {
        return buffer.getBufferId();
    }

    public void destroy() {
        buffer.destroy();
    }
}
