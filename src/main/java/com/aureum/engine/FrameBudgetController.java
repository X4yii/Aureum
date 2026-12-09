package com.aureum.engine;

public final class FrameBudgetController {
    public static final long DEFAULT_TARGET_FRAME_NS = 16_666_667L;
    public static final long MIN_ADAPTIVE_BUDGET_NS = 300_000L;
    public static final long MIN_UNLIMITED_COMBINED_NS = 850_000L;
    public static final int UNLIMITED_FPS_THRESHOLD = 260;
    private static final long MIN_SAMPLE_DELTA_NS = 50_000L;
    private static final long MAX_SAMPLE_DELTA_NS = 250_000_000L;
    private static final long MAX_EFFECTIVE_FRAME_NS = MAX_SAMPLE_DELTA_NS * 4L;
    private static final long RENDER_RESERVE_NS = 3_500_000L;
    private static final double EMA_ALPHA = 0.15;
    private static final double VARIANCE_ALPHA = 0.2;

    public record FrameBudgetPlan(long captureBudgetNs, long uploadBudgetNs, long combinedBudgetNs) {
    }

    private long lastFrameStartNs = 0L;
    private boolean hasLastFrame = false;
    private long lastStreamingNs = 0L;
    private long smoothedFrameNs = DEFAULT_TARGET_FRAME_NS;
    private long smoothedBaseRenderNs = DEFAULT_TARGET_FRAME_NS;
    private long smoothedJitterNs = 0L;
    private long targetFrameNs = DEFAULT_TARGET_FRAME_NS;
    private boolean unlimitedMode = true;
    private boolean lastFrameSkipped = false;

    public static int resolveEffectiveFpsCap(int limitFramerate, boolean vsyncEnabled, int monitorRefreshHz) {
        if (limitFramerate >= 1 && limitFramerate < UNLIMITED_FPS_THRESHOLD) {
            if (vsyncEnabled && monitorRefreshHz >= 1 && monitorRefreshHz < UNLIMITED_FPS_THRESHOLD) {
                return Math.min(limitFramerate, monitorRefreshHz);
            }
            return limitFramerate;
        }
        if (vsyncEnabled && monitorRefreshHz >= 1 && monitorRefreshHz < UNLIMITED_FPS_THRESHOLD) {
            return monitorRefreshHz;
        }
        return 0;
    }

    public void onFrameStart(long nowNs, int targetFpsLimit) {
        if (targetFpsLimit >= 1 && targetFpsLimit < UNLIMITED_FPS_THRESHOLD) {
            this.targetFrameNs = Math.max(4_000_000L, Math.min(100_000_000L, 1_000_000_000L / targetFpsLimit));
            this.unlimitedMode = false;
        } else {
            this.targetFrameNs = DEFAULT_TARGET_FRAME_NS;
            this.unlimitedMode = true;
        }
        if (hasLastFrame && !lastFrameSkipped) {
            long delta = nowNs - lastFrameStartNs;
            if (delta >= MIN_SAMPLE_DELTA_NS && delta < MAX_SAMPLE_DELTA_NS) {
                long absDeviation = Math.abs(delta - smoothedFrameNs);
                smoothedJitterNs = (long) (smoothedJitterNs * (1.0 - VARIANCE_ALPHA) + absDeviation * VARIANCE_ALPHA);
                smoothedFrameNs = (long) (smoothedFrameNs * (1.0 - EMA_ALPHA) + delta * EMA_ALPHA);
                long baseRender = Math.max(MIN_SAMPLE_DELTA_NS, delta - lastStreamingNs);
                smoothedBaseRenderNs = (long) (smoothedBaseRenderNs * (1.0 - EMA_ALPHA) + baseRender * EMA_ALPHA);
            }
        }
        lastFrameStartNs = nowNs;
        hasLastFrame = true;
        lastStreamingNs = 0L;
        lastFrameSkipped = false;
    }

    public void recordSkippedFrame() {
        this.lastFrameSkipped = true;
    }

    public void recordStreamingTime(long streamingNs) {
        this.lastStreamingNs = Math.max(0L, Math.min(MAX_SAMPLE_DELTA_NS, streamingNs));
    }

