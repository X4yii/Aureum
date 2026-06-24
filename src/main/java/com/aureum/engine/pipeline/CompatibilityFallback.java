package com.aureum.engine.pipeline;

import java.util.concurrent.atomic.AtomicLong;

public final class CompatibilityFallback {
    private final AtomicLong fallbackBlockCount = new AtomicLong();
    private final AtomicLong clampedVertexCount = new AtomicLong();
    private final AtomicLong skippedQuadCount = new AtomicLong();

    public void recordFallbackBlock() {
        fallbackBlockCount.incrementAndGet();
    }

    public void recordClampedVertex() {
        clampedVertexCount.incrementAndGet();
    }

    public void recordSkippedQuad() {
        skippedQuadCount.incrementAndGet();
    }

    public long getFallbackBlockCount() {
        return fallbackBlockCount.get();
    }

    public long getClampedVertexCount() {
        return clampedVertexCount.get();
    }

    public long getSkippedQuadCount() {
        return skippedQuadCount.get();
    }

    public void resetStats() {
        fallbackBlockCount.set(0);
        clampedVertexCount.set(0);
        skippedQuadCount.set(0);
    }
}
