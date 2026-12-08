package com.aureum.engine.backend.gl45;

import com.aureum.AureumMod;

import java.nio.IntBuffer;

public final class TranslucentIndexRingBuffer {
    public static final int FRAMES_IN_FLIGHT = PersistentRingBuffer.FRAMES_IN_FLIGHT;
    private static final int INITIAL_INDICES_PER_FRAME = 262_144;
    public static final int MAX_INDICES_PER_FRAME = Math.min(16_777_216, Integer.MAX_VALUE / (Integer.BYTES * FRAMES_IN_FLIGHT));

    private PersistentGlBuffer buffer = new PersistentGlBuffer();
    private int maxIndicesPerFrame;
    private int maxIndicesCap = MAX_INDICES_PER_FRAME;
    private IntBuffer mappedInts;
    private int activeFrameSlot = 0;
    private int frameCursor = 0;

    public TranslucentIndexRingBuffer() {
        this(INITIAL_INDICES_PER_FRAME);
    }

    public TranslucentIndexRingBuffer(int maxIndicesPerFrame) {
        this.maxIndicesPerFrame = Math.min(MAX_INDICES_PER_FRAME, Math.max(6144, maxIndicesPerFrame));
    }

    public void initialize() {
        allocateBuffer(maxIndicesPerFrame);
    }

    private void allocateBuffer(int capacityPerFrame) {
        long totalBytes = (long) capacityPerFrame * Integer.BYTES * FRAMES_IN_FLIGHT;
        PersistentGlBuffer nextBuf = new PersistentGlBuffer();
        try {
            nextBuf.allocate(totalBytes);
        } catch (RuntimeException e) {
            nextBuf.destroy();
            throw e;
        }
        PersistentGlBuffer oldBuf = this.buffer;
        this.buffer = nextBuf;
        this.mappedInts = nextBuf.getMappedBuffer().asIntBuffer();
        this.maxIndicesPerFrame = capacityPerFrame;
        oldBuf.destroy();
    }

    public void beginFrame(int frameSlot) {
        this.activeFrameSlot = Math.floorMod(frameSlot, FRAMES_IN_FLIGHT);
        this.frameCursor = 0;
    }

    public void setMaxIndicesCap(int cap) {
        this.maxIndicesCap = Math.min(MAX_INDICES_PER_FRAME, Math.max(Math.max(6144, maxIndicesPerFrame), cap));
    }

    public int getMaxIndicesCap() {
        return maxIndicesCap;
    }

    public boolean canGrow() {
        return maxIndicesPerFrame < maxIndicesCap;
    }

    public void grow(int minIndicesPerFrame) {
        if (minIndicesPerFrame <= maxIndicesPerFrame || !canGrow()) {
            return;
        }
        int next = (int) Math.min(maxIndicesCap, Math.max((long) minIndicesPerFrame, (long) maxIndicesPerFrame * 2L));
        try {
            allocateBuffer(next);
        } catch (RuntimeException e) {
            AureumMod.LOGGER.error("Failed growing TranslucentIndexRingBuffer to {} indices; keeping current capacity ({}).",
                    next, maxIndicesPerFrame, e);
        }
    }

    public int writeSlice(int[] indices, int count) {
        if (count <= 0 || indices == null || count > indices.length || mappedInts == null || !buffer.isAllocated()) {
            return -1;
        }
        if ((long) frameCursor + count > maxIndicesPerFrame) {
            return -1;
        }
        long globalStartLong = (long) activeFrameSlot * maxIndicesPerFrame + frameCursor;
        if (globalStartLong + count > mappedInts.capacity()) {
            return -1;
        }
        int globalStart = (int) globalStartLong;
        mappedInts.put(globalStart, indices, 0, count);
        frameCursor += count;
        return globalStart;
    }

    public void flushFrame() {
        if (frameCursor <= 0) {
            return;
        }
        long startByte = (long) activeFrameSlot * maxIndicesPerFrame * Integer.BYTES;
        buffer.flushRange(startByte, (long) frameCursor * Integer.BYTES);
    }

    public int getIboId() {
        return buffer.getBufferId();
    }

    public int getMaxIndicesPerFrame() {
        return maxIndicesPerFrame;
    }

    public int getUsedIndicesThisFrame() {
        return frameCursor;
    }

    public void destroy() {
        buffer.destroy();
        mappedInts = null;
    }
}