    public FrameBudgetPlan computeFrameBudgetPlan(long baseCaptureNs, long baseUploadNs, long elapsedSetupNs) {
        return computeFrameBudgetPlan(
                baseCaptureNs, baseUploadNs, elapsedSetupNs,
                targetFrameNs, smoothedFrameNs, smoothedBaseRenderNs,
                smoothedJitterNs, unlimitedMode, MIN_UNLIMITED_COMBINED_NS, false
        );
    }

    public FrameBudgetPlan computeFrameBudgetPlan(
            long baseCaptureNs,
            long baseUploadNs,
            long elapsedSetupNs,
            long unlimitedFloorNs,
            boolean nearChunksMissing
    ) {
        return computeFrameBudgetPlan(
                baseCaptureNs, baseUploadNs, elapsedSetupNs,
                targetFrameNs, smoothedFrameNs, smoothedBaseRenderNs,
                smoothedJitterNs, unlimitedMode, unlimitedFloorNs, nearChunksMissing
        );
    }

    public static FrameBudgetPlan computeFrameBudgetPlan(
            long baseCaptureNs,
            long baseUploadNs,
            long elapsedSetupNs,
            long targetFrameNs,
            long smoothedFrameNs,
            long smoothedBaseRenderNs,
            boolean unlimitedMode
    ) {
        return computeFrameBudgetPlan(
                baseCaptureNs, baseUploadNs, elapsedSetupNs,
                targetFrameNs, smoothedFrameNs, smoothedBaseRenderNs,
                0L, unlimitedMode, MIN_UNLIMITED_COMBINED_NS, false
        );
    }

    public static FrameBudgetPlan computeFrameBudgetPlan(
            long baseCaptureNs,
            long baseUploadNs,
            long elapsedSetupNs,
            long targetFrameNs,
            long smoothedFrameNs,
            long smoothedBaseRenderNs,
            long smoothedJitterNs,
            boolean unlimitedMode,
            long unlimitedFloorNs,
            boolean nearChunksMissing
    ) {
        long safeCapBase = Math.max(MIN_ADAPTIVE_BUDGET_NS, Math.min(20_000_000L, baseCaptureNs));
        long safeUpBase = Math.max(MIN_ADAPTIVE_BUDGET_NS, Math.min(20_000_000L, baseUploadNs));
        if (nearChunksMissing) {
            long capCeiling = Math.max(6_000_000L, safeCapBase);
            long upCeiling = Math.max(6_000_000L, safeUpBase);
            safeCapBase = Math.min(capCeiling, (safeCapBase * 135L) / 100L);
            safeUpBase = Math.min(upCeiling, (safeUpBase * 135L) / 100L);
        }
        long combinedMax = Math.min(20_000_000L, safeCapBase + safeUpBase);
        long clampedSmoothed = Math.max(0L, Math.min(MAX_EFFECTIVE_FRAME_NS, smoothedFrameNs));
        long clampedJitterHalf = Math.max(0L, Math.min(MAX_EFFECTIVE_FRAME_NS, smoothedJitterNs)) / 2L;
        long effectiveFrameNs = clampedSmoothed + clampedJitterHalf;
        long combined = computeCombinedStreamingBudget(
                combinedMax, elapsedSetupNs, targetFrameNs, effectiveFrameNs,
                smoothedBaseRenderNs, unlimitedMode, unlimitedFloorNs);
        long totalBase = safeCapBase + safeUpBase;
        long captureShare = (combined * safeCapBase) / totalBase;
        long capture = Math.min(safeCapBase, Math.max(MIN_ADAPTIVE_BUDGET_NS, captureShare));
        long upload = Math.min(safeUpBase, Math.max(MIN_ADAPTIVE_BUDGET_NS, combined - capture));
        return new FrameBudgetPlan(capture, upload, combined);
    }

    public long computeAdaptiveBudget(long baseBudgetNs, long elapsedSetupNs) {
        return computeAdaptiveBudget(baseBudgetNs, elapsedSetupNs, targetFrameNs, smoothedFrameNs);
    }

