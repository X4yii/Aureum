package com.aureum.config;

import com.aureum.engine.EngineConstants;

import java.nio.file.Path;

public final class EngineConfig {
    public static final String CAT_PERFORMANCE = "performance";
    public static final String CAT_POWER = "power";
    public static final String CAT_QUALITY = "quality";
    public static final String CAT_RESOURCE_PACKS = "resource_packs";
    public static final String CAT_HUD = "hud";
    public static final String CAT_ZOOM = "zoom";
    public static final String CAT_INTERNALS = "internals";

    public static final int MIN_DYNAMIC_LIGHTS = 0;
    public static final int MAX_DYNAMIC_LIGHTS = EngineConstants.MAX_DYNAMIC_LIGHTS;
    public static final int MIN_PARTICLES_PER_CELL = 0;
    public static final int MAX_PARTICLES_PER_CELL = 256;
    public static final int MIN_UNFOCUSED_FPS = 0;
    public static final int MAX_UNFOCUSED_FPS = 240;
    public static final int MIN_MINIMIZED_FPS = 0;
    public static final int MAX_MINIMIZED_FPS = 60;
    public static final int MIN_IDLE_TIMEOUT_SECONDS = 0;
    public static final int MAX_IDLE_TIMEOUT_SECONDS = 600;
    public static final int MIN_IDLE_FPS = 1;
    public static final int MAX_IDLE_FPS = 60;
    public static final float MIN_FPS_REDUCER_VOLUME = 0.0f;
    public static final float MAX_FPS_REDUCER_VOLUME = 1.0f;
    public static final int MIN_MESHING_THREADS = 0;
    public static final int MAX_MESHING_THREADS = 32;
    public static final int MIN_FOG_START_CHUNKS = 0;
    public static final int MAX_FOG_START_CHUNKS = EngineConstants.MAX_RENDER_DISTANCE;
    public static final float MIN_FOG_DENSITY = 0.1f;
    public static final float MAX_FOG_DENSITY = 3.0f;

    public static final float MIN_ZOOM_DIVISOR = 1.5f;
    public static final float MAX_ZOOM_DIVISOR = 50.0f;
    public static final float MIN_ZOOM_SCROLL_STEP = 1.05f;
    public static final float MAX_ZOOM_SCROLL_STEP = 1.50f;
    public static final float MIN_ZOOM_TRANSITION_SPEED = 0.25f;
    public static final float MAX_ZOOM_TRANSITION_SPEED = 3.0f;
    public static final float MIN_ZOOM_RELATIVE_SENSITIVITY = 0.0f;
    public static final float MAX_ZOOM_RELATIVE_SENSITIVITY = 1.0f;

    public static final float MIN_FPS_HUD_SCALE = 0.5f;
    public static final float MAX_FPS_HUD_SCALE = 2.0f;
    public static final float MIN_FPS_HUD_OPACITY = 0.0f;
    public static final float MAX_FPS_HUD_OPACITY = 1.0f;
    public static final int MIN_FPS_HUD_OFFSET = 0;
    public static final int MAX_FPS_HUD_OFFSET = 64;

