package com.aureum.features.zoom;

import com.aureum.config.EngineConfig;

public final class ZoomMath {
    private static final float DEFAULT_DIVISOR = 4.0f;
    private static final float DEFAULT_SCROLL_STEP = 1.18f;
    private static final float DEFAULT_TRANSITION_SPEED = 1.0f;
    private static final float MAX_DT_SECONDS = 0.1f;
    private static final float SMOOTH_RATE = 14.0f;
    private static final float LINEAR_RATE = 4.5f;
    private static final float SCROLL_SMOOTH_RATE = 18.0f;
    private static final float SNAP_EPSILON = 0.001f;
    private static final float VIGNETTE_MAX_ALPHA = 0.55f;

    private ZoomMath() {
    }

    public static float clampDivisor(float value) {
        if (!Float.isFinite(value)) {
            return DEFAULT_DIVISOR;
        }
        return Math.max(EngineConfig.MIN_ZOOM_DIVISOR, Math.min(EngineConfig.MAX_ZOOM_DIVISOR, value));
    }

    public static float clampScrollStep(float step) {
        if (!Float.isFinite(step)) {
            return DEFAULT_SCROLL_STEP;
        }
        return Math.max(EngineConfig.MIN_ZOOM_SCROLL_STEP, Math.min(EngineConfig.MAX_ZOOM_SCROLL_STEP, step));
    }

    public static float clampTransitionSpeed(float speed) {
        if (!Float.isFinite(speed)) {
            return DEFAULT_TRANSITION_SPEED;
        }
        return Math.max(EngineConfig.MIN_ZOOM_TRANSITION_SPEED, Math.min(EngineConfig.MAX_ZOOM_TRANSITION_SPEED, speed));
    }

    public static float clampDt(float dtSeconds) {
        if (!Float.isFinite(dtSeconds) || dtSeconds <= 0.0f) {
            return 0.0f;
        }
        return Math.min(MAX_DT_SECONDS, dtSeconds);
    }

    public static float applyScroll(float currentDivisor, int wheelDelta, float scrollStep) {
        float base = clampDivisor(currentDivisor);
        if (wheelDelta == 0) {
            return base;
        }
        float step = clampScrollStep(scrollStep);
        float factor = wheelDelta > 0 ? step : (1.0f / step);
        return clampDivisor(base * factor);
    }

    public static float stepProgress(
            float currentProgress,
            boolean zooming,
            EngineConfig.ZoomTransition transition,
            float speed,
            float dtSeconds
    ) {
        float current = clamp01(currentProgress);
        float target = zooming ? 1.0f : 0.0f;
        EngineConfig.ZoomTransition mode = transition != null ? transition : EngineConfig.ZoomTransition.SMOOTH;
        if (mode == EngineConfig.ZoomTransition.OFF) {
            return target;
        }
        if (current == target) {
            return target;
        }
        float dt = clampDt(dtSeconds);
        if (dt <= 0.0f) {
            return current;
        }
        float spd = clampTransitionSpeed(speed);
        if (mode == EngineConfig.ZoomTransition.SMOOTH) {
            float alpha = 1.0f - (float) Math.exp(-SMOOTH_RATE * spd * dt);
            float next = current + (target - current) * alpha;
            return Math.abs(target - next) < SNAP_EPSILON ? target : clamp01(next);
        }
        float delta = LINEAR_RATE * spd * dt;
        return zooming ? Math.min(1.0f, current + delta) : Math.max(0.0f, current - delta);
    }

    public static float evaluateEase(float progress, EngineConfig.ZoomTransition transition) {
        float p = clamp01(progress);
        if (transition == EngineConfig.ZoomTransition.EASE_OUT) {
            float inv = 1.0f - p;
            return 1.0f - inv * inv * inv;
        }
        return p;
    }

    public static float stepTargetDivisor(
            float currentTarget,
            float desiredTarget,
            EngineConfig.ZoomTransition transition,
            float speed,
            float dtSeconds
    ) {
        float desired = clampDivisor(desiredTarget);
        EngineConfig.ZoomTransition mode = transition != null ? transition : EngineConfig.ZoomTransition.SMOOTH;
        if (mode == EngineConfig.ZoomTransition.OFF) {
            return desired;
        }
        float current = clampDivisor(currentTarget);
        float dt = clampDt(dtSeconds);
        if (dt <= 0.0f) {
            return current;
        }
        float spd = clampTransitionSpeed(speed);
        float alpha = 1.0f - (float) Math.exp(-SCROLL_SMOOTH_RATE * spd * dt);
        float next = current + (desired - current) * alpha;
        return Math.abs(desired - next) < 0.005f ? desired : clampDivisor(next);
    }

    public static float interpolateDivisor(float easedProgress, float targetDivisor) {
        float eased = clamp01(easedProgress);
        if (eased <= 0.0f) {
            return 1.0f;
        }
        float target = clampDivisor(targetDivisor);
        if (eased >= 1.0f) {
            return target;
        }
        return (float) Math.pow(target, eased);
    }

    public static float computeZoomFov(float baseFov, float effectiveDivisor) {
        float fov = Float.isFinite(baseFov) && baseFov > 0.0f ? baseFov : 70.0f;
        float div = Float.isFinite(effectiveDivisor) ? Math.max(1.0f, effectiveDivisor) : 1.0f;
        return Math.max(1.0f, fov / div);
    }

    public static float computeMouseSensitivity(
            float baseSensitivity,
            float currentDivisor,
            float relativeSensitivity,
            EngineConfig.ZoomCinematicMode cinematicMode
    ) {
        if (!Float.isFinite(baseSensitivity) || baseSensitivity <= 0.0f) {
            return 0.0f;
        }
        float div = Float.isFinite(currentDivisor) ? Math.max(1.0f, currentDivisor) : 1.0f;
        float rel = clamp01(relativeSensitivity);
        float factor = 1.0f + ((1.0f / div) - 1.0f) * rel;
        if (cinematicMode == EngineConfig.ZoomCinematicMode.MULTIPLIED) {
            factor *= Math.max(0.15f, 1.0f / (float) Math.sqrt(div));
        }
        float scaled = baseSensitivity * factor;
        float minSens = Math.min(baseSensitivity, 0.01f);
        return Math.max(minSens, Math.min(baseSensitivity, scaled));
    }

    public static float computeVignetteAlpha(float easedProgress, boolean enabled) {
        if (!enabled) {
            return 0.0f;
        }
        return clamp01(easedProgress) * VIGNETTE_MAX_ALPHA;
    }

    public static float clamp01(float value) {
        if (!Float.isFinite(value) || value <= 0.0f) {
            return 0.0f;
        }
        return Math.min(1.0f, value);
    }
}
