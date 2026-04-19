package com.aureum.core;

import java.util.Arrays;

/**
 * Single shared ring-buffer tracker for frame times, FPS, 1% lows, and P95/P99 latencies.
 */
public final class FrameTimeTracker {
    private static final int SAMPLE_WINDOW = 120;
    private static final FrameTimeTracker INSTANCE = new FrameTimeTracker();

    private final long[] frameTimesNs = new long[SAMPLE_WINDOW];
    private final double[] scratchMs = new double[SAMPLE_WINDOW];
    private int sampleIndex = 0;
    private int sampleCount = 0;
    private long lastFrameNs = System.nanoTime();
    private long lastRecordedFrameId = -1L;

    private int avgFps = 0;
    private int fps1Low = 0;
    private double avgMs = 0.0;
    private double p95Ms = 0.0;
    private double p99Ms = 0.0;
    private boolean statsDirty = true;

    private FrameTimeTracker() {
    }

    public static FrameTimeTracker getInstance() {
        return INSTANCE;
    }

    /**
     * Records a new frame delta once per frame tick. Calling multiple times in the same frame is a no-op
     * when guarded by the caller's monotonic frame ID or when called from a single per-frame hook.
     */
    public void recordFrameOnce(long frameId) {
        if (frameId == lastRecordedFrameId) {
            return;
        }
        lastRecordedFrameId = frameId;
        recordFrame();
    }

    public void recordFrame() {
        long now = System.nanoTime();
        long dt = now - lastFrameNs;
        lastFrameNs = now;
        if (dt > 0L && dt < 2_000_000_000L) {
            frameTimesNs[sampleIndex] = dt;
            sampleIndex = (sampleIndex + 1) % SAMPLE_WINDOW;
            if (sampleCount < SAMPLE_WINDOW) {
                sampleCount++;
            }
            statsDirty = true;
        }
    }

    public boolean hasSamples() {
        return sampleCount > 0;
    }

    public int getAvgFps() {
        recomputeIfNeeded();
        return avgFps;
    }

    public int getFps1Low() {
        recomputeIfNeeded();
        return fps1Low;
    }

    public double getAvgMs() {
        recomputeIfNeeded();
        return avgMs;
    }

    public double getP95Ms() {
        recomputeIfNeeded();
        return p95Ms;
    }

    public double getP99Ms() {
        recomputeIfNeeded();
        return p99Ms;
    }

    private void recomputeIfNeeded() {
        if (!statsDirty || sampleCount == 0) {
            return;
        }
        statsDirty = false;
        double sumMs = 0.0;
        for (int i = 0; i < sampleCount; i++) {
            double ms = frameTimesNs[i] / 1_000_000.0;
            scratchMs[i] = ms;
            sumMs += ms;
        }
        avgMs = sumMs / sampleCount;
        avgFps = avgMs > 0.0 ? (int) Math.round(1000.0 / avgMs) : 0;

        Arrays.sort(scratchMs, 0, sampleCount);
        int tailCount = Math.max(1, (int) Math.ceil(sampleCount * 0.01));
        double tailSum = 0.0;
        for (int i = sampleCount - tailCount; i < sampleCount; i++) {
            tailSum += scratchMs[i];
        }
        double low1AvgMs = tailSum / tailCount;
        fps1Low = low1AvgMs > 0.0 ? (int) Math.round(1000.0 / low1AvgMs) : 0;
        p95Ms = scratchMs[(int) Math.min(sampleCount - 1, Math.floor((sampleCount - 1) * 0.95))];
        p99Ms = scratchMs[(int) Math.min(sampleCount - 1, Math.floor((sampleCount - 1) * 0.99))];
    }
}
