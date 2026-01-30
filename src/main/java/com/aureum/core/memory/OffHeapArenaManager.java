package com.aureum.core.memory;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public final class OffHeapArenaManager implements AutoCloseable {
    public static final int DEFAULT_SLAB_BYTES = 16 * 1024 * 1024;
    public static final int ALIGNMENT = 16;
    private static final int MIN_CLASS_SHIFT = 4; // 16 bytes
    private static final int CLASS_COUNT = 24;    // up to 128 MB

    private final int slabBytes;
    private final List<Arena> arenas = new ArrayList<>();
    private final List<Slab> slabs = new ArrayList<>();
    @SuppressWarnings("unchecked")
    private final ConcurrentLinkedDeque<Buffer>[] sizeClassPools = new ConcurrentLinkedDeque[CLASS_COUNT];

    private final AtomicLong totalAllocatedBytes = new AtomicLong();
    private final AtomicLong inUseBytes = new AtomicLong();
    private final AtomicInteger pooledCount = new AtomicInteger();
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public OffHeapArenaManager() {
        this(DEFAULT_SLAB_BYTES);
    }

    public OffHeapArenaManager(int slabBytes) {
        if (slabBytes < 4096) {
            throw new IllegalArgumentException("slabBytes must be >= 4096");
        }
        this.slabBytes = alignUp(slabBytes, ALIGNMENT);
        for (int i = 0; i < CLASS_COUNT; i++) {
            sizeClassPools[i] = new ConcurrentLinkedDeque<>();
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
            pooledCount.decrementAndGet();
            candidate.reset();
            inUseBytes.addAndGet(candidate.capacity);
            return candidate;
        }

        MemorySegment segment = allocateFromSlab(allocBytes);
        Buffer buf = new Buffer(this, segment, allocBytes, sizeClass);
        inUseBytes.addAndGet(allocBytes);
        return buf;
    }

    private synchronized MemorySegment allocateFromSlab(int bytes) {
        if (closed.get()) {
            throw new IllegalStateException("OffHeapArenaManager is closed");
        }
        if (bytes > slabBytes) {
            Arena dedicated = Arena.ofShared();
            arenas.add(dedicated);
            totalAllocatedBytes.addAndGet(bytes);
            return dedicated.allocate(bytes, ALIGNMENT);
        }

        Slab current = slabs.isEmpty() ? null : slabs.get(slabs.size() - 1);
        if (current == null || current.remaining() < bytes) {
            Arena arena = Arena.ofShared();
            arenas.add(arena);
            MemorySegment slabSeg = arena.allocate(slabBytes, ALIGNMENT);
            current = new Slab(slabSeg, slabBytes);
            slabs.add(current);
            totalAllocatedBytes.addAndGet(slabBytes);
        }
        return current.slice(bytes);
    }

    void recycle(Buffer buffer) {
        inUseBytes.addAndGet(-buffer.capacity);
        if (closed.get()) {
            return;
        }
        sizeClassPools[buffer.sizeClass].offerFirst(buffer);
        pooledCount.incrementAndGet();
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

    public synchronized int getSlabCount() {
        return slabs.size();
    }

    public static int alignUp(int value, int alignment) {
        return (value + alignment - 1) & ~(alignment - 1);
    }

    @Override
    public synchronized void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        for (ConcurrentLinkedDeque<Buffer> pool : sizeClassPools) {
            pool.clear();
        }
        pooledCount.set(0);
        for (Arena arena : arenas) {
            arena.close();
        }
        arenas.clear();
        slabs.clear();
        totalAllocatedBytes.set(0);
        inUseBytes.set(0);
    }

    private static final class Slab {
        private final MemorySegment segment;
        private final int capacity;
        private int offset;

        Slab(MemorySegment segment, int capacity) {
            this.segment = segment;
            this.capacity = capacity;
        }

        int remaining() {
            return capacity - offset;
        }

        MemorySegment slice(int bytes) {
            MemorySegment sub = segment.asSlice(offset, bytes);
            offset += bytes;
            return sub;
        }
    }

    public static final class Buffer implements AutoCloseable {
        private final OffHeapArenaManager owner;
        private final MemorySegment segment;
        private final int capacity;
        private final int sizeClass;
        private int usedBytes;
        private final AtomicBoolean released = new AtomicBoolean(false);

        Buffer(OffHeapArenaManager owner, MemorySegment segment, int capacity, int sizeClass) {
            this.owner = owner;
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
