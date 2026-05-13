package com.aureum.core.memory;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Deterministic off-heap buffer pool backed by Java 25 FFM Arenas.
 * Pooled buffers keep their shared Arena alive for zero-safepoint reuse, while burst
 * allocations beyond MAX_POOLED_PER_CLASS close their dedicated Arena immediately on release
 * so native memory never leaks.
 */
public final class OffHeapArenaManager implements AutoCloseable {
    public static final int DEFAULT_SLAB_BYTES = 16 * 1024 * 1024;
    public static final int ALIGNMENT = 16;
    private static final int MIN_CLASS_SHIFT = 4; // 16 bytes
    private static final int CLASS_COUNT = 24;    // up to 128 MB
    private static final int MAX_POOLED_PER_CLASS = 64;

    @SuppressWarnings("unchecked")
    private final ConcurrentLinkedDeque<Buffer>[] sizeClassPools = new ConcurrentLinkedDeque[CLASS_COUNT];
    private final AtomicInteger[] poolSizes = new AtomicInteger[CLASS_COUNT];

    private final AtomicLong totalAllocatedBytes = new AtomicLong();
    private final AtomicLong inUseBytes = new AtomicLong();
    private final AtomicInteger pooledCount = new AtomicInteger();
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public OffHeapArenaManager() {
        this(DEFAULT_SLAB_BYTES);
    }

    public OffHeapArenaManager(int ignoredSlabBytes) {
        if (ignoredSlabBytes < 4096) {
            throw new IllegalArgumentException("slabBytes must be >= 4096");
        }
        for (int i = 0; i < CLASS_COUNT; i++) {
            sizeClassPools[i] = new ConcurrentLinkedDeque<>();
            poolSizes[i] = new AtomicInteger(0);
        }
    }

    private static int sizeClassFor(int bytes) {
        int clamped = Math.max(ALIGNMENT, bytes);
        int ceilPow2 = Integer.highestOneBit(clamped - 1) << 1;
        if (clamped == 16) {
            ceilPow2 = 16;
        }
        int shift = Integer.numberOfTrailingZeros(ceilPow2);
        return Math.max(0, Math.min(CLASS_COUNT - 1, shift - MIN_CLASS_SHIFT));
    }

    private static int classBytes(int sizeClass) {
        return 1 << (sizeClass + MIN_CLASS_SHIFT);
    }

    public Buffer acquire(int minBytes) {
        if (closed.get()) {
            throw new IllegalStateException("OffHeapArenaManager is closed");
        }
        int required = alignUp(Math.max(ALIGNMENT, minBytes), ALIGNMENT);
        int sizeClass = sizeClassFor(required);
        int allocBytes = Math.max(required, classBytes(sizeClass));

        Buffer candidate = sizeClassPools[sizeClass].pollFirst();
        if (candidate != null) {
            poolSizes[sizeClass].decrementAndGet();
            pooledCount.decrementAndGet();
            candidate.reset();
            inUseBytes.addAndGet(candidate.capacity);
            return candidate;
        }

        Arena arena = Arena.ofShared();
        MemorySegment segment = arena.allocate(allocBytes, ALIGNMENT);
        totalAllocatedBytes.addAndGet(allocBytes);
        inUseBytes.addAndGet(allocBytes);
        return new Buffer(this, arena, segment, allocBytes, sizeClass);
    }

    void recycle(Buffer buffer) {
        inUseBytes.addAndGet(-buffer.capacity);
        if (closed.get()) {
            freeBuffer(buffer);
            return;
        }
        if (buffer.capacity == classBytes(buffer.sizeClass)
                && poolSizes[buffer.sizeClass].get() < MAX_POOLED_PER_CLASS) {
            sizeClassPools[buffer.sizeClass].offerFirst(buffer);
            poolSizes[buffer.sizeClass].incrementAndGet();
            pooledCount.incrementAndGet();
            return;
        }
        freeBuffer(buffer);
    }

    private void freeBuffer(Buffer buffer) {
        if (buffer.arenaClosed.compareAndSet(false, true)) {
            buffer.arena.close();
            totalAllocatedBytes.addAndGet(-buffer.capacity);
        }
    }

    public long getTotalAllocatedBytes() {
        return totalAllocatedBytes.get();
    }

    public long getInUseBytes() {
        return inUseBytes.get();
    }

    public int getPooledBufferCount() {
        return pooledCount.get();
    }

    public int getSlabCount() {
        return 0;
    }

    public static int alignUp(int value, int alignment) {
        return (value + alignment - 1) & ~(alignment - 1);
    }

    @Override
    public synchronized void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        for (int i = 0; i < CLASS_COUNT; i++) {
            ConcurrentLinkedDeque<Buffer> pool = sizeClassPools[i];
            Buffer buf;
            while ((buf = pool.pollFirst()) != null) {
                freeBuffer(buf);
            }
            poolSizes[i].set(0);
        }
        pooledCount.set(0);
    }

    public static final class Buffer implements AutoCloseable {
        private final OffHeapArenaManager owner;
        private final Arena arena;
        private final MemorySegment segment;
        private final int capacity;
        private final int sizeClass;
        private int usedBytes;
        private final AtomicBoolean released = new AtomicBoolean(false);
        private final AtomicBoolean arenaClosed = new AtomicBoolean(false);

        Buffer(OffHeapArenaManager owner, Arena arena, MemorySegment segment, int capacity, int sizeClass) {
            this.owner = owner;
            this.arena = arena;
            this.segment = segment;
            this.capacity = capacity;
            this.sizeClass = sizeClass;
        }

        public MemorySegment segment() {
            return segment;
        }

        public long address() {
            return segment.address();
        }

        public int capacity() {
            return capacity;
        }

        public int usedBytes() {
            return usedBytes;
        }

        public void setUsedBytes(int usedBytes) {
            if (usedBytes < 0 || usedBytes > capacity) {
                throw new IndexOutOfBoundsException("usedBytes=" + usedBytes + " capacity=" + capacity);
            }
            this.usedBytes = usedBytes;
        }

        void reset() {
            usedBytes = 0;
            released.set(false);
        }

        public void release() {
            if (released.compareAndSet(false, true)) {
                owner.recycle(this);
            }
        }

        @Override
        public void close() {
            release();
        }
    }
}
