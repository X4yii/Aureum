package com.aureum.features.fpsreducer;

import com.aureum.config.EngineConfig;

public final class FpsReducerPolicy {
    public static final long NANOS_PER_SECOND = 1_000_000_000L;

    private FpsReducerPolicy() {
    }

    public static FpsReducerState.ReductionSnapshot evaluate(
            EngineConfig cfg,
            boolean focused,
            boolean visible,
            long idleElapsedNs,
            boolean manualReduced,
            int vanillaLimit
    ) {
        if (cfg == null) {
            return new FpsReducerState.ReductionSnapshot(FpsReducerState.ACTIVE, vanillaLimit, 0, 1.0f, false);
        }
        return evaluate(
                cfg.enableFpsReducer,
                focused,
                visible,
                idleElapsedNs,
                cfg.idleTimeoutSeconds,
                manualReduced,
                cfg.unfocusedMaxFps,
                cfg.minimizedMaxFps,
                cfg.idleMaxFps,
                cfg.fpsReducerVolume,
                cfg.fpsReducerPauseAnimations,
                vanillaLimit
        );
    }

    public static FpsReducerState.ReductionSnapshot evaluate(
            boolean enabled,
            boolean focused,
            boolean visible,
            long idleElapsedNs,
            int idleTimeoutSeconds,
            boolean manualReduced,
            int unfocusedMaxFps,
            int minimizedMaxFps,
            int idleMaxFps,
            float backgroundVolume,
            boolean pauseAnimationsOnReduce,
            int vanillaLimit
    ) {
        if (!enabled) {
            return new FpsReducerState.ReductionSnapshot(FpsReducerState.ACTIVE, vanillaLimit, 0, 1.0f, false);
        }

        if (!visible) {
            int cap = minimizedMaxFps > 0 ? minimizedMaxFps : (!focused && unfocusedMaxFps > 0 ? unfocusedMaxFps : 0);
            float volume = sanitizeVolume(backgroundVolume);
            if (cap > 0) {
                int effective = applyCap(vanillaLimit, cap);
                return new FpsReducerState.ReductionSnapshot(
                        FpsReducerState.MINIMIZED, effective, effective, volume, pauseAnimationsOnReduce);
            }
            return new FpsReducerState.ReductionSnapshot(
                    FpsReducerState.MINIMIZED, vanillaLimit, 0, volume, pauseAnimationsOnReduce);
        }

        if (!focused) {
            float volume = sanitizeVolume(backgroundVolume);
            if (unfocusedMaxFps > 0) {
                int effective = applyCap(vanillaLimit, unfocusedMaxFps);
                return new FpsReducerState.ReductionSnapshot(
                        FpsReducerState.UNFOCUSED, effective, effective, volume, pauseAnimationsOnReduce);
            }
            return new FpsReducerState.ReductionSnapshot(
                    FpsReducerState.UNFOCUSED, vanillaLimit, 0, volume, pauseAnimationsOnReduce);
        }

        if (manualReduced || isIdleTimedOut(idleElapsedNs, idleTimeoutSeconds)) {
            if (idleMaxFps > 0) {
                int effective = applyCap(vanillaLimit, idleMaxFps);
                return new FpsReducerState.ReductionSnapshot(
                        FpsReducerState.IDLE, effective, effective, 1.0f, pauseAnimationsOnReduce);
            }
            return new FpsReducerState.ReductionSnapshot(
                    FpsReducerState.IDLE, vanillaLimit, 0, 1.0f, pauseAnimationsOnReduce);
        }

        return new FpsReducerState.ReductionSnapshot(FpsReducerState.ACTIVE, vanillaLimit, 0, 1.0f, false);
    }

    public static boolean isIdleTimedOut(long idleElapsedNs, int idleTimeoutSeconds) {
        if (idleTimeoutSeconds <= 0 || idleElapsedNs < 0L) {
            return false;
        }
        long thresholdNs = (long) idleTimeoutSeconds * NANOS_PER_SECOND;
        return idleElapsedNs >= thresholdNs;
    }

    public static int applyCap(int vanillaLimit, int cap) {
        if (cap <= 0) {
            return vanillaLimit;
        }
        return vanillaLimit > 0 ? Math.min(vanillaLimit, cap) : cap;
    }

    public static float sanitizeVolume(float volume) {
        if (!Float.isFinite(volume)) {
            return 1.0f;
        }
        return Math.max(0.0f, Math.min(1.0f, volume));
    }
}