    public long computeCombinedStreamingBudget(long maxCombinedBudgetNs, long elapsedSetupNs) {
        return computeCombinedStreamingBudget(
                maxCombinedBudgetNs, elapsedSetupNs, targetFrameNs, smoothedFrameNs,
                smoothedBaseRenderNs, unlimitedMode, MIN_UNLIMITED_COMBINED_NS);
    }

    public static long computeCombinedStreamingBudget(
            long maxCombinedBudgetNs,
            long elapsedSetupNs,
            long targetFrameNs,
            long smoothedFrameNs,
            long smoothedBaseRenderNs,
            boolean unlimitedMode
    ) {
        return computeCombinedStreamingBudget(
                maxCombinedBudgetNs, elapsedSetupNs, targetFrameNs, smoothedFrameNs,
                smoothedBaseRenderNs, unlimitedMode, MIN_UNLIMITED_COMBINED_NS);
    }

    public static long computeCombinedStreamingBudget(
            long maxCombinedBudgetNs,
            long elapsedSetupNs,
            long targetFrameNs,
            long smoothedFrameNs,
            long smoothedBaseRenderNs,
            boolean unlimitedMode,
            long unlimitedFloorNs
    ) {
        long budget = computeAdaptiveBudget(maxCombinedBudgetNs, elapsedSetupNs, targetFrameNs, smoothedFrameNs);
        long safeTarget = Math.max(4_000_000L, Math.min(100_000_000L, targetFrameNs));
        long safeFloor = Math.max(MIN_ADAPTIVE_BUDGET_NS, Math.min(5_000_000L, unlimitedFloorNs));
        if (unlimitedMode && smoothedBaseRenderNs > 0L && smoothedBaseRenderNs < safeTarget) {
            long proportionalCap = Math.max(safeFloor, (smoothedBaseRenderNs * 32L) / 100L);
            budget = Math.min(budget, proportionalCap);
        }
        return Math.max(MIN_ADAPTIVE_BUDGET_NS, budget);
    }

    public static long computeAdaptiveBudget(
            long baseBudgetNs,
            long elapsedSetupNs,
            long targetFrameNs,
            long smoothedFrameNs
    ) {
        long safeBase = Math.max(MIN_ADAPTIVE_BUDGET_NS, Math.min(20_000_000L, baseBudgetNs));
        long safeTarget = Math.max(4_000_000L, Math.min(100_000_000L, targetFrameNs));
        long safeElapsed = Math.max(0L, elapsedSetupNs);
        long remaining = safeTarget - RENDER_RESERVE_NS - safeElapsed;
        if (remaining <= MIN_ADAPTIVE_BUDGET_NS) {
            return MIN_ADAPTIVE_BUDGET_NS;
        }
        long capped = Math.min(safeBase, remaining);
        if (smoothedFrameNs > safeTarget) {
            long overshoot = Math.min(MAX_EFFECTIVE_FRAME_NS, smoothedFrameNs - safeTarget);
            long penalty = Math.min(capped - MIN_ADAPTIVE_BUDGET_NS, (overshoot * 6L) / 10L);
            capped -= Math.max(0L, penalty);
        }
        return Math.max(MIN_ADAPTIVE_BUDGET_NS, capped);
    }

    public void reset() {
        lastFrameStartNs = 0L;
        hasLastFrame = false;
        lastStreamingNs = 0L;
        smoothedFrameNs = DEFAULT_TARGET_FRAME_NS;
        smoothedBaseRenderNs = DEFAULT_TARGET_FRAME_NS;
        smoothedJitterNs = 0L;
        targetFrameNs = DEFAULT_TARGET_FRAME_NS;
        unlimitedMode = true;
        lastFrameSkipped = false;
    }

    public long getSmoothedFrameNs() {
        return smoothedFrameNs;
    }

    public long getSmoothedBaseRenderNs() {
        return smoothedBaseRenderNs;
    }

    public long getSmoothedJitterNs() {
        return smoothedJitterNs;
    }

    public long getTargetFrameNs() {
        return targetFrameNs;
    }

    public boolean isUnlimitedMode() {
        return unlimitedMode;
    }
}
