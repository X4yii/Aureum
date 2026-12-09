package com.aureum.core.memory;

import org.lwjgl.system.MemoryUtil;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

public final class OffHeapArenaManager implements AutoCloseable {
    public static final long DEFAULT_MAX_RETAINED_BYTES = 64L * 1024L * 1024L;
    public static final long CONSERVATIVE_MAX_RETAINED_BYTES = 32L * 1024L * 1024L;
    public static final long BALANCED_MAX_RETAINED_BYTES = 64L * 1024L * 1024L;
    public static final long GENEROUS_MAX_RETAINED_BYTES = 128L * 1024L * 1024L;
    public static final long MIN_RETAINED_BYTES = 4096L;
    public static final long MIN_SOFT_IN_USE_LIMIT_BYTES = 64L * 1024L * 1024L;
    public static final int ALIGNMENT = 16;
    private static final int MIN_CLASS_SHIFT = 4;
    private static final int CLASS_COUNT = 24;
    private static final int MAX_CLASS_BYTES = 1 << (MIN_CLASS_SHIFT + CLASS_COUNT - 1);
    private static final int MAX_POOLED_PER_CLASS = 256;
    private static final int MAX_ALLOC_BYTES = Integer.MAX_VALUE - (ALIGNMENT - 1);

    @SuppressWarnings("unchecked")
    private final ConcurrentLinkedDeque<PooledAllocation>[] sizeClassPools = new ConcurrentLinkedDeque[CLASS_COUNT];
    private final AtomicInteger[] poolSizes = new AtomicInteger[CLASS_COUNT];

    private volatile long maxRetainedBytes;
    private final LongAdder totalAllocatedBytes = new LongAdder();
    private final LongAdder inUseBytes = new LongAdder();
    private final AtomicLong retainedPoolBytes = new AtomicLong(0L);
    private final LongAdder pooledCount = new LongAdder();
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public OffHeapArenaManager() {
        this(DEFAULT_MAX_RETAINED_BYTES);
    }

    public OffHeapArenaManager(long maxRetainedBytes) {
        this.maxRetainedBytes = Math.max(MIN_RETAINED_BYTES, maxRetainedBytes);
        for (int i = 0; i < CLASS_COUNT; i++) {
            sizeClassPools[i] = new ConcurrentLinkedDeque<>();
            poolSizes[i] = new AtomicInteger(0);
        }
    }

    public void setMaxRetainedBytes(long newMaxRetainedBytes) {
        long clamped = Math.max(MIN_RETAINED_BYTES, newMaxRetainedBytes);
        this.maxRetainedBytes = clamped;
        if (retainedPoolBytes.get() > clamped) {
            trimToTarget(clamped);
        }
    }

    public long getMaxRetainedBytes() {
        return maxRetainedBytes;
    }

    public long getSoftInUseLimitBytes() {
        long doubled = maxRetainedBytes > (Long.MAX_VALUE / 2L) ? Long.MAX_VALUE : maxRetainedBytes * 2L;
        return Math.max(MIN_SOFT_IN_USE_LIMIT_BYTES, doubled);
    }

    public boolean isUnderMemoryPressure() {
        return getInUseBytes() >= getSoftInUseLimitBytes();
    }

    public boolean isUnderMemoryPressure(long softInUseLimitBytes) {
        long limit = Math.max(MIN_RETAINED_BYTES, softInUseLimitBytes);
        return getInUseBytes() >= limit;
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
        if (closed.get()) {
            throw new IllegalStateException("OffHeapArenaManager is closed");
        }
        int required = alignUp(Math.max(ALIGNMENT, minBytes), ALIGNMENT);
        int sizeClass = sizeClassFor(required);

        if (sizeClass >= 0) {
            PooledAllocation candidate = sizeClassPools[sizeClass].pollFirst();
            if (candidate != null) {
                poolSizes[sizeClass].decrementAndGet();
                pooledCount.decrement();
                retainedPoolBytes.addAndGet(-candidate.capacity);
                if (closed.get()) {
                    freeAllocation(candidate);
                    throw new IllegalStateException("OffHeapArenaManager is closed");
                }
                inUseBytes.add(candidate.capacity);
                return new Buffer(this, candidate);
            }
        }

        int allocBytes = sizeClass >= 0 ? classBytes(sizeClass) : required;
        long address = MemoryUtil.nmemAlignedAlloc(ALIGNMENT, allocBytes);
        if (address == 0L) {
            throw new OutOfMemoryError("Failed to allocate " + allocBytes + " off-heap bytes");
        }
        totalAllocatedBytes.add(allocBytes);
        PooledAllocation allocation = new PooledAllocation(address, allocBytes, sizeClass);
        if (closed.get()) {
            freeAllocation(allocation);
            throw new IllegalStateException("OffHeapArenaManager is closed");
        }
        inUseBytes.add(allocBytes);
        return new Buffer(this, allocation);
    }

    private boolean tryReserveRetainedBytes(long bytes) {
        long limit = maxRetainedBytes;
        while (true) {
            long current = retainedPoolBytes.get();
            long next = current + bytes;
            if (next > limit || next < current) {
                return false;
            }
            if (retainedPoolBytes.compareAndSet(current, next)) {
                return true;
            }
        }
    }

    private boolean tryReservePoolSlot(int sizeClass) {
        AtomicInteger counter = poolSizes[sizeClass];
        while (true) {
            int current = counter.get();
            if (current >= MAX_POOLED_PER_CLASS) {
                return false;
            }
            if (counter.compareAndSet(current, current + 1)) {
                return true;
            }
        }
    }

