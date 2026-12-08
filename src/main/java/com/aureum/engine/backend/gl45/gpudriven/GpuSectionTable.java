package com.aureum.engine.backend.gl45.gpudriven;

import com.aureum.engine.meshing.FacingBucket;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL44;
import org.lwjgl.opengl.GL45;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.MemoryUtil;

import java.nio.IntBuffer;
import java.util.Arrays;

public final class GpuSectionTable {
    public static final int INTS_PER_RECORD = GpuCullMath.SECTION_RECORD_STRIDE_BYTES / 4;
    public static final int INITIAL_CAPACITY = 4096;
    public static final int MAX_CAPACITY = 2_097_152;
    private static final int SAFE_BIND_TARGET = GL31.GL_COPY_WRITE_BUFFER;

    private int[] cpuMirror;
    private boolean[] dirtyFlags;
    private boolean[] slotAllocated;
    private final IntArrayList dirtySlots = new IntArrayList(256);
    private int[] freeStack;
    private int freeTop = 0;
    private int nextFreshSlot = 0;
    private int activeCount = 0;
    private int capacity;

    private final IntArrayList deferredFreeSlots = new IntArrayList(256);
    private final LongArrayList deferredFreeFrames = new LongArrayList(256);
    private final IntArrayList deferredDeleteBuffers = new IntArrayList(4);
    private final LongArrayList deferredDeleteFrames = new LongArrayList(4);

    private int bufferId = 0;
    private int gpuCapacity = 0;
    private boolean glInitialized = false;
    private boolean useDsa = false;
    private boolean supportsStorage = false;
    private boolean fullUploadNeeded = true;

    public GpuSectionTable() {
        this(INITIAL_CAPACITY);
    }

    public GpuSectionTable(int initialCapacity) {
        int cap = Math.max(16, Math.min(MAX_CAPACITY, initialCapacity));
        this.capacity = cap;
        this.cpuMirror = new int[cap * INTS_PER_RECORD];
        this.dirtyFlags = new boolean[cap];
        this.slotAllocated = new boolean[cap];
        this.freeStack = new int[Math.min(cap, 1024)];
    }

    public boolean initializeGl() {
        if (glInitialized) {
            return true;
        }
        GLCapabilities caps = GL.getCapabilities();
        this.useDsa = caps != null && (caps.OpenGL45 || caps.GL_ARB_direct_state_access);
        this.supportsStorage = caps != null && (caps.OpenGL44 || caps.GL_ARB_buffer_storage);
        int id = createGpuBuffer((long) capacity * GpuCullMath.SECTION_RECORD_STRIDE_BYTES);
        if (id == 0) {
            return false;
        }
        this.bufferId = id;
        this.gpuCapacity = capacity;
        this.glInitialized = true;
        this.fullUploadNeeded = true;
        return true;
    }

    public boolean isGlInitialized() {
        return glInitialized && bufferId != 0;
    }

    public int getBufferId() {
        return bufferId;
    }

    public int getCapacity() {
        return capacity;
    }

    public int getActiveCount() {
        return activeCount;
    }

    public int getHighWaterSlot() {
        return nextFreshSlot;
    }

    public int getPendingDirtyCount() {
        return dirtySlots.size();
    }

    public int getPendingDeferredFreeCount() {
        return deferredFreeSlots.size();
    }

    public int allocateSlot() {
        int slot;
        if (freeTop > 0) {
            slot = freeStack[--freeTop];
        } else {
            if (nextFreshSlot >= capacity) {
                if (!growCapacity(capacity * 2)) {
                    return -1;
                }
            }
            slot = nextFreshSlot++;
        }
        slotAllocated[slot] = true;
        activeCount++;
        return slot;
    }

    public void writeRecord(
            int slotId,
            int originX, int originY, int originZ,
            int baseVertex,
            int aabbMinPacked, int aabbMaxPacked,
            int[] bucketCounts,
            int maxCommands
    ) {
        if (slotId < 0 || slotId >= capacity) {
            throw new IllegalArgumentException("Invalid GPU section record slot: " + slotId);
        }
        int base = slotId * INTS_PER_RECORD;
        cpuMirror[base] = originX;
        cpuMirror[base + 1] = originY;
        cpuMirror[base + 2] = originZ;
        cpuMirror[base + 3] = baseVertex;
        cpuMirror[base + 4] = aabbMinPacked;
        cpuMirror[base + 5] = aabbMaxPacked;
        int c0 = bucketCounts != null && bucketCounts.length > 0 ? Math.max(0, bucketCounts[0]) : 0;
        int c1 = bucketCounts != null && bucketCounts.length > 1 ? Math.max(0, bucketCounts[1]) : 0;
        int c2 = bucketCounts != null && bucketCounts.length > 2 ? Math.max(0, bucketCounts[2]) : 0;
        int c3 = bucketCounts != null && bucketCounts.length > 3 ? Math.max(0, bucketCounts[3]) : 0;
        int c4 = bucketCounts != null && bucketCounts.length > 4 ? Math.max(0, bucketCounts[4]) : 0;
        int c5 = bucketCounts != null && bucketCounts.length > 5 ? Math.max(0, bucketCounts[5]) : 0;
        int c6 = bucketCounts != null && bucketCounts.length > 6 ? Math.max(0, bucketCounts[6]) : 0;
        cpuMirror[base + 6] = c0;
        cpuMirror[base + 7] = c1;
        cpuMirror[base + 8] = c2;
        cpuMirror[base + 9] = c3;
        cpuMirror[base + 10] = c4;
        cpuMirror[base + 11] = c5;
        cpuMirror[base + 12] = c6;
        cpuMirror[base + 13] = Math.max(0, maxCommands);
        cpuMirror[base + 14] = 0;
        cpuMirror[base + 15] = 0;
        markDirty(slotId);
    }

