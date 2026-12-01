package com.aureum.debug;

import com.aureum.AureumMod;
import com.aureum.compat.AlfheimCompat;
import com.aureum.config.HardwareAutoConfigurator;
import com.aureum.config.HardwareDetector;
import com.aureum.core.FrameTimeTracker;
import com.aureum.core.memory.OffHeapArenaManager;
import com.aureum.core.particle.ParticleCullingManager;
import com.aureum.engine.AureumWorldRenderer;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.features.animations.SmartAnimationTracker;
import net.minecraft.client.Minecraft;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

public final class AureumF3Overlay {
    @SubscribeEvent
    public void onDebugOverlayText(RenderGameOverlayEvent.Text event) {
        AureumWorldRenderer renderer = AureumWorldRenderer.getInstance();
        FrameTimeTracker tracker = FrameTimeTracker.getInstance();

        if (!Minecraft.getMinecraft().gameSettings.showDebugInfo || !AureumMod.getConfig().enableF3Overlay) {
            return;
        }

        HardwareDetector.HardwareReport hw = AureumMod.getHardwareReport();
        HardwareAutoConfigurator.RuntimeSettings runtime = AureumMod.getRuntimeSettings();
        OffHeapArenaManager arena = AureumMod.getOffHeapArenaManager();

        event.getRight().add("");
        event.getRight().add("[Aureum] v" + AureumMod.VERSION);
        if (hw != null && runtime != null) {
            String backend;
            if (renderer.isActive()) {
                backend = renderer.getBackendName() + " (Active)";
            } else if (renderer.isCircuitBreakerTripped()) {
                backend = "Vanilla Fallback (Circuit Breaker)";
            } else if (!AureumMod.getConfig().enableChunkRenderer) {
                backend = "Vanilla (MDI Disabled)";
            } else if (runtime.modernBackendActive()) {
                backend = "Modern MDI (Idle)";
            } else {
                backend = "Vanilla Fallback (Unsupported GPU)";
            }
            event.getRight().add("Backend: " + backend + " | VRAM Preset: " + AureumMod.getConfig().vramPreset);
            event.getRight().add(String.format("GPU: %s (GL %d.%d)", hw.gpuRenderer(), hw.glMajor(), hw.glMinor()));
            event.getRight().add(String.format("Caps: MDI=%s Storage=%s DrawParams=%s",
                    hw.supportsMultiDrawIndirect(), hw.supportsBufferStorage(), hw.supportsShaderDrawParameters()));
            event.getRight().add(String.format("Workers: %d | VRAM Budget: %d MB | Light: %s",
                    runtime.meshingThreads(), runtime.vramBudgetMb(),
                    AlfheimCompat.isAlfheimPresent() ? "Alfheim" : "Vanilla"));
        } else {
            event.getRight().add("HardwareDetector: awaiting render thread");
        }

        if (renderer.isActive()) {
            ChunkRenderBackend.BackendStats stats = renderer.getBackendStats();
            event.getRight().add(String.format("MDI Calls: %d | Regions: %d | Sections: %d (%d vis)",
                    stats.lastFrameDrawCalls(), stats.activeRegions(), stats.activeSections(), stats.visibleSections()));
            event.getRight().add(String.format("VRAM: %d KB | Built: %d | Fallback: %d",
                    stats.usedVramBytes() / 1024L, renderer.getBuiltSectionsTotal(), renderer.getFallbackBlockCount()));
            event.getRight().add(String.format("DynLights: %d | AnimSprites: %d/%d | Particles: %d (-%d)",
                    renderer.getActiveDynamicLightCount(),
                    SmartAnimationTracker.getLastUpdatedCount(),
                    SmartAnimationTracker.getLastTotalCount(),
                    ParticleCullingManager.getLastFrameRendered(),
                    ParticleCullingManager.getLastFrameCulled()));
            if (stats.droppedCommands() > 0 || stats.failedAllocations() > 0 || stats.staleSectionsDiscarded() > 0) {
                event.getRight().add(String.format("Drops: %d | AllocFail: %d | Stale: %d",
                        stats.droppedCommands(), stats.failedAllocations(), stats.staleSectionsDiscarded()));
            }
        }

        if (arena != null) {
            event.getRight().add(String.format("Off-Heap: %d KB used / %d KB alloc (%d pooled)",
                    arena.getInUseBytes() / 1024L,
                    arena.getTotalAllocatedBytes() / 1024L,
                    arena.getPooledBufferCount()));
        }

        if (tracker.hasSamples()) {
            event.getRight().add(String.format("Frametime P95: %.2f ms | P99: %.2f ms",
                    tracker.getP95Ms(), tracker.getP99Ms()));
        }
    }
}