    public static final float MIN_CHUNK_FOV_BIAS = 0.0f;
    public static final float MAX_CHUNK_FOV_BIAS = 0.50f;
    public static final float DEFAULT_CHUNK_FOV_BIAS = 0.18f;
    public static final float MIN_CHUNK_VERTICAL_WEIGHT = 0.25f;
    public static final float MAX_CHUNK_VERTICAL_WEIGHT = 1.50f;
    public static final float DEFAULT_CHUNK_VERTICAL_WEIGHT = 0.65f;
    public static final int MIN_PENDING_MESH_TASKS = 32;
    public static final int MAX_PENDING_MESH_TASKS = 256;
    public static final int DEFAULT_PENDING_MESH_TASKS = 128;
    public static final int MIN_COMPLETED_MESH_BACKPRESSURE = 16;
    public static final int MAX_COMPLETED_MESH_BACKPRESSURE = 128;
    public static final int DEFAULT_COMPLETED_MESH_BACKPRESSURE = 48;
    public static final float MIN_REPRIORITIZE_ANGLE_DEG = 5.0f;
    public static final float MAX_REPRIORITIZE_ANGLE_DEG = 45.0f;
    public static final float DEFAULT_REPRIORITIZE_ANGLE_DEG = 15.0f;
    public static final float MIN_MANUAL_BUDGET_MS = 0.0f;
    public static final float MIN_NONZERO_MANUAL_BUDGET_MS = 0.4f;
    public static final float MAX_CAPTURE_BUDGET_MS = 4.0f;
    public static final float MAX_UPLOAD_BUDGET_MS = 5.0f;
    public static final float MIN_UNLIMITED_FLOOR_MS = 0.4f;
    public static final float MAX_UNLIMITED_FLOOR_MS = 2.5f;
    public static final float DEFAULT_UNLIMITED_FLOOR_MS = 0.85f;
    public static final int MIN_REGION_CREATES_PER_FRAME = 1;
    public static final int MAX_REGION_CREATES_PER_FRAME = 8;
    public static final int DEFAULT_REGION_CREATES_PER_FRAME = 3;
    public static final int MIN_VBO_GROWS_PER_FRAME = 1;
    public static final int MAX_VBO_GROWS_PER_FRAME = 4;
    public static final int DEFAULT_VBO_GROWS_PER_FRAME = 1;
    public static final float MIN_COARSE_VISIBILITY_ANGLE_DEG = 0.2f;
    public static final float MAX_COARSE_VISIBILITY_ANGLE_DEG = 5.0f;
    public static final float DEFAULT_COARSE_VISIBILITY_ANGLE_DEG = 1.5f;
    public static final float MIN_COARSE_VISIBILITY_MOVE_BLOCKS = 0.1f;
    public static final float MAX_COARSE_VISIBILITY_MOVE_BLOCKS = 2.0f;
    public static final float DEFAULT_COARSE_VISIBILITY_MOVE_BLOCKS = 0.5f;
    public static final int MIN_DYNAMIC_LIGHT_SCAN_INTERVAL_TICKS = 1;
    public static final int MAX_DYNAMIC_LIGHT_SCAN_INTERVAL_TICKS = 4;
    public static final int DEFAULT_DYNAMIC_LIGHT_SCAN_INTERVAL_TICKS = 1;

    public enum FpsDisplayMode {
        OFF,
        SIMPLE,
        EXTENDED,
        ADVANCED
    }

    public enum FpsHudPosition {
        TOP_LEFT,
        TOP_CENTER,
        TOP_RIGHT,
        BOTTOM_LEFT,
        BOTTOM_RIGHT
    }

    public enum FpsHudStyle {
        BOX,
        COMPACT,
        TRANSPARENT
    }

    public enum FpsHudColorMode {
        NEUTRAL,
        DYNAMIC,
        ACCENT
    }

    public enum ZoomMode {
        HOLD,
        TOGGLE,
        PERSISTENT
    }

    public enum ZoomTransition {
        OFF,
        SMOOTH,
        LINEAR,
        EASE_OUT
    }

    public enum ZoomCinematicMode {
        OFF,
        VANILLA,
        MULTIPLIED
    }

    public enum VramPreset {
        AUTO,
        CONSERVATIVE,
        BALANCED,
        GENEROUS
    }

    public enum TerrainCullingMode {
        AUTO,
        CPU,
        GPU_COMPUTE,
        GPU_HIZ
    }

    public enum DynamicLightMode {
        OFF,
        FAST,
        REALTIME
    }

    public enum BetterGrassMode {
        OFF,
        FAST,
        FANCY
    }

    public volatile boolean hardwareInitialized = false;
    public volatile VramPreset vramPreset = VramPreset.AUTO;
    public volatile TerrainCullingMode terrainCullingMode = TerrainCullingMode.AUTO;
    public volatile int meshingThreads = 0;