    void recycle(PooledAllocation allocation) {
        inUseBytes.add(-allocation.capacity);
        if (closed.get() || allocation.sizeClass < 0) {
            freeAllocation(allocation);
            return;
        }
        int sc = allocation.sizeClass;
        if (tryReservePoolSlot(sc)) {
            if (tryReserveRetainedBytes(allocation.capacity)) {
                pooledCount.increment();
                sizeClassPools[sc].offerFirst(allocation);
                if (closed.get()) {
                    drainAllPools();
                }
                return;
            }
            poolSizes[sc].decrementAndGet();
        }
        freeAllocation(allocation);
    }

    private void freeAllocation(PooledAllocation allocation) {
        if (allocation.freed.compareAndSet(false, true)) {
            MemoryUtil.nmemAlignedFree(allocation.address);
            totalAllocatedBytes.add(-allocation.capacity);
        }
    }

    public void trim() {
        drainAllPools();
    }

    public void trimToTarget(long targetRetainedBytes) {
        long clampedTarget = Math.max(0L, targetRetainedBytes);
        if (retainedPoolBytes.get() <= clampedTarget) {
            return;
        }
        for (int i = CLASS_COUNT - 1; i >= 0 && retainedPoolBytes.get() > clampedTarget; i--) {
            ConcurrentLinkedDeque<PooledAllocation> pool = sizeClassPools[i];
            PooledAllocation alloc;
            while (retainedPoolBytes.get() > clampedTarget && (alloc = pool.pollLast()) != null) {
                poolSizes[i].decrementAndGet();
                pooledCount.decrement();
                retainedPoolBytes.addAndGet(-alloc.capacity);
                freeAllocation(alloc);
            }
        }
    }

    private void drainAllPools() {
        for (int i = 0; i < CLASS_COUNT; i++) {
            ConcurrentLinkedDeque<PooledAllocation> pool = sizeClassPools[i];
            PooledAllocation alloc;
            while ((alloc = pool.pollFirst()) != null) {
                poolSizes[i].decrementAndGet();
                pooledCount.decrement();
                retainedPoolBytes.addAndGet(-alloc.capacity);
                freeAllocation(alloc);
            }
        }
    }

    public long getTotalAllocatedBytes() {
        return Math.max(0L, totalAllocatedBytes.sum());
    }

    public long getInUseBytes() {
        return Math.max(0L, inUseBytes.sum());
    }

    public long getRetainedPoolBytes() {
        return Math.max(0L, retainedPoolBytes.get());
    }

    public int getPooledBufferCount() {
        return (int) Math.max(0L, pooledCount.sum());
    }

    public static int alignUp(int value, int alignment) {
        if (value < 0) {
            throw new IllegalArgumentException("value must be non-negative: " + value);
        }
        if (alignment <= 0 || (alignment & (alignment - 1)) != 0) {
            throw new IllegalArgumentException("alignment must be a positive power of two: " + alignment);
        }
        long aligned = ((long) value + (long) (alignment - 1)) & ~((long) alignment - 1L);
        if (aligned > Integer.MAX_VALUE) {
            throw new ArithmeticException("Aligned size overflows int: value=" + value + ", alignment=" + alignment);
        }
        return (int) aligned;
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            drainAllPools();
        }
    }

    private static final class PooledAllocation {
        final long address;
        final int capacity;
        final int sizeClass;
        final AtomicBoolean freed = new AtomicBoolean(false);

        PooledAllocation(long address, int capacity, int sizeClass) {
            this.address = address;
            this.capacity = capacity;
            this.sizeClass = sizeClass;
        }
    }

    public static final class Buffer implements AutoCloseable {
        private final OffHeapArenaManager owner;
        private final PooledAllocation allocation;
        private int usedBytes;
        private final AtomicBoolean released = new AtomicBoolean(false);
        private Arena viewArena;
        private MemorySegment viewSegment;

        Buffer(OffHeapArenaManager owner, PooledAllocation allocation) {
            this.owner = owner;
            this.allocation = allocation;
        }

        public synchronized MemorySegment segment() {
            if (released.get() || allocation.freed.get()) {
                throw new IllegalStateException("Off-heap buffer accessed after release");
            }
            if (viewSegment == null) {
                Arena arena = Arena.ofShared();
                viewArena = arena;
                viewSegment = MemorySegment.ofAddress(allocation.address).reinterpret(allocation.capacity, arena, null);
            }
            return viewSegment;
        }

        public long address() {
            if (released.get() || allocation.freed.get()) {
                throw new IllegalStateException("Off-heap buffer accessed after release");
            }
            return allocation.address;
        }

        public int capacity() {
            return allocation.capacity;
        }

        public int usedBytes() {
            return usedBytes;
        }

        public void setUsedBytes(int usedBytes) {
            if (released.get()) {
                throw new IllegalStateException("Off-heap buffer modified after release");
            }
            if (usedBytes < 0 || usedBytes > allocation.capacity) {
                throw new IndexOutOfBoundsException("usedBytes=" + usedBytes + " capacity=" + allocation.capacity);
            }
            this.usedBytes = usedBytes;
        }

        public void release() {
            Arena arenaToClose;
            synchronized (this) {
                if (!released.compareAndSet(false, true)) {
                    return;
                }
                arenaToClose = viewArena;
                viewArena = null;
                viewSegment = null;
            }
            if (arenaToClose != null) {
                arenaToClose.close();
            }
            owner.recycle(allocation);
        }

        @Override
        public void close() {
            release();
        }
    }
}
