package com.aureum.gui.settings;

import com.aureum.AureumMod;
import com.aureum.config.EngineConfig;
import com.aureum.config.GpuCullingPolicy;
import com.aureum.engine.WorldRenderer;
import com.aureum.features.fpsreducer.FpsReducerController;
import com.aureum.features.fpsreducer.FpsReducerPolicy;
import com.aureum.gui.VideoHotReloadCoordinator;
import com.aureum.gui.recommendation.CullingRecommendationRules;
import com.aureum.gui.recommendation.ResourceRecommendationRules;

public final class PerformanceSections implements SettingsSectionProvider {
    private static final String SEC_CORE = "Core Engine";
    private static final String SEC_CULLING = "Culling";
    private static final String SEC_FAST_PIPELINES = "Fast Pipelines";
    private static final String SEC_FPS_REDUCER = "FPS Reducer";

    @Override
    public SettingsCategory category() {
        return SettingsCategory.PERFORMANCE;
    }

    @Override
    public int order() {
        return 30;
    }

    @Override
    public void register(OptionRegistrar reg, SettingsContext ctx) {
        EngineConfig cfg = ctx.config();
        if (cfg == null) {
            return;
        }

        reg.addEnumCycle(SettingsCategory.PERFORMANCE, OptionOrigin.PERFORMANCE, SEC_CORE,
                "VRAM Budget", "High-level VRAM budget preset (AUTO adapts to detected hardware).",
                EngineConfig.VramPreset.class, EngineConfig.VramPreset.AUTO,
                () -> cfg.vramPreset,
                next -> {
                    cfg.vramPreset = next;
                    VideoHotReloadCoordinator.applyEngineRestart("VRAM Budget");
                },
                null,
                () -> ResourceRecommendationRules.evaluateVramPreset(cfg.vramPreset, AureumMod.getHardwareReport()));

        int maxCores = Math.min(EngineConfig.MAX_MESHING_THREADS, Math.max(2, Runtime.getRuntime().availableProcessors()));
        reg.addIntSlider(SettingsCategory.PERFORMANCE, OptionOrigin.PERFORMANCE, SEC_CORE,
                "Meshing Threads", "Async chunk meshing worker count (0 = Auto).",
                EngineConfig.MIN_MESHING_THREADS, maxCores, 1,
                () -> Math.min(maxCores, cfg.meshingThreads),
                v -> v == 0 ? "Auto" : v + "t",
                v -> {
                    cfg.meshingThreads = v;
                    VideoHotReloadCoordinator.applyEngineRestart("Threads");
                },
                () -> ResourceRecommendationRules.evaluateMeshingThreads(cfg.meshingThreads, AureumMod.getHardwareReport()));

        reg.addEnumCycle(SettingsCategory.PERFORMANCE, OptionOrigin.PERFORMANCE, SEC_CULLING,
                "Terrain Culling", "Selects CPU MDI, GPU Compute culling, or GPU Hi-Z occlusion (AUTO adapts to your GPU).",
                EngineConfig.TerrainCullingMode.class, EngineConfig.TerrainCullingMode.AUTO,
                () -> cfg.terrainCullingMode,
                next -> {
                    cfg.terrainCullingMode = next;
                    GpuCullingPolicy.Resolution res = GpuCullingPolicy.resolve(next, AureumMod.getHardwareReport(), cfg.vramPreset);
                    if (res.hasAdvisory()) {
                        AureumMod.LOGGER.warn("Terrain Culling [{}]: {}", next, res.advisoryMessage());
                    }
                    WorldRenderer.getInstance().applyTerrainCullingMode(res);
                    VideoHotReloadCoordinator.applyInstant("Terrain Culling", null);
                },
                GpuCullingPolicy::formatModeLabel,
                () -> CullingRecommendationRules.evaluateTerrainCulling(
                        cfg.terrainCullingMode, cfg.vramPreset, AureumMod.getHardwareReport()));

        reg.addToggle(SettingsCategory.PERFORMANCE, OptionOrigin.PERFORMANCE, SEC_CULLING,
                "Cave Culling", "Directional occlusion graph culling for hidden caves and terrain.",
                () -> cfg.enableCaveCulling,
                () -> {
                    cfg.enableCaveCulling = !cfg.enableCaveCulling;
                    WorldRenderer.getInstance().invalidateCulling();
                    VideoHotReloadCoordinator.applyInstant("Cave Culling", null);
                },
                () -> CullingRecommendationRules.evaluateCullingToggle("Cave Culling", cfg.enableCaveCulling, AureumMod.getHardwareReport()));

        reg.addToggle(SettingsCategory.PERFORMANCE, OptionOrigin.PERFORMANCE, SEC_CULLING,
                "Circular Distance", "Renders chunks in a circular radius instead of a square.",
                () -> cfg.enableCircularRenderDistance,
                () -> {
                    cfg.enableCircularRenderDistance = !cfg.enableCircularRenderDistance;
                    WorldRenderer.getInstance().invalidateCulling();
                    VideoHotReloadCoordinator.applyInstant("Circular Distance", null);
                },
                () -> CullingRecommendationRules.evaluateCullingToggle("Circular Distance", cfg.enableCircularRenderDistance, AureumMod.getHardwareReport()));

        reg.addToggle(SettingsCategory.PERFORMANCE, OptionOrigin.PERFORMANCE, SEC_CULLING,
                "Fog Culling", "Skips sections beyond active linear fog end distance.",
                () -> cfg.enableFogCulling,
                () -> {
                    cfg.enableFogCulling = !cfg.enableFogCulling;
                    WorldRenderer.getInstance().invalidateCulling();
                    VideoHotReloadCoordinator.applyInstant("Fog Culling", null);
                },
                () -> CullingRecommendationRules.evaluateCullingToggle("Fog Culling", cfg.enableFogCulling, AureumMod.getHardwareReport()));

        reg.addToggle(SettingsCategory.PERFORMANCE, OptionOrigin.PERFORMANCE, SEC_FAST_PIPELINES,
                "Fast Particles", "GPU instanced particle rendering with overdraw capping.",
                () -> cfg.enableFastParticles,
                () -> {
                    cfg.enableFastParticles = !cfg.enableFastParticles;
                    VideoHotReloadCoordinator.applyInstant("Fast Particles", null);
                },
                () -> ResourceRecommendationRules.evaluateFastPipelineToggle("Fast Particles", cfg.enableFastParticles, AureumMod.getHardwareReport()));

        reg.addIntSlider(SettingsCategory.PERFORMANCE, OptionOrigin.PERFORMANCE, SEC_FAST_PIPELINES,
                "Particles/Cell", "Max fast particles rendered per 2x2x2 block cell (0 = Unlimited).",
                EngineConfig.MIN_PARTICLES_PER_CELL, EngineConfig.MAX_PARTICLES_PER_CELL, 4,
                () -> cfg.maxParticlesPerCell,
                v -> v <= 0 ? "Unlim" : String.valueOf(v),
                v -> {
                    cfg.maxParticlesPerCell = v;
                    VideoHotReloadCoordinator.applyInstant("Particles/Cell", null);
                });

        reg.addToggle(SettingsCategory.PERFORMANCE, OptionOrigin.PERFORMANCE, SEC_FAST_PIPELINES,
                "Fast Clouds", "Static greedy-meshed cloud VBO instead of per-frame rebuilds.",
                () -> cfg.enableFastClouds,
                () -> {
                    cfg.enableFastClouds = !cfg.enableFastClouds;
                    VideoHotReloadCoordinator.applyInstant("Fast Clouds", null);
                },
                () -> ResourceRecommendationRules.evaluateFastPipelineToggle("Fast Clouds", cfg.enableFastClouds, AureumMod.getHardwareReport()));

        reg.addToggle(SettingsCategory.PERFORMANCE, OptionOrigin.PERFORMANCE, SEC_FAST_PIPELINES,
                "Fast Weather", "Cached, frustum-culled, batched rain and snow rendering.",
                () -> cfg.enableFastWeather,
                () -> {
                    cfg.enableFastWeather = !cfg.enableFastWeather;
                    VideoHotReloadCoordinator.applyInstant("Fast Weather", null);
                },
                () -> ResourceRecommendationRules.evaluateFastPipelineToggle("Fast Weather", cfg.enableFastWeather, AureumMod.getHardwareReport()));

        reg.addToggle(SettingsCategory.PERFORMANCE, OptionOrigin.PERFORMANCE, SEC_FAST_PIPELINES,
                "FastTESR Batching", "Batches compatible FastTESR tile entities into a single draw pass.",
                () -> cfg.enableFastTesrBatching,
                () -> {
                    cfg.enableFastTesrBatching = !cfg.enableFastTesrBatching;
                    VideoHotReloadCoordinator.applyInstant("FastTESR Batching", null);
                },
                () -> ResourceRecommendationRules.evaluateFastPipelineToggle("FastTESR Batching", cfg.enableFastTesrBatching, AureumMod.getHardwareReport()));

        reg.addToggle(SettingsCategory.PERFORMANCE, OptionOrigin.PERFORMANCE, SEC_FAST_PIPELINES,
                "Smart Animations", "Only ticks animated block textures visible inside the frustum.",
                () -> cfg.enableSmartAnimations,
                () -> {
                    cfg.enableSmartAnimations = !cfg.enableSmartAnimations;
                    VideoHotReloadCoordinator.applyInstant("Smart Anims", null);
                },
                () -> ResourceRecommendationRules.evaluateFastPipelineToggle("Smart Animations", cfg.enableSmartAnimations, AureumMod.getHardwareReport()));

        reg.addToggle(SettingsCategory.PERFORMANCE, OptionOrigin.POWER, SEC_FPS_REDUCER,
                "FPS Reducer", "Reduces FPS and background audio when unfocused, minimized, or idle.",
                () -> cfg.enableFpsReducer,
                () -> {
                    cfg.enableFpsReducer = !cfg.enableFpsReducer;
                    FpsReducerController.getInstance().onConfigChanged();
                    VideoHotReloadCoordinator.applyInstant("FPS Reducer", null);
                });

        reg.addIntSlider(SettingsCategory.PERFORMANCE, OptionOrigin.POWER, SEC_FPS_REDUCER,
                "Unfocused FPS", "FPS cap while window is unfocused (0 = OFF).",
                EngineConfig.MIN_UNFOCUSED_FPS, EngineConfig.MAX_UNFOCUSED_FPS, 5,
                () -> cfg.unfocusedMaxFps,
                v -> v == 0 ? "OFF" : String.valueOf(v),
                v -> {
                    cfg.unfocusedMaxFps = v;
                    FpsReducerController.getInstance().onConfigChanged();
                    VideoHotReloadCoordinator.applyInstant("Unfocused FPS", null);
                });

        reg.addIntSlider(SettingsCategory.PERFORMANCE, OptionOrigin.POWER, SEC_FPS_REDUCER,
                "Minimized FPS", "FPS cap while window is minimized (0 = OFF).",
                EngineConfig.MIN_MINIMIZED_FPS, EngineConfig.MAX_MINIMIZED_FPS, 1,
                () -> cfg.minimizedMaxFps,
                v -> v == 0 ? "OFF" : String.valueOf(v),
                v -> {
                    cfg.minimizedMaxFps = v;
                    FpsReducerController.getInstance().onConfigChanged();
                    VideoHotReloadCoordinator.applyInstant("Minimized FPS", null);
                });

        reg.addIntSlider(SettingsCategory.PERFORMANCE, OptionOrigin.POWER, SEC_FPS_REDUCER,
                "Idle Timeout", "Time without input while focused before reducing FPS (0 = OFF).",
                EngineConfig.MIN_IDLE_TIMEOUT_SECONDS, EngineConfig.MAX_IDLE_TIMEOUT_SECONDS, 30,
                () -> cfg.idleTimeoutSeconds,
                PerformanceSections::formatIdleTimeout,
                v -> {
                    cfg.idleTimeoutSeconds = v;
                    FpsReducerController.getInstance().onConfigChanged();
                    VideoHotReloadCoordinator.applyInstant("Idle Timeout", null);
                });

        reg.addIntSlider(SettingsCategory.PERFORMANCE, OptionOrigin.POWER, SEC_FPS_REDUCER,
                "Idle FPS", "FPS cap while idle (AFK) or manually reduced.",
                EngineConfig.MIN_IDLE_FPS, EngineConfig.MAX_IDLE_FPS, 1,
                () -> cfg.idleMaxFps,
                String::valueOf,
                v -> {
                    cfg.idleMaxFps = v;
                    FpsReducerController.getInstance().onConfigChanged();
                    VideoHotReloadCoordinator.applyInstant("Idle FPS", null);
                });

        reg.addFloatSlider(SettingsCategory.PERFORMANCE, OptionOrigin.POWER, SEC_FPS_REDUCER,
                "Background Volume", "Master volume multiplier while unfocused or minimized (0% = Mute, 100% = Off).",
                EngineConfig.MIN_FPS_REDUCER_VOLUME, EngineConfig.MAX_FPS_REDUCER_VOLUME, 0.05f,
                () -> cfg.fpsReducerVolume,
                PerformanceSections::formatVolume,
                v -> {
                    cfg.fpsReducerVolume = v;
                    FpsReducerController.getInstance().onConfigChanged();
                    VideoHotReloadCoordinator.applyInstant("Background Volume", null);
                });

        reg.addToggle(SettingsCategory.PERFORMANCE, OptionOrigin.POWER, SEC_FPS_REDUCER,
                "Pause BG Anims", "Pauses texture animations while FPS Reducer is active.",
                () -> cfg.fpsReducerPauseAnimations,
                () -> {
                    cfg.fpsReducerPauseAnimations = !cfg.fpsReducerPauseAnimations;
                    FpsReducerController.getInstance().onConfigChanged();
                    VideoHotReloadCoordinator.applyInstant("Pause BG Anims", null);
                });
    }

    private static String formatIdleTimeout(int seconds) {
        if (seconds <= 0) {
            return "OFF";
        }
        int minutes = seconds / 60;
        int rem = seconds % 60;
        if (minutes == 0) {
            return rem + "s";
        }
        if (rem == 0) {
            return minutes + "m";
        }
        return minutes + "m " + rem + "s";
    }

    private static String formatVolume(float volume) {
        int pct = Math.round(FpsReducerPolicy.sanitizeVolume(volume) * 100.0f);
        if (pct == 0) {
            return "Mute";
        }
        if (pct >= 100) {
            return "Off";
        }
        return pct + "%";
    }
}
