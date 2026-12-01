package com.aureum.api;

import com.aureum.AureumMod;
import com.aureum.config.AureumConfig;
import com.aureum.config.HardwareAutoConfigurator;
import com.aureum.engine.AureumWorldRenderer;
import com.aureum.engine.backend.ChunkRenderBackend;

@AureumExperimentalApi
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
        public static final TelemetrySnapshot INACTIVE = new TelemetrySnapshot(
                false, "Fallback", "UNKNOWN", 0, 0, 0L, 0, 0, 0, 0, 0L, 0L, 0, 0, 0, "OFF", 0
        );
    }

    public record SetupTerrainProfile(
            long prepareFrameNs,
            long dynLightsNs,
            long alfheimFlushNs,
            long drainDirtyNs,
            long uploadNs,
            long visibilityCullNs,
            long discoverRadialNs,
            int dirtyQueueSize,
            int neighborDirtyQueueSize,
            int pendingMeshTasks,
            int completedMeshQueueSize
    ) {
        public static final SetupTerrainProfile EMPTY = new SetupTerrainProfile(
                0L, 0L, 0L, 0L, 0L, 0L, 0L, 0, 0, 0, 0
        );
    }

    private static volatile TelemetrySnapshot latestPublished = TelemetrySnapshot.INACTIVE;

    private AureumTelemetryApi() {
    }

    public static boolean isActive() {
        return AureumWorldRenderer.getInstance().isActive();
    }

    public static void publishOnRenderThread() {
        latestPublished = captureLive();
    }

    public static void publishInactive() {
        latestPublished = TelemetrySnapshot.INACTIVE;
    }

    public static TelemetrySnapshot capture() {
        TelemetrySnapshot snap = latestPublished;
        if (snap != null && (snap.active() || !AureumWorldRenderer.getInstance().isActive())) {
            return snap;
        }
        return captureLive();
    }

    public static SetupTerrainProfile captureSetupProfile() {
        AureumWorldRenderer r = AureumWorldRenderer.getInstance();
        if (!r.isActive()) {
            return SetupTerrainProfile.EMPTY;
        }
        return new SetupTerrainProfile(
                r.getLastSetupPrepareFrameNs(),
                r.getLastSetupDynLightsNs(),
                r.getLastSetupAlfheimFlushNs(),
                r.getLastSetupDrainDirtyNs(),
                r.getLastSetupUploadNs(),
                r.getLastSetupVisibilityCullNs(),
                r.getLastSetupDiscoverRadialNs(),
                r.getDirtyQueueSize(),
                r.getNeighborDirtyQueueSize(),
                r.getPendingMeshTaskCount(),
                r.getCompletedMeshQueueSize()
        );
    }

    private static TelemetrySnapshot captureLive() {
        AureumWorldRenderer renderer = AureumWorldRenderer.getInstance();
        boolean active = renderer.isActive();
        ChunkRenderBackend.BackendStats stats = renderer.getBackendStats();
        HardwareAutoConfigurator.RuntimeSettings resolved = AureumMod.getRuntimeSettings();
        AureumConfig cfg = AureumMod.getConfig();

        return new TelemetrySnapshot(
                active,
                active ? renderer.getBackendName() : "Fallback",
                cfg != null && cfg.vramPreset != null ? cfg.vramPreset.name() : "AUTO",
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
