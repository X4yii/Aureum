package com.aureum.debug;

import com.aureum.AureumMod;
import com.aureum.compat.profiler.ProfilerRegistry;
import com.aureum.config.HardwareAutoConfigurator;
import com.aureum.config.HardwareDetector;
import com.aureum.core.FrameTimeTracker;
import com.aureum.core.memory.OffHeapArenaManager;
import com.aureum.core.particle.ParticleCullingManager;
import com.aureum.engine.WorldRenderer;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.engine.lighting.LightingEngineRegistry;
import com.aureum.features.animations.SmartAnimationTracker;
import net.minecraft.client.Minecraft;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

public final class DebugOverlay {
    private static final long REFRESH_INTERVAL_NS = 250_000_000L;
    private final java.util.List<String> cachedLines = new java.util.ArrayList<>(16);
    private long lastRefreshNs = 0L;

    @SubscribeEvent
    public void onDebugOverlayText(RenderGameOverlayEvent.Text event) {
        WorldRenderer renderer = WorldRenderer.getInstance();
        FrameTimeTracker tracker = FrameTimeTracker.getInstance();

        if (!Minecraft.getMinecraft().gameSettings.showDebugInfo || !AureumMod.getConfig().enableF3Overlay) {
            return;
        }

        long now = System.nanoTime();
        if (!cachedLines.isEmpty() && now - lastRefreshNs < REFRESH_INTERVAL_NS) {
            event.getRight().addAll(cachedLines);
            return;
        }
        lastRefreshNs = now;
        cachedLines.clear();
        java.util.List<String> out = cachedLines;

        HardwareDetector.HardwareReport hw = AureumMod.getHardwareReport();
        HardwareAutoConfigurator.RuntimeSettings runtime = AureumMod.getRuntimeSettings();
        OffHeapArenaManager arena = AureumMod.getOffHeapArenaManager();

        out.add("");
        String header = "[Aureum] v" + AureumMod.VERSION;
        if (ProfilerRegistry.isSamplingActive()) {
            String summary = ProfilerRegistry.activeSamplerSummary();
            header += summary != null && !summary.isEmpty()
                    ? " [Flare Recording: " + summary + "]"
                    : " [Flare Recording]";
        }
        out.add(header);
        String flareRenderTiming = ProfilerRegistry.clientRenderTimingSummary();
        if (flareRenderTiming != null && !flareRenderTiming.isEmpty()) {
            out.add("Flare Render: " + flareRenderTiming);
        }
        if (hw != null && runtime != null) {
            String backend;
            if (renderer.isActive()) {
                backend = renderer.getBackendName() + " (Active)";
            } else if (renderer.isCircuitBreakerTripped()) {
                backend = "Circuit Breaker Tripped";
            } else {
                backend = "GL45MDI (Idle)";
            }
            out.add("Backend: " + backend + " | VRAM Preset: " + AureumMod.getConfig().vramPreset);
            out.add(String.format("GPU: %s (GL %d.%d)", hw.gpuRenderer(), hw.glMajor(), hw.glMinor()));
            out.add(String.format("Caps: MDI=%s Storage=%s DrawParams=%s",
                    hw.supportsMultiDrawIndirect(), hw.supportsBufferStorage(), hw.supportsShaderDrawParameters()));
            out.add(String.format("Workers: %d | VRAM Budget: %d MB | Light: %s",
                    runtime.meshingThreads(), runtime.vramBudgetMb(),
                    LightingEngineRegistry.statusSummary()));
        } else {
            out.add("HardwareDetector: awaiting render thread");
        }

        if (renderer.isActive()) {
            ChunkRenderBackend.BackendStats stats = renderer.getBackendStats();
            out.add(String.format("MDI Calls: %d | Regions: %d | Sections: %d (%d vis) | Cull: %s",
                    stats.lastFrameDrawCalls(), stats.activeRegions(), stats.activeSections(), stats.visibleSections(),
                    renderer.getEffectiveTerrainCullingMode()));
            out.add(String.format("VRAM: %d KB | Built: %d | Fallback: %d",
                    stats.usedVramBytes() / 1024L, renderer.getBuiltSectionsTotal(), renderer.getFallbackBlockCount()));
            double capMs = (renderer.getLastSetupDiscoverRadialNs() + renderer.getLastSetupDrainDirtyNs()) / 1_000_000.0;
            double upMs = renderer.getLastSetupUploadNs() / 1_000_000.0;
            double cullMs = renderer.getLastSetupVisibilityCullNs() / 1_000_000.0;
            out.add(String.format(java.util.Locale.ROOT, "Setup: cap=%.2fms up=%.2fms cull=%.2fms | Q: pend=%d done=%d",
                    capMs, upMs, cullMs, renderer.getPendingMeshTaskCount(), renderer.getCompletedMeshQueueSize()));
            out.add(String.format("DynLights: %d | AnimSprites: %d/%d | Particles: %d (-%d)",
                    renderer.getActiveDynamicLightCount(),
                    SmartAnimationTracker.getLastUpdatedCount(),
                    SmartAnimationTracker.getLastTotalCount(),
                    ParticleCullingManager.getLastFrameRendered(),
                    ParticleCullingManager.getLastFrameCulled()));
            if (stats.droppedCommands() > 0 || stats.failedAllocations() > 0 || stats.staleSectionsDiscarded() > 0) {
                out.add(String.format("Drops: %d | AllocFail: %d | Stale: %d",
                        stats.droppedCommands(), stats.failedAllocations(), stats.staleSectionsDiscarded()));
            }
        }

        ChunkLoadMetrics clm = ChunkLoadMetrics.getInstance();
        if (clm.getChunksLoadedTotal() > 0L) {
            out.add(String.format(java.util.Locale.ROOT, "ChunkNet: %.2f/%.2f ms | Sec/Chunk: %.2f | OpGrid: %d",
                    clm.getHandleChunkAvgMs(), clm.getHandleChunkMaxMs(),
                    clm.getRemeshPerChunkRatio(), clm.getOpacityRebuildsTotal()));
        }

        if (arena != null) {
            out.add(String.format("Off-Heap: %d KB used / %d KB alloc (%d pooled)",
                    arena.getInUseBytes() / 1024L,
                    arena.getTotalAllocatedBytes() / 1024L,
                    arena.getPooledBufferCount()));
        }

        if (tracker.hasSamples()) {
            out.add(String.format(java.util.Locale.ROOT, "Frametime P95: %.2f ms | P99: %.2f ms",
                    tracker.getP95Ms(), tracker.getP99Ms()));
        }
        event.getRight().addAll(cachedLines);
    }
}
