package com.aureum.engine.backend.gl45;

import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL44;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;

/**
 * Triple-buffered persistent coherent ring EBO for back-to-front sorted translucent indices.
 * Eliminates per-section EBO allocations, glBufferData uploads, and per-section memory barriers.
 */
public final class TranslucentIndexRingBuffer {
    public static final int FRAMES_IN_FLIGHT = PersistentRingBuffer.FRAMES_IN_FLIGHT;
    private static final int INITIAL_INDICES_PER_FRAME = 262_144;

    private int maxIndicesPerFrame;
    private int iboId;
    private ByteBuffer mappedBytes;
    private IntBuffer mappedInts;
    private int activeFrameSlot = 0;
    private int frameCursor = 0;

    public TranslucentIndexRingBuffer() {
        this(INITIAL_INDICES_PER_FRAME);
    }

    public TranslucentIndexRingBuffer(int maxIndicesPerFrame) {
        this.maxIndicesPerFrame = Math.max(6144, maxIndicesPerFrame);
    }

    public void initialize() {
        allocateBuffer(maxIndicesPerFrame);
    }

    private void allocateBuffer(int capacityPerFrame) {
        int flags = GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
        long totalBytes = (long) capacityPerFrame * Integer.BYTES * FRAMES_IN_FLIGHT;
        iboId = GL15.glGenBuffers();
        GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, iboId);
        GL44.glBufferStorage(GL15.GL_ELEMENT_ARRAY_BUFFER, totalBytes, flags);
        mappedBytes = GL30.glMapBufferRange(GL15.GL_ELEMENT_ARRAY_BUFFER, 0L, totalBytes, flags);
        mappedInts = mappedBytes.order(ByteOrder.nativeOrder()).asIntBuffer();
        GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
        this.maxIndicesPerFrame = capacityPerFrame;
    }

    public void beginFrame(int frameSlot) {
        this.activeFrameSlot = Math.floorMod(frameSlot, FRAMES_IN_FLIGHT);
        this.frameCursor = 0;
    }

    public void grow(int minIndicesPerFrame) {
        if (minIndicesPerFrame <= maxIndicesPerFrame) {
            return;
        }
        destroyBuffer();
        int next = Math.max(minIndicesPerFrame, maxIndicesPerFrame * 2);
        allocateBuffer(next);
    }

    /**
     * Copies {@code count} indices into the current frame's ring slice and returns the global
     * {@code firstIndex} offset (in elements), or {@code -1} if the frame slice is full.
     */
    public int writeSlice(int[] indices, int count) {
        if (count <= 0 || indices == null || count > indices.length) {
            return -1;
        }
        if (frameCursor + count > maxIndicesPerFrame) {
            return -1;
        }
        int globalStart = activeFrameSlot * maxIndicesPerFrame + frameCursor;
        mappedInts.put(globalStart, indices, 0, count);
        frameCursor += count;
        return globalStart;
    }

    public int getIboId() {
        return iboId;
    }

    public int getMaxIndicesPerFrame() {
        return maxIndicesPerFrame;
    }

    public int getUsedIndicesThisFrame() {
        return frameCursor;
    }

    private void destroyBuffer() {
        if (iboId != 0) {
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, iboId);
            GL15.glUnmapBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER);
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
            GL15.glDeleteBuffers(iboId);
            iboId = 0;
        }
        mappedBytes = null;
        mappedInts = null;
    }

    public void destroy() {
        destroyBuffer();
    }
}