    public volatile boolean enableFastTesrBatching = true;
    public volatile boolean enableSmartAnimations = true;
    public volatile boolean enableCaveCulling = true;
    public volatile boolean enableCircularRenderDistance = true;
    public volatile boolean enableFogCulling = true;
    public volatile boolean enableFastParticles = true;
    public volatile int maxParticlesPerCell = 24;
    public volatile boolean enableFastClouds = true;
    public volatile boolean enableFastWeather = true;
    public volatile boolean skipClientRelightNonSurface = false;
    public volatile boolean enableFastEntityUnload = true;
    public volatile boolean suppressReplacedModsNotice = false;

    public volatile boolean enableFpsReducer = true;
    public volatile int unfocusedMaxFps = 15;
    public volatile int minimizedMaxFps = 5;
    public volatile int idleTimeoutSeconds = 300;
    public volatile int idleMaxFps = 10;
    public volatile float fpsReducerVolume = 0.25f;
    public volatile boolean fpsReducerPauseAnimations = true;

    public volatile boolean enableSmoothFluidLighting = true;
    public volatile boolean enableClearWater = true;
    public volatile boolean enableFastLeavesFill = false;
    public volatile DynamicLightMode dynamicLightMode = DynamicLightMode.FAST;
    public volatile int maxDynamicLights = 32;
    public volatile boolean disableLightsInLiquids = false;
    public volatile boolean enableCustomFog = true;
    public volatile int fogStartChunks = 0;
    public volatile float fogDensity = 1.0f;
    public volatile boolean enableAtmosphericFog = true;
    public volatile boolean enableSkyHorizonFix = true;

    public volatile boolean enableCtm = true;
    public volatile BetterGrassMode betterGrassMode = BetterGrassMode.OFF;
    public volatile boolean enableBetterSnow = false;
    public volatile boolean enableCustomSky = true;
    public volatile boolean enableCustomColormaps = true;
    public volatile boolean enableCem = true;
    public volatile boolean enableRandomEntities = true;
    public volatile boolean enableEmissiveTextures = true;

    public volatile FpsDisplayMode fpsDisplayMode = FpsDisplayMode.OFF;
    public volatile FpsHudPosition fpsHudPosition = FpsHudPosition.TOP_LEFT;
    public volatile FpsHudStyle fpsHudStyle = FpsHudStyle.BOX;
    public volatile FpsHudColorMode fpsHudColorMode = FpsHudColorMode.NEUTRAL;
    public volatile float fpsHudScale = 1.0f;
    public volatile float fpsHudOpacity = 0.70f;
    public volatile int fpsHudOffsetX = 6;
    public volatile int fpsHudOffsetY = 6;
    public volatile boolean fpsHudShowMemory = false;
    public volatile boolean fpsHudHideInF3 = true;
    public volatile boolean enableF3Overlay = true;

    public volatile boolean enableZoom = true;
    public volatile ZoomMode zoomMode = ZoomMode.HOLD;
    public volatile float zoomDivisor = 4.0f;
    public volatile boolean zoomScroll = true;
    public volatile float zoomScrollStep = 1.18f;
    public volatile boolean zoomRememberScroll = false;
    public volatile ZoomTransition zoomTransition = ZoomTransition.SMOOTH;
    public volatile float zoomTransitionSpeed = 1.0f;
    public volatile float zoomRelativeSensitivity = 0.75f;
    public volatile ZoomCinematicMode zoomCinematicMode = ZoomCinematicMode.OFF;
    public volatile boolean zoomDisableBobbing = true;
    public volatile boolean zoomVignette = false;
    public volatile boolean zoomHideHand = true;

