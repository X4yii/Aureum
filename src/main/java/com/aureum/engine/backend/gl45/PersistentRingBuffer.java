package com.aureum.engine.backend.gl45;

import com.aureum.AureumMod;
import com.aureum.engine.EngineConstants;
import org.lwjgl.system.MemoryUtil;

public final class PersistentRingBuffer {
    public static final int FRAMES_IN_FLIGHT = EngineConstants.FRAMES_IN_FLIGHT;
    public static final int COMMAND_STRIDE_BYTES = 20;
    public static final int META_STRIDE_BYTES = 16;
    public static final int MAX_COMMANDS_PER_FRAME = 1 << 20;

    private PersistentGlBuffer cmdBuffer = new PersistentGlBuffer();
    private PersistentGlBuffer metaBuffer = new PersistentGlBuffer();
    private int maxCommandsPerFrame;
    private int maxCommandsCap = MAX_COMMANDS_PER_FRAME;
    private int activeFrameSlot = 0;

    public PersistentRingBuffer(int maxCommandsPerFrame) {
        this.maxCommandsPerFrame = Math.min(MAX_COMMANDS_PER_FRAME, Math.max(1024, maxCommandsPerFrame));
    }

    public void initialize() {
        allocateBuffers(maxCommandsPerFrame);
    }

    private void allocateBuffers(int capacityPerFrame) {
        long cmdTotalBytes = (long) capacityPerFrame * COMMAND_STRIDE_BYTES * FRAMES_IN_FLIGHT;
        long metaTotalBytes = (long) capacityPerFrame * META_STRIDE_BYTES * FRAMES_IN_FLIGHT;
        PersistentGlBuffer newCmd = new PersistentGlBuffer();
        PersistentGlBuffer newMeta = new PersistentGlBuffer();
        try {
            newCmd.allocate(cmdTotalBytes);
            newMeta.allocate(metaTotalBytes);
        } catch (RuntimeException e) {
            newCmd.destroy();
            newMeta.destroy();
            throw e;
        }
        PersistentGlBuffer oldCmd = this.cmdBuffer;
        PersistentGlBuffer oldMeta = this.metaBuffer;
        this.cmdBuffer = newCmd;
        this.metaBuffer = newMeta;
        this.maxCommandsPerFrame = capacityPerFrame;
        oldCmd.destroy();
        oldMeta.destroy();
    }

    public void setMaxCommandsCap(int cap) {
        this.maxCommandsCap = Math.min(MAX_COMMANDS_PER_FRAME, Math.max(Math.max(1024, maxCommandsPerFrame), cap));
    }

    public int getMaxCommandsCap() {
        return maxCommandsCap;
    }

    public boolean canGrow() {
        return maxCommandsPerFrame < maxCommandsCap;
    }

    public void grow(int minCommandsPerFrame) {
        if (minCommandsPerFrame <= maxCommandsPerFrame || !canGrow()) {
            return;
        }
        int next = Math.min(maxCommandsCap, Math.max(minCommandsPerFrame, maxCommandsPerFrame * 2));
        try {
            allocateBuffers(next);
        } catch (RuntimeException e) {
            AureumMod.LOGGER.error("Failed growing PersistentRingBuffer to {} commands; keeping current capacity ({}).",
                    next, maxCommandsPerFrame, e);
        }
    }

    public void beginFrame(int frameSlot) {
        this.activeFrameSlot = Math.floorMod(frameSlot, FRAMES_IN_FLIGHT);
    }

    public boolean writeDrawCommand(
            int commandIndex,
            int indexCount,
            int firstIndex,
            int baseVertex,
            int originX, int originY, int originZ, int flags
    ) {
        if (commandIndex < 0 || commandIndex >= maxCommandsPerFrame
                || !cmdBuffer.isAllocated() || !metaBuffer.isAllocated()) {
            return false;
        }
        int baseInstance = activeFrameSlot * maxCommandsPerFrame + commandIndex;
        long cmdAddr = cmdBuffer.getMappedAddress() + (long) baseInstance * COMMAND_STRIDE_BYTES;

        MemoryUtil.memPutInt(cmdAddr, indexCount);
        MemoryUtil.memPutInt(cmdAddr + 4L, 1);
        MemoryUtil.memPutInt(cmdAddr + 8L, firstIndex);
        MemoryUtil.memPutInt(cmdAddr + 12L, baseVertex);
        MemoryUtil.memPutInt(cmdAddr + 16L, baseInstance);

        long metaAddr = metaBuffer.getMappedAddress() + (long) baseInstance * META_STRIDE_BYTES;
        MemoryUtil.memPutInt(metaAddr, originX);
        MemoryUtil.memPutInt(metaAddr + 4L, originY);
        MemoryUtil.memPutInt(metaAddr + 8L, originZ);
        MemoryUtil.memPutInt(metaAddr + 12L, flags);
        return true;
    }

    public void flushCommands(int startCommand, int commandCount) {
        if (commandCount <= 0) {
            return;
        }
        long baseIndex = (long) activeFrameSlot * maxCommandsPerFrame + startCommand;
        cmdBuffer.flushRange(baseIndex * COMMAND_STRIDE_BYTES, (long) commandCount * COMMAND_STRIDE_BYTES);
        metaBuffer.flushRange(baseIndex * META_STRIDE_BYTES, (long) commandCount * META_STRIDE_BYTES);
    }

    public long commandByteOffset(int commandIndex) {
        return (long) (activeFrameSlot * maxCommandsPerFrame + commandIndex) * COMMAND_STRIDE_BYTES;
    }

    public int getBaseOutputSlot(int commandIndex) {
        return activeFrameSlot * maxCommandsPerFrame + commandIndex;
    }

    public int getCmdBufferId() {
        return cmdBuffer.getBufferId();
    }

    public int getMetaBufferId() {
        return metaBuffer.getBufferId();
    }

    public int getMaxCommandsPerFrame() {
        return maxCommandsPerFrame;
    }

    public void destroy() {
        cmdBuffer.destroy();
        metaBuffer.destroy();
    }
}
