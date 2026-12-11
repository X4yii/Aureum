package com.aureum.gui.settings;

import com.aureum.config.EngineConfig;
import com.aureum.engine.WorldRenderer;
import com.aureum.gui.VideoHotReloadCoordinator;

import java.util.Locale;

public final class InternalsSections implements SettingsSectionProvider {
    private static final String SEC_STREAMING = "Streaming & Prioritization";
    private static final String SEC_BUDGETS = "Frame Budgets & Upload Pacing";
    private static final String SEC_CULLING_CPU = "Culling & CPU Cadence";
    private static final String SEC_INTEGRATIONS = "Integrations & Diagnostics";

    @Override
    public SettingsCategory category() {
        return SettingsCategory.INTERNALS;
    }

    @Override
    public int order() {
        return 60;
    }

    @Override
    public void register(OptionRegistrar reg, SettingsContext ctx) {
        EngineConfig cfg = ctx.config();
        if (cfg == null) {
            return;
        }

        reg.addFloatSlider(SettingsCategory.INTERNALS, OptionOrigin.INTERNALS, SEC_STREAMING,
                "FOV Bias Strength", "Subtle angular weighting in chunk streaming priority (0.00 = pure Euclidean distance).",
                EngineConfig.MIN_CHUNK_FOV_BIAS, EngineConfig.MAX_CHUNK_FOV_BIAS, 0.02f,
                () -> cfg.chunkFovBiasStrength,
                v -> String.format(Locale.ROOT, "%.2f", v),
                v -> {
                    cfg.chunkFovBiasStrength = v;
                    VideoHotReloadCoordinator.applyInstant("FOV Bias", null);
                });

        reg.addFloatSlider(SettingsCategory.INTERNALS, OptionOrigin.INTERNALS, SEC_STREAMING,
                "Vertical Distance Weight", "Vertical axis weight in 3D Euclidean chunk priority scoring.",
                EngineConfig.MIN_CHUNK_VERTICAL_WEIGHT, EngineConfig.MAX_CHUNK_VERTICAL_WEIGHT, 0.05f,
                () -> cfg.chunkVerticalDistanceWeight,
                v -> String.format(Locale.ROOT, "%.2f", v),
                v -> {
                    cfg.chunkVerticalDistanceWeight = v;
                    VideoHotReloadCoordinator.applyInstant("Vertical Weight", null);
                });

        reg.addIntSlider(SettingsCategory.INTERNALS, OptionOrigin.INTERNALS, SEC_STREAMING,
                "Pending Mesh Queue", "Maximum concurrent queued meshing tasks before scheduling pauses.",
                EngineConfig.MIN_PENDING_MESH_TASKS, EngineConfig.MAX_PENDING_MESH_TASKS, 8,
                () -> cfg.maxPendingMeshTasks,
                String::valueOf,
                v -> {
                    cfg.maxPendingMeshTasks = v;
                    VideoHotReloadCoordinator.applyInstant("Pending Mesh Queue", null);
                });

        reg.addIntSlider(SettingsCategory.INTERNALS, OptionOrigin.INTERNALS, SEC_STREAMING,
                "Completed Backpressure", "Completed mesh queue cap before worker threads pause submission.",
                EngineConfig.MIN_COMPLETED_MESH_BACKPRESSURE, EngineConfig.MAX_COMPLETED_MESH_BACKPRESSURE, 4,
                () -> cfg.maxCompletedMeshBackpressure,
                String::valueOf,
                v -> {
                    cfg.maxCompletedMeshBackpressure = v;
                    VideoHotReloadCoordinator.applyInstant("Completed Backpressure", null);
                });

        reg.addFloatSlider(SettingsCategory.INTERNALS, OptionOrigin.INTERNALS, SEC_STREAMING,
                "Reprioritize Angle", "Camera rotation angle threshold before queued mesh priorities are refreshed.",
                EngineConfig.MIN_REPRIORITIZE_ANGLE_DEG, EngineConfig.MAX_REPRIORITIZE_ANGLE_DEG, 1.0f,
                () -> cfg.reprioritizeAngleDeg,
                v -> String.format(Locale.ROOT, "%.0f deg", v),
                v -> {
                    cfg.reprioritizeAngleDeg = v;
                    VideoHotReloadCoordinator.applyInstant("Reprioritize Angle", null);
                });

        reg.addFloatSlider(SettingsCategory.INTERNALS, OptionOrigin.INTERNALS, SEC_BUDGETS,
                "Capture Budget Override", "Manual per-frame WorldSlice capture budget in ms (0.0 = Auto hardware tier).",
                EngineConfig.MIN_MANUAL_BUDGET_MS, EngineConfig.MAX_CAPTURE_BUDGET_MS, 0.1f,
                () -> cfg.captureBudgetMs,
                InternalsSections::formatAutoMs,
                v -> {
                    cfg.captureBudgetMs = v <= 0.05f ? 0.0f : EngineConfig.sanitizeManualBudget(v, EngineConfig.MAX_CAPTURE_BUDGET_MS);
                    VideoHotReloadCoordinator.applyInstant("Capture Budget", null);
                });

        reg.addFloatSlider(SettingsCategory.INTERNALS, OptionOrigin.INTERNALS, SEC_BUDGETS,
                "Upload Budget Override", "Manual per-frame GPU mesh upload budget in ms (0.0 = Auto hardware tier).",
                EngineConfig.MIN_MANUAL_BUDGET_MS, EngineConfig.MAX_UPLOAD_BUDGET_MS, 0.1f,
                () -> cfg.uploadBudgetMs,
                InternalsSections::formatAutoMs,
                v -> {
                    cfg.uploadBudgetMs = v <= 0.05f ? 0.0f : EngineConfig.sanitizeManualBudget(v, EngineConfig.MAX_UPLOAD_BUDGET_MS);
                    VideoHotReloadCoordinator.applyInstant("Upload Budget", null);
                });

        reg.addFloatSlider(SettingsCategory.INTERNALS, OptionOrigin.INTERNALS, SEC_BUDGETS,
                "Unlimited Frame Floor", "Minimum combined streaming budget in ms when FPS is uncapped.",
                EngineConfig.MIN_UNLIMITED_FLOOR_MS, EngineConfig.MAX_UNLIMITED_FLOOR_MS, 0.05f,
                () -> cfg.unlimitedFrameFloorMs,
                v -> String.format(Locale.ROOT, "%.2fms", v),
                v -> {
                    cfg.unlimitedFrameFloorMs = v;
                    VideoHotReloadCoordinator.applyInstant("Unlimited Floor", null);
                });

        reg.addIntSlider(SettingsCategory.INTERNALS, OptionOrigin.INTERNALS, SEC_BUDGETS,
                "Region Creates / Frame", "Maximum new GPU region allocations allowed per frame within upload budget.",
                EngineConfig.MIN_REGION_CREATES_PER_FRAME, EngineConfig.MAX_REGION_CREATES_PER_FRAME, 1,
                () -> cfg.maxRegionCreatesPerFrame,
                String::valueOf,
                v -> {
                    cfg.maxRegionCreatesPerFrame = v;
                    VideoHotReloadCoordinator.applyInstant("Region Creates", null);
                });

        reg.addIntSlider(SettingsCategory.INTERNALS, OptionOrigin.INTERNALS, SEC_BUDGETS,
                "VBO Grows / Frame", "Maximum GPU buffer resize/copy operations allowed per frame.",
                EngineConfig.MIN_VBO_GROWS_PER_FRAME, EngineConfig.MAX_VBO_GROWS_PER_FRAME, 1,
                () -> cfg.maxVboGrowsPerFrame,
                String::valueOf,
                v -> {
                    cfg.maxVboGrowsPerFrame = v;
                    VideoHotReloadCoordinator.applyInstant("VBO Grows", null);
                });

        reg.addFloatSlider(SettingsCategory.INTERNALS, OptionOrigin.INTERNALS, SEC_CULLING_CPU,
                "Coarse Vis Angle", "Angular hysteresis threshold in degrees before GPU-mode coarse column list rebuilds.",
                EngineConfig.MIN_COARSE_VISIBILITY_ANGLE_DEG, EngineConfig.MAX_COARSE_VISIBILITY_ANGLE_DEG, 0.1f,
                () -> cfg.coarseVisibilityAngleDeg,
                v -> String.format(Locale.ROOT, "%.1f deg", v),
                v -> {
                    cfg.coarseVisibilityAngleDeg = v;
                    WorldRenderer.getInstance().invalidateCulling();
                    VideoHotReloadCoordinator.applyInstant("Coarse Vis Angle", null);
                });

        reg.addFloatSlider(SettingsCategory.INTERNALS, OptionOrigin.INTERNALS, SEC_CULLING_CPU,
                "Coarse Vis Move", "Positional hysteresis threshold in blocks before GPU-mode coarse column list rebuilds.",
                EngineConfig.MIN_COARSE_VISIBILITY_MOVE_BLOCKS, EngineConfig.MAX_COARSE_VISIBILITY_MOVE_BLOCKS, 0.1f,
                () -> cfg.coarseVisibilityMoveBlocks,
                v -> String.format(Locale.ROOT, "%.1fb", v),
                v -> {
                    cfg.coarseVisibilityMoveBlocks = v;
                    WorldRenderer.getInstance().invalidateCulling();
                    VideoHotReloadCoordinator.applyInstant("Coarse Vis Move", null);
                });

        reg.addIntSlider(SettingsCategory.INTERNALS, OptionOrigin.INTERNALS, SEC_CULLING_CPU,
                "DynLight Scan Ticks", "Client tick interval between dynamic light entity discovery scans.",
                EngineConfig.MIN_DYNAMIC_LIGHT_SCAN_INTERVAL_TICKS, EngineConfig.MAX_DYNAMIC_LIGHT_SCAN_INTERVAL_TICKS, 1,
                () -> cfg.dynamicLightScanIntervalTicks,
                v -> v + "t",
                v -> {
                    cfg.dynamicLightScanIntervalTicks = v;
                    VideoHotReloadCoordinator.applyInstant("DynLight Scan Ticks", null);
                });

        reg.addToggle(SettingsCategory.INTERNALS, OptionOrigin.INTERNALS, SEC_INTEGRATIONS,
                "Defer DynLights to Pulsar", "Automatically pauses internal GPU dynamic lights when Pulsar Dynamic Lights is active.",
                () -> cfg.autoDeferDynamicLightsToPulsar,
                () -> {
                    cfg.autoDeferDynamicLightsToPulsar = !cfg.autoDeferDynamicLightsToPulsar;
                    VideoHotReloadCoordinator.applyInstant("Defer DynLights", null);
                });

        reg.addToggle(SettingsCategory.INTERNALS, OptionOrigin.INTERNALS, SEC_INTEGRATIONS,
                "Flare Metadata Export", "Exposes live renderer diagnostics to CleanroomMC Flare profiler reports.",
                () -> cfg.enableFlareMetadataExport,
                () -> {
                    cfg.enableFlareMetadataExport = !cfg.enableFlareMetadataExport;
                    VideoHotReloadCoordinator.applyInstant("Flare Metadata", null);
                });

        reg.addToggle(SettingsCategory.INTERNALS, OptionOrigin.INTERNALS, SEC_INTEGRATIONS,
                "External Sprite Sync", "Synchronizes visible animated sprites with Chibi/LoliASM/NormalASM and VintageFix.",
                () -> cfg.enableExternalSpriteSync,
                () -> {
                    cfg.enableExternalSpriteSync = !cfg.enableExternalSpriteSync;
                    VideoHotReloadCoordinator.applyInstant("External Sprite Sync", null);
                });

        reg.addToggle(SettingsCategory.INTERNALS, OptionOrigin.INTERNALS, SEC_INTEGRATIONS,
                "VintageFix Prewarm", "Pre-warms dynamic baked models on the client thread during WorldSlice capture.",
                () -> cfg.enableVintageFixPalettePrewarm,
                () -> {
                    cfg.enableVintageFixPalettePrewarm = !cfg.enableVintageFixPalettePrewarm;
                    VideoHotReloadCoordinator.applyInstant("VintageFix Prewarm", null);
                });
    }

    private static String formatAutoMs(float ms) {
        if (ms <= 0.05f) {
            return "Auto";
        }
        return String.format(Locale.ROOT, "%.1fms", Math.max(EngineConfig.MIN_NONZERO_MANUAL_BUDGET_MS, ms));
    }
}
