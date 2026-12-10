package com.aureum.engine.lighting;

import com.aureum.AureumMod;

public final class LightingEngineRegistry {
    private static volatile LightingEngineBridge activeBridge;

    private LightingEngineRegistry() {
    }

    public static LightingEngineBridge active() {
        LightingEngineBridge current = activeBridge;
        if (current != null) {
            return current;
        }
        return initialize();
    }

    private static synchronized LightingEngineBridge initialize() {
        if (activeBridge != null) {
            return activeBridge;
        }
        PulsarLightingAdapter pulsar = PulsarLightingAdapter.tryCreate();
        if (pulsar != null) {
            activeBridge = pulsar;
            AureumMod.LOGGER.info("Lighting engine integration active: Pulsar (SWMR nibbles, directional light, RGB & dynamic light hooks).");
            return pulsar;
        }
        AlfheimLightingAdapter alfheim = AlfheimLightingAdapter.tryCreate();
        if (alfheim != null) {
            activeBridge = alfheim;
            AureumMod.LOGGER.info("Lighting engine integration active: Alfheim ({}).", alfheim.statusSummary());
            return alfheim;
        }
        activeBridge = VanillaLightingAdapter.INSTANCE;
        return activeBridge;
    }

    public static boolean isPulsarActive() {
        return active() instanceof PulsarLightingAdapter;
    }

    public static boolean isAlfheimActive() {
        return active() instanceof AlfheimLightingAdapter;
    }

    public static String statusSummary() {
        return active().statusSummary();
    }

    static void overrideForTesting(LightingEngineBridge bridge) {
        activeBridge = bridge;
    }

    static void resetForTesting() {
        activeBridge = null;
    }
}
