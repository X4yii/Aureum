package com.aureum.features.fpsreducer;

public enum FpsReducerState {
    ACTIVE,
    IDLE,
    UNFOCUSED,
    MINIMIZED;

    public boolean isReduced() {
        return this != ACTIVE;
    }

    public record ReductionSnapshot(
            FpsReducerState state,
            int targetFps,
            int activeCap,
            float volumeMultiplier,
            boolean pauseAnimations
    ) {
    }
}