    public void freeSlot(int slotId, long deferFrameId) {
        if (slotId < 0 || slotId >= nextFreshSlot || !slotAllocated[slotId]) {
            return;
        }
        slotAllocated[slotId] = false;
        int base = slotId * INTS_PER_RECORD;
        Arrays.fill(cpuMirror, base, base + INTS_PER_RECORD, 0);
        markDirty(slotId);
        deferredFreeSlots.add(slotId);
        deferredFreeFrames.add(deferFrameId);
        if (activeCount > 0) {
            activeCount--;
        }
    }

    public void flushDeferredFrees(long completedFrameId) {
        if (!deferredFreeSlots.isEmpty()) {
            int writeIdx = 0;
            for (int i = 0, n = deferredFreeSlots.size(); i < n; i++) {
                long target = deferredFreeFrames.getLong(i);
                int slot = deferredFreeSlots.getInt(i);
                if (target <= completedFrameId) {
                    pushFreeSlot(slot);
                } else {
                    if (writeIdx != i) {
                        deferredFreeSlots.set(writeIdx, slot);
                        deferredFreeFrames.set(writeIdx, target);
                    }
                    writeIdx++;
                }
            }
            if (writeIdx < deferredFreeSlots.size()) {
                deferredFreeSlots.size(writeIdx);
                deferredFreeFrames.size(writeIdx);
            }
        }
        if (glInitialized && !deferredDeleteBuffers.isEmpty()) {
            int writeIdx = 0;
            for (int i = 0, n = deferredDeleteBuffers.size(); i < n; i++) {
                long target = deferredDeleteFrames.getLong(i);
                int oldId = deferredDeleteBuffers.getInt(i);
                if (target <= completedFrameId) {
                    GL15.glDeleteBuffers(oldId);
                } else {
                    if (writeIdx != i) {
                        deferredDeleteBuffers.set(writeIdx, oldId);
                        deferredDeleteFrames.set(writeIdx, target);
                    }
                    writeIdx++;
                }
            }
            if (writeIdx < deferredDeleteBuffers.size()) {
                deferredDeleteBuffers.size(writeIdx);
                deferredDeleteFrames.size(writeIdx);
            }
        }
    }

    public int readRecordInt(int slotId, int fieldIndex) {
        if (slotId < 0 || slotId >= capacity || fieldIndex < 0 || fieldIndex >= INTS_PER_RECORD) {
            throw new IllegalArgumentException("Out of range record access");
        }
        return cpuMirror[slotId * INTS_PER_RECORD + fieldIndex];
    }

    public boolean flushToGpu(long deferFrameId) {
        if (!glInitialized) {
            return false;
        }
        if (fullUploadNeeded || bufferId == 0 || gpuCapacity < capacity) {
            int targetBuffer = bufferId;
            if (bufferId == 0 || gpuCapacity < capacity) {
                int newId = createGpuBuffer((long) capacity * GpuCullMath.SECTION_RECORD_STRIDE_BYTES);
                if (newId == 0) {
                    return false;
                }
                if (bufferId != 0) {
                    deferredDeleteBuffers.add(bufferId);
                    deferredDeleteFrames.add(deferFrameId);
                }
                bufferId = newId;
                gpuCapacity = capacity;
                targetBuffer = newId;
            }
            if (nextFreshSlot > 0) {
                uploadSlotRange(targetBuffer, 0, nextFreshSlot);
            }
            clearAllDirtyFlags();
            fullUploadNeeded = false;
            return true;
        }
        int dirtyCount = dirtySlots.size();
        if (dirtyCount == 0) {
            return true;
        }
        if (nextFreshSlot > 0 && dirtyCount >= Math.max(64, nextFreshSlot >>> 2)) {
            uploadSlotRange(bufferId, 0, nextFreshSlot);
            clearAllDirtyFlags();
            return true;
        }
        int[] raw = dirtySlots.elements();
        if (dirtyCount > 1) {
            Arrays.sort(raw, 0, dirtyCount);
        }
        int runStart = raw[0];
        int runEnd = runStart + 1;
        for (int i = 1; i < dirtyCount; i++) {
            int s = raw[i];
            if (s <= runEnd) {
                runEnd = Math.max(runEnd, s + 1);
            } else {
                uploadSlotRange(bufferId, runStart, runEnd - runStart);
                runStart = s;
                runEnd = s + 1;
            }
        }
        uploadSlotRange(bufferId, runStart, runEnd - runStart);
        clearAllDirtyFlags();
        return true;
    }

