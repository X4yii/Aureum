package com.aureum.api;

import com.aureum.AureumMod;
import com.aureum.config.AureumConfig;
import com.aureum.config.ProfileManager;
import com.aureum.engine.AureumWorldRenderer;
import com.aureum.engine.backend.ChunkRenderBackend;

/**
 * Stable telemetry API for external profilers (e.g. XProfiler) without fragile reflection.
 */
public final class AureumTelemetryApi {
    public record TelemetrySnapshot(
            boolean active,
            String backendName,
            String profile,
            int workers,
            int vramBudgetMb,
            long vramUsedBytes,
            int activeSections,
            int activeRegions,
            int visibleSections,
            int mdiCalls,
            long builtSectionsTotal,
            long fallbackBlocks,
            int droppedCommands,
            int failedAllocations,
            int staleDiscarded,
            String dynamicLightMode,
            int activeDynamicLights
    ) {
    }

    private AureumTelemetryApi() {
    }

    public static boolean isActive() {
        return AureumWorldRenderer.getInstance().isActive();
    }

    public static TelemetrySnapshot capture() {
        AureumWorldRenderer renderer = AureumWorldRenderer.getInstance();
        boolean active = renderer.isActive();
        ChunkRenderBackend.BackendStats stats = renderer.getBackendStats();
        ProfileManager.ResolvedProfile resolved = AureumMod.getResolvedProfile();
        AureumConfig cfg = AureumMod.getConfig();

        return new TelemetrySnapshot(
                active,
                active ? renderer.getBackendName() : "Fallback",
                resolved != null ? resolved.profile().name() : "UNKNOWN",
                resolved != null ? resolved.meshingThreads() : 0,
                resolved != null ? resolved.vramBudgetMb() : 0,
                stats.usedVramBytes(),
                stats.activeSections(),
                stats.activeRegions(),
                stats.visibleSections(),
                stats.lastFrameDrawCalls(),
                renderer.getBuiltSectionsTotal(),
                renderer.getFallbackBlockCount(),
                stats.droppedCommands(),
                stats.failedAllocations(),
                stats.staleSectionsDiscarded(),
                cfg != null && cfg.dynamicLightMode != null ? cfg.dynamicLightMode.name() : "OFF",
                renderer.getActiveDynamicLightCount()
        );
    }
}
