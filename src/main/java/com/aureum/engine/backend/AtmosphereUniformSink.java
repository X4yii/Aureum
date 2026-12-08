package com.aureum.engine.backend;

public interface AtmosphereUniformSink {
    void setFogState(int fogMode, float fogR, float fogG, float fogB, float fogStart, float fogEnd, float fogDensity);

    default void setCustomFogEnabled(boolean enabled) {
    }

    default void setSkyFogState(
            boolean enabled,
            float skyR, float skyG, float skyB,
            float skyPlaneInvDist,
            float sunriseR, float sunriseG, float sunriseB, float sunriseA,
            float sunDirX, float sunDirY, float sunDirZ
    ) {
    }

    default void setCelestialFogState(
            float celestialAlpha,
            float moonUMin, float moonVMin, float moonUMax, float moonVMax
    ) {
    }
}
