package com.aureum.debug;

import com.aureum.AureumMod;

public final class ChunkLoadMetrics {
    private static final ChunkLoadMetrics INSTANCE = new ChunkLoadMetrics();
    private static final long WINDOW_NS = 2_000_000_000L;
    private static final boolean DEBUG_LOG = Boolean.getBoolean("aureum.debug");

    private long windowStartNs = 0L;

    private long curHandleSumNs = 0L;
    private long curHandleMaxNs = 0L;
    private int curHandleCount = 0;

    private long curWorkSumNs = 0L;
    private long curWorkMaxNs = 0L;
    private int curWorkCount = 0;

    private double lastHandleAvgMs = 0.0;
    private double lastHandleMaxMs = 0.0;
    private double lastWorkAvgMs = 0.0;
    private double lastWorkMaxMs = 0.0;

    private long chunksLoadedTotal = 0L;
    private long sectionsScheduledTotal = 0L;
    private long opacityRebuildsTotal = 0L;

    public static ChunkLoadMetrics getInstance() {
        return INSTANCE;
    }

    public ChunkLoadMetrics() {
    }

    public void reset() {
        windowStartNs = 0L;
        curHandleSumNs = 0L;
        curHandleMaxNs = 0L;
        curHandleCount = 0;
        curWorkSumNs = 0L;
        curWorkMaxNs = 0L;
        curWorkCount = 0;
        lastHandleAvgMs = 0.0;
        lastHandleMaxMs = 0.0;
        lastWorkAvgMs = 0.0;
        lastWorkMaxMs = 0.0;
        chunksLoadedTotal = 0L;
        sectionsScheduledTotal = 0L;
        opacityRebuildsTotal = 0L;
    }

    public void recordHandleChunkData(long elapsedNs, boolean fullChunk) {
        recordHandleChunkData(elapsedNs, fullChunk, System.nanoTime());
    }

    public void recordHandleChunkData(long elapsedNs, boolean fullChunk, long nowNs) {
        long clamped = Math.max(0L, elapsedNs);
        rollWindowIfNeeded(nowNs);
        curHandleSumNs += clamped;
        if (clamped > curHandleMaxNs) {
            curHandleMaxNs = clamped;
        }
        curHandleCount++;
        if (fullChunk) {
            chunksLoadedTotal++;
        }
        updateLiveSnapshot();
    }

    public void recordEngineChunkWork(long elapsedNs) {
        recordEngineChunkWork(elapsedNs, System.nanoTime());
    }

    public void recordEngineChunkWork(long elapsedNs, long nowNs) {
        long clamped = Math.max(0L, elapsedNs);
        rollWindowIfNeeded(nowNs);
        curWorkSumNs += clamped;
        if (clamped > curWorkMaxNs) {
            curWorkMaxNs = clamped;
        }
        curWorkCount++;
        updateLiveSnapshot();
    }

    public void recordSectionScheduled() {
        sectionsScheduledTotal++;
    }

    public void recordOpacityRebuild() {
        opacityRebuildsTotal++;
    }

    public double getHandleChunkAvgMs() {
        return lastHandleAvgMs;
    }

    public double getHandleChunkMaxMs() {
        return lastHandleMaxMs;
    }

    public double getEngineWorkAvgMs() {
        return lastWorkAvgMs;
    }

    public double getEngineWorkMaxMs() {
        return lastWorkMaxMs;
    }

    public long getChunksLoadedTotal() {
        return chunksLoadedTotal;
    }

    public long getSectionsScheduledTotal() {
        return sectionsScheduledTotal;
    }

    public long getOpacityRebuildsTotal() {
        return opacityRebuildsTotal;
    }

    public double getRemeshPerChunkRatio() {
        if (chunksLoadedTotal <= 0L) {
            return 0.0;
        }
        return (double) sectionsScheduledTotal / (double) chunksLoadedTotal;
    }

    private void rollWindowIfNeeded(long nowNs) {
        if (windowStartNs == 0L) {
            windowStartNs = nowNs;
            return;
        }
        if (nowNs - windowStartNs >= WINDOW_NS) {
            updateLiveSnapshot();
            if (DEBUG_LOG && (curHandleCount > 0 || curWorkCount > 0)) {
                AureumMod.LOGGER.info(
                        "ChunkLoadMetrics (2s): handleChunkData avg={}ms max={}ms (n={}) | aureumWork avg={}ms max={}ms | chunks={} sec/chunk={} opacityRebuilds={}",
                        String.format(java.util.Locale.ROOT, "%.3f", lastHandleAvgMs),
                        String.format(java.util.Locale.ROOT, "%.3f", lastHandleMaxMs),
                        curHandleCount,
                        String.format(java.util.Locale.ROOT, "%.3f", lastWorkAvgMs),
                        String.format(java.util.Locale.ROOT, "%.3f", lastWorkMaxMs),
                        chunksLoadedTotal,
                        String.format(java.util.Locale.ROOT, "%.2f", getRemeshPerChunkRatio()),
                        opacityRebuildsTotal
                );
            }
            windowStartNs = nowNs;
            curHandleSumNs = 0L;
            curHandleMaxNs = 0L;
            curHandleCount = 0;
            curWorkSumNs = 0L;
            curWorkMaxNs = 0L;
            curWorkCount = 0;
        }
    }

    private void updateLiveSnapshot() {
        if (curHandleCount > 0) {
            lastHandleAvgMs = (curHandleSumNs / (double) curHandleCount) * 1e-6;
            lastHandleMaxMs = curHandleMaxNs * 1e-6;
        }
        if (curWorkCount > 0) {
            lastWorkAvgMs = (curWorkSumNs / (double) curWorkCount) * 1e-6;
            lastWorkMaxMs = curWorkMaxNs * 1e-6;
        }
    }
}
