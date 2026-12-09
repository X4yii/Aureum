package com.aureum.core;

import java.util.Arrays;

public final class FrameTimeTracker {
    private static final int SAMPLE_CAPACITY = 256;
    private static final long WINDOW_DURATION_NS = 1_000_000_000L;
    private static final long MAX_VALID_DT_NS = 2_000_000_000L;
    private static final FrameTimeTracker INSTANCE = new FrameTimeTracker();

    private final long[] frameTimesNs = new long[SAMPLE_CAPACITY];
    private final long[] frameTimestampsNs = new long[SAMPLE_CAPACITY];
    private final double[] scratchMs = new double[SAMPLE_CAPACITY];
    private int sampleIndex = 0;
    private int sampleCount = 0;
    private long lastFrameNs = 0L;
    private boolean hasLastFrame = false;
    private long lastFrameDtNs = 16_666_667L;
    private int generation = 0;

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

    public void recordFrame() {
        recordFrameAt(System.nanoTime());
    }

    public void recordFrameAt(long nowNs) {
        if (!hasLastFrame) {
            lastFrameNs = nowNs;
            hasLastFrame = true;
            return;
        }
        long dt = nowNs - lastFrameNs;
        lastFrameNs = nowNs;
        if (dt > 0L && dt < MAX_VALID_DT_NS) {
            lastFrameDtNs = dt;
            frameTimesNs[sampleIndex] = dt;
            frameTimestampsNs[sampleIndex] = nowNs;
            sampleIndex = (sampleIndex + 1) % SAMPLE_CAPACITY;
            if (sampleCount < SAMPLE_CAPACITY) {
                sampleCount++;
            }
            statsDirty = true;
        }
    }

    public void resetSamples() {
        sampleIndex = 0;
        sampleCount = 0;
        lastFrameNs = 0L;
        hasLastFrame = false;
        avgFps = 0;
        fps1Low = 0;
        avgMs = 0.0;
        p95Ms = 0.0;
        p99Ms = 0.0;
        statsDirty = true;
        generation++;
    }

    public int getGeneration() {
        return generation;
    }

    public double getLastFrameMs() {
        return lastFrameDtNs / 1_000_000.0;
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
        int validCount = 0;
        double sumMs = 0.0;
        for (int i = 0; i < sampleCount; i++) {
            int idx = (sampleIndex - 1 - i + SAMPLE_CAPACITY) % SAMPLE_CAPACITY;
            long elapsedNs = lastFrameNs - frameTimestampsNs[idx];
            if (i > 0 && (elapsedNs < 0L || elapsedNs > WINDOW_DURATION_NS)) {
                break;
            }
            double ms = frameTimesNs[idx] / 1_000_000.0;
            scratchMs[validCount++] = ms;
            sumMs += ms;
        }
        if (validCount == 0) {
            return;
        }
        avgMs = sumMs / validCount;
        avgFps = avgMs > 0.0 ? (int) Math.round(1000.0 / avgMs) : 0;

        Arrays.sort(scratchMs, 0, validCount);
        int tailCount = Math.max(1, (int) Math.ceil(validCount * 0.01));
        double tailSum = 0.0;
        for (int i = validCount - tailCount; i < validCount; i++) {
            tailSum += scratchMs[i];
        }
        double low1AvgMs = tailSum / tailCount;
        fps1Low = low1AvgMs > 0.0 ? (int) Math.round(1000.0 / low1AvgMs) : 0;
        p95Ms = scratchMs[(int) Math.min(validCount - 1, Math.floor((validCount - 1) * 0.95))];
        p99Ms = scratchMs[(int) Math.min(validCount - 1, Math.floor((validCount - 1) * 0.99))];
    }
}
