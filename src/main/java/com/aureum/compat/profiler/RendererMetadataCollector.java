package com.aureum.compat.profiler;

import com.aureum.AureumMod;
import com.aureum.compat.ecosystem.AquaAcrobaticsCompatBridge;
import com.aureum.compat.ecosystem.DynamicModelCompatBridge;
import com.aureum.compat.ecosystem.ExternalSpriteSyncBridge;
import com.aureum.compat.ecosystem.UniversalTweaksCompatBridge;
import com.aureum.config.EngineConfig;
import com.aureum.config.HardwareAutoConfigurator;
import com.aureum.config.HardwareDetector;
import com.aureum.core.memory.OffHeapArenaManager;
import com.aureum.core.particle.ParticleCullingManager;
import com.aureum.debug.ChunkLoadMetrics;
import com.aureum.engine.WorldRenderer;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.features.animations.SmartAnimationTracker;
import com.aureum.features.ctm.CtmRegistry;
import com.aureum.features.fpsreducer.FpsReducerController;
import com.aureum.features.zoom.ZoomController;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

public final class RendererMetadataCollector {
    private static final Gson PRETTY_GSON = new GsonBuilder().setPrettyPrinting().create();
    private static volatile Supplier<String> lightingEngineSupplier = () -> "Vanilla";
    private static volatile Supplier<String> ecosystemSummarySupplier = () -> "None";

    private RendererMetadataCollector() {
    }

    public static void setLightingEngineSupplier(Supplier<String> supplier) {
        if (supplier != null) {
            lightingEngineSupplier = supplier;
        }
    }

    public static void setEcosystemSummarySupplier(Supplier<String> supplier) {
        if (supplier != null) {
            ecosystemSummarySupplier = supplier;
        }
    }

    public static String buildCompactComment() {
        EngineConfig cfg = AureumMod.getConfig();
        if (cfg == null) {
            return "";
        }
        WorldRenderer renderer = WorldRenderer.getInstance();
        HardwareAutoConfigurator.RuntimeSettings rt = AureumMod.getRuntimeSettings();
        String lighting = safeSupply(lightingEngineSupplier, "Vanilla");
        StringBuilder sb = new StringBuilder(128);
        sb.append("Aureum ").append(AureumMod.VERSION)
                .append(" | ").append(renderer.isActive() ? renderer.getBackendName() : "Idle")
                .append(" | Cull=").append(renderer.getActiveCullingModeLabel())
                .append(" | Light=").append(lighting)
                .append(" | DynLights=").append(cfg.dynamicLightMode);
        if (rt != null) {
            sb.append(" | Workers=").append(rt.meshingThreads())
                    .append(" | VRAM=").append(rt.vramBudgetMb()).append("MB");
        }
        return sb.toString();
    }

