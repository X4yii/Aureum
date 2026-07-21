package com.aureum.core.memory;

import org.lwjgl.system.MemoryUtil;

import java.lang.foreign.MemorySegment;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantReadWriteLock;

public final class OffHeapArenaManager implements AutoCloseable {
    public static final int DEFAULT_SLAB_BYTES = 16 * 1024 * 1024;
    public static final long DEFAULT_MAX_RETAINED_BYTES = 128L * 1024L * 1024L;
    public static final int ALIGNMENT = 16;
    private static final int MIN_CLASS_SHIFT = 4;
    private static final int CLASS_COUNT = 24;
    private static final int MAX_CLASS_BYTES = 1 << (MIN_CLASS_SHIFT + CLASS_COUNT - 1);
    private static final int MAX_POOLED_PER_CLASS = 64;
    private static final int MAX_ALLOC_BYTES = Integer.MAX_VALUE - (ALIGNMENT - 1);

    @SuppressWarnings("unchecked")
    private final ConcurrentLinkedDeque<Buffer>[] sizeClassPools = new ConcurrentLinkedDeque[CLASS_COUNT];
    private final AtomicInteger[] poolSizes = new AtomicInteger[CLASS_COUNT];
    private final ReentrantReadWriteLock lifecycleLock = new ReentrantReadWriteLock();

    private final long maxRetainedBytes;
    private final AtomicLong totalAllocatedBytes = new AtomicLong();
    private final AtomicLong inUseBytes = new AtomicLong();
    private final AtomicLong retainedPoolBytes = new AtomicLong();
    private final AtomicInteger pooledCount = new AtomicInteger();
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public OffHeapArenaManager() {
        this(DEFAULT_SLAB_BYTES, DEFAULT_MAX_RETAINED_BYTES);
    }

    public OffHeapArenaManager(int slabBytes) {
        this(slabBytes, DEFAULT_MAX_RETAINED_BYTES);
    }

    public OffHeapArenaManager(int slabBytes, long maxRetainedBytes) {
        if (slabBytes < 4096) {
            throw new IllegalArgumentException("slabBytes must be >= 4096");
        }
        this.maxRetainedBytes = Math.max(4096L, maxRetainedBytes);
        for (int i = 0; i < CLASS_COUNT; i++) {
            sizeClassPools[i] = new ConcurrentLinkedDeque<>();
            poolSizes[i] = new AtomicInteger(0);
        }
    }

    private static int sizeClassFor(int bytes) {
        int clamped = Math.max(ALIGNMENT, bytes);
        if (clamped > MAX_CLASS_BYTES) {
            return -1;
        }
        int ceilPow2 = clamped == ALIGNMENT ? ALIGNMENT : (Integer.highestOneBit(clamped - 1) << 1);
        int shift = Integer.numberOfTrailingZeros(ceilPow2);
        return Math.max(0, Math.min(CLASS_COUNT - 1, shift - MIN_CLASS_SHIFT));
    }

    private static int classBytes(int sizeClass) {
        return 1 << (sizeClass + MIN_CLASS_SHIFT);
    }

    public Buffer acquire(int minBytes) {
        if (minBytes < 0 || minBytes > MAX_ALLOC_BYTES) {
            throw new IllegalArgumentException("Invalid off-heap allocation size: " + minBytes);
        }
        lifecycleLock.readLock().lock();
        try {
            if (closed.get()) {
                throw new IllegalStateException("OffHeapArenaManager is closed");
            }
            int required = alignUp(Math.max(ALIGNMENT, minBytes), ALIGNMENT);
            int sizeClass = sizeClassFor(required);

            if (sizeClass >= 0) {
                Buffer candidate = sizeClassPools[sizeClass].pollFirst();
                if (candidate != null) {
                    poolSizes[sizeClass].decrementAndGet();
                    pooledCount.decrementAndGet();
                    retainedPoolBytes.addAndGet(-candidate.capacity);
                    candidate.reset();
                    inUseBytes.addAndGet(candidate.capacity);
                    return candidate;
                }
            }

            int allocBytes = sizeClass >= 0 ? classBytes(sizeClass) : required;
            long address = MemoryUtil.nmemAlignedAlloc(ALIGNMENT, allocBytes);
            if (address == 0L) {
                throw new OutOfMemoryError("Failed to allocate " + allocBytes + " off-heap bytes");
            }
            MemorySegment segment = MemorySegment.ofAddress(address).reinterpret(allocBytes);
            totalAllocatedBytes.addAndGet(allocBytes);
            inUseBytes.addAndGet(allocBytes);
            return new Buffer(this, address, segment, allocBytes, sizeClass);
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    void recycle(Buffer buffer) {
        lifecycleLock.readLock().lock();
        try {
            inUseBytes.addAndGet(-buffer.capacity);
            if (closed.get() || buffer.sizeClass < 0) {
                freeBuffer(buffer);
                return;
            }
            int sc = buffer.sizeClass;
            if (poolSizes[sc].incrementAndGet() <= MAX_POOLED_PER_CLASS) {
                long nextRetained = retainedPoolBytes.addAndGet(buffer.capacity);
                if (nextRetained <= maxRetainedBytes) {
                    pooledCount.incrementAndGet();
                    sizeClassPools[sc].offerFirst(buffer);
                    return;
                }
                retainedPoolBytes.addAndGet(-buffer.capacity);
            }
            poolSizes[sc].decrementAndGet();
            freeBuffer(buffer);
        } finally {
            lifecycleLock.readLock().unlock();
        }
    }

    private void freeBuffer(Buffer buffer) {
        if (buffer.freed.compareAndSet(false, true)) {
            MemoryUtil.nmemAlignedFree(buffer.address);
            totalAllocatedBytes.addAndGet(-buffer.capacity);
        }
    }

    public void trim() {
        lifecycleLock.writeLock().lock();
        try {
            drainAllPools();
        } finally {
            lifecycleLock.writeLock().unlock();
        }
    }

    private void drainAllPools() {
        for (int i = 0; i < CLASS_COUNT; i++) {
            ConcurrentLinkedDeque<Buffer> pool = sizeClassPools[i];
            Buffer buf;
            while ((buf = pool.pollFirst()) != null) {
                freeBuffer(buf);
            }
            poolSizes[i].set(0);
        }
        pooledCount.set(0);
        retainedPoolBytes.set(0L);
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
    public void close() {
        lifecycleLock.writeLock().lock();
        try {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            drainAllPools();
        } finally {
            lifecycleLock.writeLock().unlock();
        }
    }

    public static final class Buffer implements AutoCloseable {
        private final OffHeapArenaManager owner;
        private final long address;
        private final MemorySegment segment;
        private final int capacity;
        private final int sizeClass;
        private int usedBytes;
        private final AtomicBoolean released = new AtomicBoolean(false);
        private final AtomicBoolean freed = new AtomicBoolean(false);

        Buffer(OffHeapArenaManager owner, long address, MemorySegment segment, int capacity, int sizeClass) {
            this.owner = owner;
            this.address = address;
            this.segment = segment;
            this.capacity = capacity;
            this.sizeClass = sizeClass;
        }

        public MemorySegment segment() {
            if (released.get()) {
                throw new IllegalStateException("Off-heap buffer accessed after release");
            }
            return segment;
        }

        public long address() {
            if (released.get()) {
                throw new IllegalStateException("Off-heap buffer accessed after release");
            }
            return address;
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