    public volatile float chunkFovBiasStrength = DEFAULT_CHUNK_FOV_BIAS;
    public volatile float chunkVerticalDistanceWeight = DEFAULT_CHUNK_VERTICAL_WEIGHT;
    public volatile int maxPendingMeshTasks = DEFAULT_PENDING_MESH_TASKS;
    public volatile int maxCompletedMeshBackpressure = DEFAULT_COMPLETED_MESH_BACKPRESSURE;
    public volatile float reprioritizeAngleDeg = DEFAULT_REPRIORITIZE_ANGLE_DEG;
    public volatile float captureBudgetMs = 0.0f;
    public volatile float uploadBudgetMs = 0.0f;
    public volatile float unlimitedFrameFloorMs = DEFAULT_UNLIMITED_FLOOR_MS;
    public volatile int maxRegionCreatesPerFrame = DEFAULT_REGION_CREATES_PER_FRAME;
    public volatile int maxVboGrowsPerFrame = DEFAULT_VBO_GROWS_PER_FRAME;
    public volatile float coarseVisibilityAngleDeg = DEFAULT_COARSE_VISIBILITY_ANGLE_DEG;
    public volatile float coarseVisibilityMoveBlocks = DEFAULT_COARSE_VISIBILITY_MOVE_BLOCKS;
    public volatile int dynamicLightScanIntervalTicks = DEFAULT_DYNAMIC_LIGHT_SCAN_INTERVAL_TICKS;
    public volatile boolean autoDeferDynamicLightsToPulsar = true;
    public volatile boolean enableFlareMetadataExport = true;
    public volatile boolean enableExternalSpriteSync = true;
    public volatile boolean enableVintageFixPalettePrewarm = true;

    public static EngineConfig defaults() {
        return new EngineConfig();
    }

    public static EngineConfig loadOrCreate(Path path) {
        return EngineConfigSerializer.loadOrCreate(path);
    }

    public void save(Path path) {
        EngineConfigSerializer.save(this, path);
    }

    public void saveAsync(Path path) {
        EngineConfigSerializer.saveAsync(this, path);
    }

    public EngineConfig copy() {
        EngineConfig out = new EngineConfig();
        out.copyFrom(this);
        return out;
    }

    public void resetToDefaults() {
        copyFrom(defaults());
    }

    public void resetInternalsToDefaults() {
        EngineConfig def = defaults();
        this.chunkFovBiasStrength = def.chunkFovBiasStrength;
        this.chunkVerticalDistanceWeight = def.chunkVerticalDistanceWeight;
        this.maxPendingMeshTasks = def.maxPendingMeshTasks;
        this.maxCompletedMeshBackpressure = def.maxCompletedMeshBackpressure;
        this.reprioritizeAngleDeg = def.reprioritizeAngleDeg;
        this.captureBudgetMs = def.captureBudgetMs;
        this.uploadBudgetMs = def.uploadBudgetMs;
        this.unlimitedFrameFloorMs = def.unlimitedFrameFloorMs;
        this.maxRegionCreatesPerFrame = def.maxRegionCreatesPerFrame;
        this.maxVboGrowsPerFrame = def.maxVboGrowsPerFrame;
        this.coarseVisibilityAngleDeg = def.coarseVisibilityAngleDeg;
        this.coarseVisibilityMoveBlocks = def.coarseVisibilityMoveBlocks;
        this.dynamicLightScanIntervalTicks = def.dynamicLightScanIntervalTicks;
        this.autoDeferDynamicLightsToPulsar = def.autoDeferDynamicLightsToPulsar;
        this.enableFlareMetadataExport = def.enableFlareMetadataExport;
        this.enableExternalSpriteSync = def.enableExternalSpriteSync;
        this.enableVintageFixPalettePrewarm = def.enableVintageFixPalettePrewarm;
    }