    public static String toPrettyJson(Map<String, JsonElement> metadata) {
        JsonObject root = new JsonObject();
        if (metadata != null) {
            for (Map.Entry<String, JsonElement> entry : metadata.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    root.add(entry.getKey(), entry.getValue());
                }
            }
        }
        return PRETTY_GSON.toJson(root);
    }

    public static Map<String, JsonElement> collect() {
        Map<String, JsonElement> out = new LinkedHashMap<>();
        EngineConfig cfg = AureumMod.getConfig();
        if (cfg == null || !cfg.enableFlareMetadataExport) {
            return out;
        }
        WorldRenderer renderer = WorldRenderer.getInstance();
        HardwareAutoConfigurator.RuntimeSettings rt = AureumMod.getRuntimeSettings();
        HardwareDetector.HardwareReport hw = AureumMod.getHardwareReport();
        String lightingEngine = safeSupply(lightingEngineSupplier, "Vanilla");
        String ecosystemSummary = safeSupply(ecosystemSummarySupplier, "None");

        out.put("Renderer", buildRendererSection(renderer, cfg, rt, lightingEngine, ecosystemSummary));
        out.put("LightingEngine", new JsonPrimitive(lightingEngine));
        out.put("Pipeline", buildPipelineSection(renderer, cfg, rt));
        out.put("Memory", buildMemorySection(renderer, cfg, rt));
        out.put("DynamicLights", buildDynamicLightsSection(renderer, cfg));
        out.put("Features", buildFeaturesSection(cfg));
        if (hw != null) {
            out.put("Hardware", buildHardwareSection(hw, rt));
        }
        out.put("Integrations", buildIntegrationsSection(lightingEngine));
        out.put("ChunkMetrics", buildChunkMetricsSection());
        out.put("Entities", buildEntitiesSection(renderer));
        return out;
    }

    private static JsonObject buildRendererSection(
            WorldRenderer renderer,
            EngineConfig cfg,
            HardwareAutoConfigurator.RuntimeSettings rt,
            String lightingEngine,
            String ecosystemSummary
    ) {
        JsonObject obj = new JsonObject();
        obj.addProperty("version", AureumMod.VERSION);
        obj.addProperty("active", renderer.isActive());
        obj.addProperty("circuitBreakerTripped", renderer.isCircuitBreakerTripped());
        obj.addProperty("backend", renderer.getBackendName());
        obj.addProperty("culling", renderer.getActiveCullingModeLabel());
        obj.addProperty("lightingEngine", lightingEngine);
        obj.addProperty("integrations", ecosystemSummary);
        obj.addProperty("sectionsUploaded", renderer.getUploadedSectionCount());
        obj.addProperty("sectionsVisible", renderer.getVisibleSectionCount());
        obj.addProperty("pendingMeshes", renderer.getPendingMeshCount());
        obj.addProperty("completedMeshes", renderer.getCompletedMeshCount());
        obj.addProperty("vramUsedMb", roundOneDecimal(renderer.getVramUsedBytes() / (1024.0 * 1024.0)));
        if (renderer.isActive()) {
            ChunkRenderBackend.BackendStats stats = renderer.getBackendStats();
            obj.addProperty("mdiDrawCalls", stats.lastFrameDrawCalls());
            obj.addProperty("activeRegions", stats.activeRegions());
            obj.addProperty("activeSections", stats.activeSections());
            obj.addProperty("builtSectionsTotal", renderer.getBuiltSectionsTotal());
            obj.addProperty("fallbackBlocks", renderer.getFallbackBlockCount());
            obj.addProperty("droppedCommands", stats.droppedCommands());
            obj.addProperty("failedAllocations", stats.failedAllocations());
            obj.addProperty("staleDiscarded", stats.staleSectionsDiscarded());
        }
        if (rt != null) {
            obj.addProperty("workerThreads", rt.meshingThreads());
            obj.addProperty("vramBudgetMb", rt.vramBudgetMb());
            obj.addProperty("captureBudgetMs", formatOneDecimal(rt.captureBudgetNs() / 1_000_000.0));
            obj.addProperty("uploadBudgetMs", formatOneDecimal(rt.uploadBudgetNs() / 1_000_000.0));
        }
        obj.addProperty("fovBias", formatTwoDecimals(cfg.chunkFovBiasStrength));
        obj.addProperty("verticalWeight", formatTwoDecimals(cfg.chunkVerticalDistanceWeight));
        return obj;
    }

    private static JsonObject buildPipelineSection(
            WorldRenderer renderer,
            EngineConfig cfg,
            HardwareAutoConfigurator.RuntimeSettings rt
    ) {
        JsonObject obj = new JsonObject();
        obj.addProperty("setupDiscoverRadialMs", roundTwoDecimals(renderer.getLastSetupDiscoverRadialNs() / 1_000_000.0));
        obj.addProperty("setupDrainDirtyMs", roundTwoDecimals(renderer.getLastSetupDrainDirtyNs() / 1_000_000.0));
        obj.addProperty("setupUploadMs", roundTwoDecimals(renderer.getLastSetupUploadNs() / 1_000_000.0));
        obj.addProperty("setupVisibilityCullMs", roundTwoDecimals(renderer.getLastSetupVisibilityCullNs() / 1_000_000.0));
        obj.addProperty("pendingMeshTasks", renderer.getPendingMeshTaskCount());
        obj.addProperty("completedMeshQueue", renderer.getCompletedMeshQueueSize());
        obj.addProperty("circularRenderDistance", cfg.enableCircularRenderDistance);
        obj.addProperty("caveCulling", cfg.enableCaveCulling);
        if (rt != null) {
            obj.addProperty("captureBudgetMs", roundOneDecimal(rt.captureBudgetNs() / 1_000_000.0));
            obj.addProperty("uploadBudgetMs", roundOneDecimal(rt.uploadBudgetNs() / 1_000_000.0));
        }
        return obj;
    }

    private static JsonObject buildMemorySection(
            WorldRenderer renderer,
            EngineConfig cfg,
            HardwareAutoConfigurator.RuntimeSettings rt
    ) {
        JsonObject obj = new JsonObject();
        obj.addProperty("vramUsedMb", roundOneDecimal(renderer.getVramUsedBytes() / (1024.0 * 1024.0)));
        obj.addProperty("vramPreset", String.valueOf(cfg.vramPreset));
        if (rt != null) {
            obj.addProperty("vramBudgetMb", rt.vramBudgetMb());
        }
        OffHeapArenaManager arena = AureumMod.getOffHeapArenaManager();
        if (arena != null) {
            JsonObject offHeap = new JsonObject();
            offHeap.addProperty("inUseMb", roundOneDecimal(arena.getInUseBytes() / (1024.0 * 1024.0)));
            offHeap.addProperty("retainedPoolMb", roundOneDecimal(arena.getRetainedPoolBytes() / (1024.0 * 1024.0)));
            offHeap.addProperty("maxRetainedMb", roundOneDecimal(arena.getMaxRetainedBytes() / (1024.0 * 1024.0)));
            offHeap.addProperty("pooledBuffers", arena.getPooledBufferCount());
            offHeap.addProperty("underPressure", arena.isUnderMemoryPressure());
            obj.add("offHeapArena", offHeap);
        }
        Runtime jvm = Runtime.getRuntime();
        JsonObject heap = new JsonObject();
        long usedMb = Math.max(0L, jvm.totalMemory() - jvm.freeMemory()) / (1024L * 1024L);
        heap.addProperty("usedMb", usedMb);
        heap.addProperty("allocatedMb", jvm.totalMemory() / (1024L * 1024L));
        heap.addProperty("maxMb", jvm.maxMemory() / (1024L * 1024L));
        obj.add("jvmHeap", heap);
        return obj;
    }

    private static JsonObject buildDynamicLightsSection(WorldRenderer renderer, EngineConfig cfg) {
        JsonObject obj = new JsonObject();
        obj.addProperty("mode", String.valueOf(cfg.dynamicLightMode));
        obj.addProperty("activeLights", renderer.getActiveDynamicLightCount());
        obj.addProperty("disableInLiquids", cfg.disableLightsInLiquids);
        return obj;
    }

    private static JsonObject buildFeaturesSection(EngineConfig cfg) {
        JsonObject obj = new JsonObject();
        obj.addProperty("clearWater", cfg.enableClearWater);
        obj.addProperty("fastLeavesFill", cfg.enableFastLeavesFill);
        obj.addProperty("fastClouds", cfg.enableFastClouds);
        obj.addProperty("fastWeather", cfg.enableFastWeather);
        obj.addProperty("fastTesrBatching", cfg.enableFastTesrBatching);
        obj.addProperty("smartAnimationsUpdated", SmartAnimationTracker.getLastUpdatedCount());
        obj.addProperty("smartAnimationsTotal", SmartAnimationTracker.getLastTotalCount());
        obj.addProperty("particlesRendered", ParticleCullingManager.getLastFrameRendered());
        obj.addProperty("particlesCulled", ParticleCullingManager.getLastFrameCulled());
        obj.addProperty("fpsReducerCap", FpsReducerController.getInstance().getActiveCap(0));
        obj.addProperty("zoomActive", ZoomController.getInstance().isZoomActive());
        obj.addProperty("ctmActive", CtmRegistry.getInstance().isStitchedWithCtmEnabled());
        obj.addProperty("cemEnabled", cfg.enableCem);
        obj.addProperty("customSkyEnabled", cfg.enableCustomSky);
        return obj;
    }

    private static JsonObject buildHardwareSection(
            HardwareDetector.HardwareReport hw,
            HardwareAutoConfigurator.RuntimeSettings rt
    ) {
        JsonObject obj = new JsonObject();
        obj.addProperty("tier", hw.tier().label());
        obj.addProperty("gpuRenderer", hw.gpuRenderer());
        obj.addProperty("gpuVendor", hw.gpuVendor());
        obj.addProperty("gpuClass", hw.gpuClass().label());
        obj.addProperty("opengl", hw.glMajor() + "." + hw.glMinor());
        obj.addProperty("detectedVramMb", hw.detectedVramMb());
        obj.addProperty("systemRamMb", hw.memory().systemTotalMb());
        obj.addProperty("cpuThreads", hw.cpu().logicalThreads());
        if (rt != null) {
            obj.addProperty("workerThreads", rt.meshingThreads());
        }
        return obj;
    }

    private static JsonObject buildIntegrationsSection(String lightingEngine) {
        JsonObject obj = new JsonObject();
        obj.addProperty("lightingEngine", lightingEngine);
        obj.addProperty("profiler", ProfilerRegistry.statusSummary());
        obj.addProperty("spriteSync", ExternalSpriteSyncBridge.statusSummary());
        obj.addProperty("dynamicModels", DynamicModelCompatBridge.statusSummary());
        obj.addProperty("universalTweaks", UniversalTweaksCompatBridge.statusSummary());
        obj.addProperty("aquaAcrobatics", AquaAcrobaticsCompatBridge.isPresent());
        return obj;
    }

    private static JsonObject buildChunkMetricsSection() {
        ChunkLoadMetrics clm = ChunkLoadMetrics.getInstance();
        JsonObject obj = new JsonObject();
        obj.addProperty("chunksLoadedTotal", clm.getChunksLoadedTotal());
        obj.addProperty("sectionsScheduledTotal", clm.getSectionsScheduledTotal());
        obj.addProperty("handleChunkAvgMs", roundTwoDecimals(clm.getHandleChunkAvgMs()));
        obj.addProperty("handleChunkMaxMs", roundTwoDecimals(clm.getHandleChunkMaxMs()));
        obj.addProperty("remeshPerChunkRatio", roundTwoDecimals(clm.getRemeshPerChunkRatio()));
        obj.addProperty("opacityRebuildsTotal", clm.getOpacityRebuildsTotal());
        return obj;
    }

    private static JsonObject buildEntitiesSection(WorldRenderer renderer) {
        JsonObject obj = new JsonObject();
        obj.addProperty("total", renderer.getLastEntitiesTotal());
        obj.addProperty("rendered", renderer.getLastEntitiesRendered());
        obj.addProperty("hidden", renderer.getLastEntitiesHidden());
        return obj;
    }

    private static String safeSupply(Supplier<String> supplier, String fallback) {
        try {
            String value = supplier.get();
            return value != null && !value.isEmpty() ? value : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static double roundOneDecimal(double value) {
        return Double.isFinite(value) ? Math.round(value * 10.0) / 10.0 : 0.0;
    }

    private static double roundTwoDecimals(double value) {
        return Double.isFinite(value) ? Math.round(value * 100.0) / 100.0 : 0.0;
    }

    private static String formatOneDecimal(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    private static String formatTwoDecimals(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }
}