    private void markDirty(int slotId) {
        if (!dirtyFlags[slotId]) {
            dirtyFlags[slotId] = true;
            dirtySlots.add(slotId);
        }
    }

    private void clearAllDirtyFlags() {
        for (int i = 0, n = dirtySlots.size(); i < n; i++) {
            int slot = dirtySlots.getInt(i);
            if (slot >= 0 && slot < dirtyFlags.length) {
                dirtyFlags[slot] = false;
            }
        }
        dirtySlots.clear();
    }

    private void pushFreeSlot(int slot) {
        if (freeTop >= freeStack.length) {
            freeStack = Arrays.copyOf(freeStack, freeStack.length * 2);
        }
        freeStack[freeTop++] = slot;
    }

    private boolean growCapacity(int desired) {
        if (capacity >= MAX_CAPACITY) {
            return false;
        }
        int next = Math.min(MAX_CAPACITY, Math.max(capacity + 1, desired));
        cpuMirror = Arrays.copyOf(cpuMirror, next * INTS_PER_RECORD);
        dirtyFlags = Arrays.copyOf(dirtyFlags, next);
        slotAllocated = Arrays.copyOf(slotAllocated, next);
        capacity = next;
        fullUploadNeeded = true;
        return true;
    }

    private int createGpuBuffer(long byteSize) {
        if (useDsa && supportsStorage) {
            int id = GL45.glCreateBuffers();
            if (id != 0) {
                GL45.glNamedBufferStorage(id, byteSize, GL44.GL_DYNAMIC_STORAGE_BIT);
            }
            return id;
        }
        int id = GL15.glGenBuffers();
        if (id == 0) {
            return 0;
        }
        GL15.glBindBuffer(SAFE_BIND_TARGET, id);
        try {
            if (supportsStorage) {
                GL44.glBufferStorage(SAFE_BIND_TARGET, byteSize, GL44.GL_DYNAMIC_STORAGE_BIT);
            } else {
                GL15.glBufferData(SAFE_BIND_TARGET, byteSize, GL15.GL_DYNAMIC_DRAW);
            }
        } finally {
            GL15.glBindBuffer(SAFE_BIND_TARGET, 0);
        }
        return id;
    }

    private void uploadSlotRange(int targetBuffer, int startSlot, int slotCount) {
        if (slotCount <= 0) {
            return;
        }
        int intCount = slotCount * INTS_PER_RECORD;
        long byteOffset = (long) startSlot * GpuCullMath.SECTION_RECORD_STRIDE_BYTES;
        IntBuffer tmp = MemoryUtil.memAllocInt(intCount);
        try {
            tmp.put(cpuMirror, startSlot * INTS_PER_RECORD, intCount).flip();
            if (useDsa) {
                GL45.glNamedBufferSubData(targetBuffer, byteOffset, tmp);
            } else {
                GL15.glBindBuffer(SAFE_BIND_TARGET, targetBuffer);
                try {
                    GL15.glBufferSubData(SAFE_BIND_TARGET, byteOffset, tmp);
                } finally {
                    GL15.glBindBuffer(SAFE_BIND_TARGET, 0);
                }
            }
        } finally {
            MemoryUtil.memFree(tmp);
        }
    }

    public void resetSlots() {
        Arrays.fill(cpuMirror, 0, nextFreshSlot * INTS_PER_RECORD, 0);
        Arrays.fill(dirtyFlags, 0, nextFreshSlot, false);
        Arrays.fill(slotAllocated, 0, nextFreshSlot, false);
        dirtySlots.clear();
        deferredFreeSlots.clear();
        deferredFreeFrames.clear();
        freeTop = 0;
        nextFreshSlot = 0;
        activeCount = 0;
        fullUploadNeeded = true;
    }

    public void destroy() {
        if (bufferId != 0) {
            GL15.glDeleteBuffers(bufferId);
            bufferId = 0;
        }
        for (int i = 0, n = deferredDeleteBuffers.size(); i < n; i++) {
            GL15.glDeleteBuffers(deferredDeleteBuffers.getInt(i));
        }
        deferredDeleteBuffers.clear();
        deferredDeleteFrames.clear();
        gpuCapacity = 0;
        glInitialized = false;
        resetSlots();
    }

    public static int expectedBucketCount() {
        return FacingBucket.COUNT;
    }
}
