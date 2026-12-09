package com.aureum.engine.meshing;

import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicInteger;

public final class WorldSlicePool {
    private static final int MIN_POOLED = 8;

    private final ConcurrentLinkedDeque<WorldSlice> pool = new ConcurrentLinkedDeque<>();
    private final AtomicInteger size = new AtomicInteger(0);
    private volatile int maxPooled;

    public WorldSlicePool(int maxPooled) {
        this.maxPooled = Math.max(MIN_POOLED, maxPooled);
    }

    public void setMaxPooled(int newMaxPooled) {
        int clamped = Math.max(MIN_POOLED, newMaxPooled);
        this.maxPooled = clamped;
        if (size.get() > clamped) {
            trimTo(clamped);
        }
    }

    public void trimTo(int targetCount) {
        int target = Math.max(0, Math.min(maxPooled, targetCount));
        while (size.get() > target) {
            WorldSlice evicted = pool.pollLast();
            if (evicted == null) {
                break;
            }
            size.decrementAndGet();
        }
    }

    public WorldSlice acquire() {
        WorldSlice slice = pool.pollFirst();
        if (slice != null) {
            size.decrementAndGet();
            return slice;
        }
        return new WorldSlice();
    }

    public void release(WorldSlice slice) {
        if (slice == null) {
            return;
        }
        slice.clearReferences();
        if (size.incrementAndGet() <= maxPooled) {
            pool.offerFirst(slice);
        } else {
            size.decrementAndGet();
        }
    }

    public int getPooledCount() {
        return Math.max(0, size.get());
    }

    public int getMaxPooled() {
        return maxPooled;
    }
}