    private void copyFrom(EngineConfig src) {
        this.hardwareInitialized = src.hardwareInitialized;
        this.vramPreset = src.vramPreset;
        this.terrainCullingMode = src.terrainCullingMode;
        this.meshingThreads = src.meshingThreads;

        this.enableFastTesrBatching = src.enableFastTesrBatching;
        this.enableSmartAnimations = src.enableSmartAnimations;
        this.enableCaveCulling = src.enableCaveCulling;
        this.enableCircularRenderDistance = src.enableCircularRenderDistance;
        this.enableFogCulling = src.enableFogCulling;
        this.enableFastParticles = src.enableFastParticles;
        this.maxParticlesPerCell = src.maxParticlesPerCell;
        this.enableFastClouds = src.enableFastClouds;
        this.enableFastWeather = src.enableFastWeather;
        this.skipClientRelightNonSurface = src.skipClientRelightNonSurface;
        this.enableFastEntityUnload = src.enableFastEntityUnload;
        this.suppressReplacedModsNotice = src.suppressReplacedModsNotice;

        this.enableFpsReducer = src.enableFpsReducer;
        this.unfocusedMaxFps = src.unfocusedMaxFps;
        this.minimizedMaxFps = src.minimizedMaxFps;
        this.idleTimeoutSeconds = src.idleTimeoutSeconds;
        this.idleMaxFps = src.idleMaxFps;
        this.fpsReducerVolume = src.fpsReducerVolume;
        this.fpsReducerPauseAnimations = src.fpsReducerPauseAnimations;

        this.enableSmoothFluidLighting = src.enableSmoothFluidLighting;
        this.enableClearWater = src.enableClearWater;
        this.enableFastLeavesFill = src.enableFastLeavesFill;
        this.dynamicLightMode = src.dynamicLightMode;
        this.maxDynamicLights = src.maxDynamicLights;
        this.disableLightsInLiquids = src.disableLightsInLiquids;
        this.enableCustomFog = src.enableCustomFog;
        this.fogStartChunks = src.fogStartChunks;
        this.fogDensity = src.fogDensity;
        this.enableAtmosphericFog = src.enableAtmosphericFog;
        this.enableSkyHorizonFix = src.enableSkyHorizonFix;

        this.enableCtm = src.enableCtm;
        this.betterGrassMode = src.betterGrassMode;
        this.enableBetterSnow = src.enableBetterSnow;
        this.enableCustomSky = src.enableCustomSky;
        this.enableCustomColormaps = src.enableCustomColormaps;
        this.enableCem = src.enableCem;
        this.enableRandomEntities = src.enableRandomEntities;
        this.enableEmissiveTextures = src.enableEmissiveTextures;

        this.fpsDisplayMode = src.fpsDisplayMode;
        this.fpsHudPosition = src.fpsHudPosition;
        this.fpsHudStyle = src.fpsHudStyle;
        this.fpsHudColorMode = src.fpsHudColorMode;
        this.fpsHudScale = src.fpsHudScale;
        this.fpsHudOpacity = src.fpsHudOpacity;
        this.fpsHudOffsetX = src.fpsHudOffsetX;
        this.fpsHudOffsetY = src.fpsHudOffsetY;
        this.fpsHudShowMemory = src.fpsHudShowMemory;
        this.fpsHudHideInF3 = src.fpsHudHideInF3;
        this.enableF3Overlay = src.enableF3Overlay;

        this.enableZoom = src.enableZoom;
        this.zoomMode = src.zoomMode;
        this.zoomDivisor = src.zoomDivisor;
        this.zoomScroll = src.zoomScroll;
        this.zoomScrollStep = src.zoomScrollStep;
        this.zoomRememberScroll = src.zoomRememberScroll;
        this.zoomTransition = src.zoomTransition;
        this.zoomTransitionSpeed = src.zoomTransitionSpeed;
        this.zoomRelativeSensitivity = src.zoomRelativeSensitivity;
        this.zoomCinematicMode = src.zoomCinematicMode;
        this.zoomDisableBobbing = src.zoomDisableBobbing;
        this.zoomVignette = src.zoomVignette;
        this.zoomHideHand = src.zoomHideHand;

        this.chunkFovBiasStrength = src.chunkFovBiasStrength;
        this.chunkVerticalDistanceWeight = src.chunkVerticalDistanceWeight;
        this.maxPendingMeshTasks = src.maxPendingMeshTasks;
        this.maxCompletedMeshBackpressure = src.maxCompletedMeshBackpressure;
        this.reprioritizeAngleDeg = src.reprioritizeAngleDeg;
        this.captureBudgetMs = src.captureBudgetMs;
        this.uploadBudgetMs = src.uploadBudgetMs;
        this.unlimitedFrameFloorMs = src.unlimitedFrameFloorMs;
        this.maxRegionCreatesPerFrame = src.maxRegionCreatesPerFrame;
        this.maxVboGrowsPerFrame = src.maxVboGrowsPerFrame;
        this.coarseVisibilityAngleDeg = src.coarseVisibilityAngleDeg;
        this.coarseVisibilityMoveBlocks = src.coarseVisibilityMoveBlocks;
        this.dynamicLightScanIntervalTicks = src.dynamicLightScanIntervalTicks;
        this.autoDeferDynamicLightsToPulsar = src.autoDeferDynamicLightsToPulsar;
        this.enableFlareMetadataExport = src.enableFlareMetadataExport;
        this.enableExternalSpriteSync = src.enableExternalSpriteSync;
        this.enableVintageFixPalettePrewarm = src.enableVintageFixPalettePrewarm;
    }

