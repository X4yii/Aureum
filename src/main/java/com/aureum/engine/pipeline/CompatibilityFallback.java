package com.aureum.engine.pipeline;

import java.util.concurrent.atomic.AtomicLong;

public final class CompatibilityFallback {
    private final AtomicLong fallbackBlockCount = new AtomicLong();

    public void recordFallbackBlock() {
        fallbackBlockCount.incrementAndGet();
    }

    public long getFallbackBlockCount() {
        return fallbackBlockCount.get();
    }

    public void resetStats() {
        fallbackBlockCount.set(0);
    }
}
