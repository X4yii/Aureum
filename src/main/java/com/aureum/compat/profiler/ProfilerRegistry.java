package com.aureum.compat.profiler;

import com.aureum.AureumMod;

public final class ProfilerRegistry {
    private static volatile ProfilerBridge activeBridge;

    private ProfilerRegistry() {
    }

    public static ProfilerBridge active() {
        ProfilerBridge current = activeBridge;
        if (current != null) {
            return current;
        }
        return initialize();
    }

    private static synchronized ProfilerBridge initialize() {
        if (activeBridge != null) {
            return activeBridge;
        }
        FlareProfilerAdapter flare = FlareProfilerAdapter.tryCreate();
        if (flare != null) {
            activeBridge = flare;
            AureumMod.LOGGER.info("Profiler bridge active: Flare (deep telemetry + sampler integration).");
            return flare;
        }
        activeBridge = NoOpProfilerBridge.INSTANCE;
        return activeBridge;
    }

    public static boolean isSamplingActive() {
        return active().isSamplingActive();
    }

    public static String activeSamplerSummary() {
        return active().activeSamplerSummary();
    }

    public static String clientRenderTimingSummary() {
        return active().clientRenderTimingSummary();
    }

    public static void onClientTick() {
        active().onClientTick();
    }

    public static Object wrapFlareMetadataProvider(Object originalProvider) {
        return active().wrapMetadataProvider(originalProvider);
    }

    public static String statusSummary() {
        ProfilerBridge bridge = active();
        if (!bridge.isAvailable()) {
            return "None";
        }
        if (bridge.isSamplingActive()) {
            String summary = bridge.activeSamplerSummary();
            return summary != null && !summary.isEmpty()
                    ? bridge.name() + " (Recording: " + summary + ")"
                    : bridge.name() + " (Recording)";
        }
        boolean exportEnabled = AureumMod.getConfig().enableFlareMetadataExport;
        String timing = bridge.clientRenderTimingSummary();
        String base = bridge.name() + (exportEnabled ? " (Ready)" : " (Metadata Off)");
        return timing != null && !timing.isEmpty() ? base + " | Render " + timing : base;
    }

    static void overrideForTesting(ProfilerBridge bridge) {
        activeBridge = bridge;
    }

    static void resetForTesting() {
        activeBridge = null;
    }
}