    public void sanitize() {
        if (vramPreset == null) {
            vramPreset = VramPreset.AUTO;
        }
        if (terrainCullingMode == null) {
            terrainCullingMode = TerrainCullingMode.AUTO;
        }
        if (dynamicLightMode == null) {
            dynamicLightMode = DynamicLightMode.FAST;
        }
        if (betterGrassMode == null) {
            betterGrassMode = BetterGrassMode.OFF;
        }
        if (fpsDisplayMode == null) {
            fpsDisplayMode = FpsDisplayMode.OFF;
        }
        if (fpsHudPosition == null) {
            fpsHudPosition = FpsHudPosition.TOP_LEFT;
        }
        if (fpsHudStyle == null) {
            fpsHudStyle = FpsHudStyle.BOX;
        }
        if (fpsHudColorMode == null) {
            fpsHudColorMode = FpsHudColorMode.NEUTRAL;
        }
        if (zoomMode == null) {
            zoomMode = ZoomMode.HOLD;
        }
        if (zoomTransition == null) {
            zoomTransition = ZoomTransition.SMOOTH;
        }
        if (zoomCinematicMode == null) {
            zoomCinematicMode = ZoomCinematicMode.OFF;
        }

        maxDynamicLights = clampInt(maxDynamicLights, MIN_DYNAMIC_LIGHTS, MAX_DYNAMIC_LIGHTS);
        maxParticlesPerCell = clampInt(maxParticlesPerCell, MIN_PARTICLES_PER_CELL, MAX_PARTICLES_PER_CELL);
        unfocusedMaxFps = clampInt(unfocusedMaxFps, MIN_UNFOCUSED_FPS, MAX_UNFOCUSED_FPS);
        minimizedMaxFps = clampInt(minimizedMaxFps, MIN_MINIMIZED_FPS, MAX_MINIMIZED_FPS);
        idleTimeoutSeconds = clampInt(idleTimeoutSeconds, MIN_IDLE_TIMEOUT_SECONDS, MAX_IDLE_TIMEOUT_SECONDS);
        idleMaxFps = clampInt(idleMaxFps, MIN_IDLE_FPS, MAX_IDLE_FPS);
        fpsReducerVolume = clampFloat(fpsReducerVolume, MIN_FPS_REDUCER_VOLUME, MAX_FPS_REDUCER_VOLUME, 0.25f);
        meshingThreads = clampInt(meshingThreads, MIN_MESHING_THREADS, MAX_MESHING_THREADS);
        fogStartChunks = clampInt(fogStartChunks, MIN_FOG_START_CHUNKS, MAX_FOG_START_CHUNKS);
        fogDensity = clampFloat(fogDensity, MIN_FOG_DENSITY, MAX_FOG_DENSITY, 1.0f);

        fpsHudScale = clampFloat(fpsHudScale, MIN_FPS_HUD_SCALE, MAX_FPS_HUD_SCALE, 1.0f);
        fpsHudOpacity = clampFloat(fpsHudOpacity, MIN_FPS_HUD_OPACITY, MAX_FPS_HUD_OPACITY, 0.70f);
        fpsHudOffsetX = clampInt(fpsHudOffsetX, MIN_FPS_HUD_OFFSET, MAX_FPS_HUD_OFFSET);
        fpsHudOffsetY = clampInt(fpsHudOffsetY, MIN_FPS_HUD_OFFSET, MAX_FPS_HUD_OFFSET);

        zoomDivisor = clampFloat(zoomDivisor, MIN_ZOOM_DIVISOR, MAX_ZOOM_DIVISOR, 4.0f);
        zoomScrollStep = clampFloat(zoomScrollStep, MIN_ZOOM_SCROLL_STEP, MAX_ZOOM_SCROLL_STEP, 1.18f);
        zoomTransitionSpeed = clampFloat(zoomTransitionSpeed, MIN_ZOOM_TRANSITION_SPEED, MAX_ZOOM_TRANSITION_SPEED, 1.0f);
        zoomRelativeSensitivity = clampFloat(zoomRelativeSensitivity, MIN_ZOOM_RELATIVE_SENSITIVITY, MAX_ZOOM_RELATIVE_SENSITIVITY, 0.75f);

        chunkFovBiasStrength = clampFloat(chunkFovBiasStrength, MIN_CHUNK_FOV_BIAS, MAX_CHUNK_FOV_BIAS, DEFAULT_CHUNK_FOV_BIAS);
        chunkVerticalDistanceWeight = clampFloat(chunkVerticalDistanceWeight, MIN_CHUNK_VERTICAL_WEIGHT, MAX_CHUNK_VERTICAL_WEIGHT, DEFAULT_CHUNK_VERTICAL_WEIGHT);
        maxPendingMeshTasks = clampInt(maxPendingMeshTasks, MIN_PENDING_MESH_TASKS, MAX_PENDING_MESH_TASKS);
        maxCompletedMeshBackpressure = clampInt(maxCompletedMeshBackpressure, MIN_COMPLETED_MESH_BACKPRESSURE, MAX_COMPLETED_MESH_BACKPRESSURE);
        reprioritizeAngleDeg = clampFloat(reprioritizeAngleDeg, MIN_REPRIORITIZE_ANGLE_DEG, MAX_REPRIORITIZE_ANGLE_DEG, DEFAULT_REPRIORITIZE_ANGLE_DEG);
        captureBudgetMs = sanitizeManualBudget(captureBudgetMs, MAX_CAPTURE_BUDGET_MS);
        uploadBudgetMs = sanitizeManualBudget(uploadBudgetMs, MAX_UPLOAD_BUDGET_MS);
        unlimitedFrameFloorMs = clampFloat(unlimitedFrameFloorMs, MIN_UNLIMITED_FLOOR_MS, MAX_UNLIMITED_FLOOR_MS, DEFAULT_UNLIMITED_FLOOR_MS);
        maxRegionCreatesPerFrame = clampInt(maxRegionCreatesPerFrame, MIN_REGION_CREATES_PER_FRAME, MAX_REGION_CREATES_PER_FRAME);
        maxVboGrowsPerFrame = clampInt(maxVboGrowsPerFrame, MIN_VBO_GROWS_PER_FRAME, MAX_VBO_GROWS_PER_FRAME);
        coarseVisibilityAngleDeg = clampFloat(coarseVisibilityAngleDeg, MIN_COARSE_VISIBILITY_ANGLE_DEG, MAX_COARSE_VISIBILITY_ANGLE_DEG, DEFAULT_COARSE_VISIBILITY_ANGLE_DEG);
        coarseVisibilityMoveBlocks = clampFloat(coarseVisibilityMoveBlocks, MIN_COARSE_VISIBILITY_MOVE_BLOCKS, MAX_COARSE_VISIBILITY_MOVE_BLOCKS, DEFAULT_COARSE_VISIBILITY_MOVE_BLOCKS);
        dynamicLightScanIntervalTicks = clampInt(dynamicLightScanIntervalTicks, MIN_DYNAMIC_LIGHT_SCAN_INTERVAL_TICKS, MAX_DYNAMIC_LIGHT_SCAN_INTERVAL_TICKS);
    }

    public static float sanitizeManualBudget(float value, float maxMs) {
        if (Float.isNaN(value) || Float.isInfinite(value) || value <= 0.0f) {
            return 0.0f;
        }
        return Math.max(MIN_NONZERO_MANUAL_BUDGET_MS, Math.min(maxMs, value));
    }

    private static int clampInt(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static float clampFloat(float value, float min, float max, float fallback) {
        if (Float.isNaN(value) || Float.isInfinite(value)) {
            return fallback;
        }
        return Math.max(min, Math.min(max, value));
    }
}
