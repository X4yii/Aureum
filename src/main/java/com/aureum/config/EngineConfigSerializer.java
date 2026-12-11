package com.aureum.config;

import net.minecraftforge.common.config.Configuration;

import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class EngineConfigSerializer {
    private static final Object IO_LOCK = new Object();

    private static final ExecutorService SAVE_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "ConfigSave-1");
        t.setDaemon(true);
        return t;
    });

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            SAVE_EXECUTOR.shutdown();
            try {
                SAVE_EXECUTOR.awaitTermination(2L, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }, "ConfigSaveShutdown"));
    }

    private EngineConfigSerializer() {
    }

    public static EngineConfig loadOrCreate(Path path) {
        if (path == null) {
            return new EngineConfig();
        }
        synchronized (IO_LOCK) {
            EngineConfig cfg = new EngineConfig();
            Configuration forge = new Configuration(path.toFile());
            forge.load();
            syncFromForge(cfg, forge);
            cfg.sanitize();
            if (forge.hasChanged()) {
                forge.save();
            }
            return cfg;
        }
    }

    public static void save(EngineConfig config, Path path) {
        if (config == null || path == null) {
            return;
        }
        EngineConfig snapshot = config.copy();
        snapshot.sanitize();
        config.sanitize();
        writeSnapshot(snapshot, path);
    }

    public static void saveAsync(EngineConfig config, Path path) {
        if (config == null || path == null) {
            return;
        }
        EngineConfig snapshot = config.copy();
        snapshot.sanitize();
        config.sanitize();
        SAVE_EXECUTOR.execute(() -> {
            try {
                writeSnapshot(snapshot, path);
            } catch (Throwable t) {
                com.aureum.AureumMod.LOGGER.warn("Failed saving EngineConfig asynchronously to {}", path, t);
            }
        });
    }

    public static boolean flushPendingSavesForTest(long timeoutMs) {
        try {
            SAVE_EXECUTOR.submit(() -> {
            }).get(Math.max(1L, timeoutMs), TimeUnit.MILLISECONDS);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static void writeSnapshot(EngineConfig snapshot, Path path) {
        synchronized (IO_LOCK) {
            Configuration forge = new Configuration(path.toFile());
            forge.load();
            writeToForge(snapshot, forge);
            forge.save();
        }
    }

    private static void syncFromForge(EngineConfig cfg, Configuration forge) {
        cfg.hardwareInitialized = forge.getBoolean(
                "hardwareInitialized", EngineConfig.CAT_PERFORMANCE, cfg.hardwareInitialized,
                "Indicates whether dynamic hardware auto-configuration has been applied.");
        cfg.vramPreset = readEnum(forge, EngineConfig.CAT_PERFORMANCE, "vramPreset", EngineConfig.VramPreset.class, cfg.vramPreset,
                "High-level VRAM budget preset: AUTO, CONSERVATIVE, BALANCED, GENEROUS");
        cfg.terrainCullingMode = readEnum(forge, EngineConfig.CAT_PERFORMANCE, "terrainCullingMode", EngineConfig.TerrainCullingMode.class, cfg.terrainCullingMode,
                "Terrain culling pipeline: AUTO, CPU, GPU_COMPUTE, GPU_HIZ");
        cfg.meshingThreads = forge.getInt(
                "meshingThreads", EngineConfig.CAT_PERFORMANCE, cfg.meshingThreads, EngineConfig.MIN_MESHING_THREADS, EngineConfig.MAX_MESHING_THREADS,
                "Async chunk meshing worker threads (0 = Auto).");
        cfg.enableFastTesrBatching = forge.getBoolean(
                "enableFastTesrBatching", EngineConfig.CAT_PERFORMANCE, cfg.enableFastTesrBatching,
                "Batches compatible FastTESR tile entities into a single draw pass.");
        cfg.enableSmartAnimations = forge.getBoolean(
                "enableSmartAnimations", EngineConfig.CAT_PERFORMANCE, cfg.enableSmartAnimations,
                "Only updates animated block textures visible inside the frustum.");
        cfg.enableCaveCulling = forge.getBoolean(
                "enableCaveCulling", EngineConfig.CAT_PERFORMANCE, cfg.enableCaveCulling,
                "Enables directional occlusion graph culling for hidden caves and terrain.");
        cfg.enableCircularRenderDistance = forge.getBoolean(
                "enableCircularRenderDistance", EngineConfig.CAT_PERFORMANCE, cfg.enableCircularRenderDistance,
                "Uses a circular render distance instead of a square grid.");
        cfg.enableFogCulling = forge.getBoolean(
                "enableFogCulling", EngineConfig.CAT_PERFORMANCE, cfg.enableFogCulling,
                "Skips chunk sections beyond the active linear fog end distance.");
        cfg.enableFastParticles = forge.getBoolean(
                "enableFastParticles", EngineConfig.CAT_PERFORMANCE, cfg.enableFastParticles,
                "Uses GPU instanced rendering and overdraw capping for standard particles.");
        cfg.maxParticlesPerCell = forge.getInt(
                "maxParticlesPerCell", EngineConfig.CAT_PERFORMANCE, cfg.maxParticlesPerCell, EngineConfig.MIN_PARTICLES_PER_CELL, EngineConfig.MAX_PARTICLES_PER_CELL,
                "Maximum GPU-instanced particles per 2x2x2 spatial cell per layer (0 = unlimited).");
        cfg.enableFastClouds = forge.getBoolean(
                "enableFastClouds", EngineConfig.CAT_PERFORMANCE, cfg.enableFastClouds,
                "Uses static greedy-meshed cloud VBO instead of rebuilding cloud quads every frame.");
        cfg.enableFastWeather = forge.getBoolean(
                "enableFastWeather", EngineConfig.CAT_PERFORMANCE, cfg.enableFastWeather,
                "Uses cached, frustum-culled, batched rain and snow rendering.");
        cfg.skipClientRelightNonSurface = forge.getBoolean(
                "skipClientRelightNonSurface", EngineConfig.CAT_PERFORMANCE, cfg.skipClientRelightNonSurface,
                "Skips vanilla client resetRelightChecks on full chunks in non-surface dimensions when external lighting engines are absent.");
        cfg.enableFastEntityUnload = forge.getBoolean(
                "enableFastEntityUnload", EngineConfig.CAT_PERFORMANCE, cfg.enableFastEntityUnload,
                "Uses O(n+m) set-based removal instead of O(n*m) ArrayList.removeAll during client entity unloads.");
        cfg.suppressReplacedModsNotice = forge.getBoolean(
                "suppressReplacedModsNotice", EngineConfig.CAT_PERFORMANCE, cfg.suppressReplacedModsNotice,
                "Suppresses the startup notice listing mods replaced by built-in features.");

        cfg.enableFpsReducer = forge.getBoolean(
                "enableFpsReducer", EngineConfig.CAT_POWER, cfg.enableFpsReducer,
                "Reduces FPS and background audio when unfocused, minimized, or idle.");
        cfg.unfocusedMaxFps = forge.getInt(
                "unfocusedMaxFps", EngineConfig.CAT_POWER, cfg.unfocusedMaxFps, EngineConfig.MIN_UNFOCUSED_FPS, EngineConfig.MAX_UNFOCUSED_FPS,
                "FPS cap while window is unfocused (0 = OFF).");
        cfg.minimizedMaxFps = forge.getInt(
                "minimizedMaxFps", EngineConfig.CAT_POWER, cfg.minimizedMaxFps, EngineConfig.MIN_MINIMIZED_FPS, EngineConfig.MAX_MINIMIZED_FPS,
                "FPS cap while window is minimized (0 = OFF).");
        cfg.idleTimeoutSeconds = forge.getInt(
                "idleTimeoutSeconds", EngineConfig.CAT_POWER, cfg.idleTimeoutSeconds, EngineConfig.MIN_IDLE_TIMEOUT_SECONDS, EngineConfig.MAX_IDLE_TIMEOUT_SECONDS,
                "Seconds without input while focused before entering idle FPS mode (0 = OFF).");
        cfg.idleMaxFps = forge.getInt(
                "idleMaxFps", EngineConfig.CAT_POWER, cfg.idleMaxFps, EngineConfig.MIN_IDLE_FPS, EngineConfig.MAX_IDLE_FPS,
                "FPS cap while idle or manually reduced.");
        cfg.fpsReducerVolume = forge.getFloat(
                "fpsReducerVolume", EngineConfig.CAT_POWER, cfg.fpsReducerVolume, EngineConfig.MIN_FPS_REDUCER_VOLUME, EngineConfig.MAX_FPS_REDUCER_VOLUME,
                "Master volume multiplier while unfocused or minimized (0.0 = Mute, 1.0 = Unchanged).");
        cfg.fpsReducerPauseAnimations = forge.getBoolean(
                "fpsReducerPauseAnimations", EngineConfig.CAT_POWER, cfg.fpsReducerPauseAnimations,
                "Pauses texture animations while FPS Reducer is active.");

        cfg.enableSmoothFluidLighting = forge.getBoolean(
                "enableSmoothFluidLighting", EngineConfig.CAT_QUALITY, cfg.enableSmoothFluidLighting,
                "[WIP] Experimental per-vertex smooth lighting interpolation on water and non-emissive fluids.");
        cfg.enableClearWater = forge.getBoolean(
                "enableClearWater", EngineConfig.CAT_QUALITY, cfg.enableClearWater,
                "Applies modern 1.13+ water transparency, light penetration, and gradual underwater visibility (auto-defers to Aqua Acrobatics).");
        cfg.enableFastLeavesFill = forge.getBoolean(
                "enableFastLeavesFill", EngineConfig.CAT_QUALITY, cfg.enableFastLeavesFill,
                "Dynamically fills transparent leaf gaps with a darkened foliage tone in Fast graphics to avoid black contrast.");
        cfg.dynamicLightMode = readEnum(forge, EngineConfig.CAT_QUALITY, "dynamicLightMode", EngineConfig.DynamicLightMode.class, cfg.dynamicLightMode,
                "GPU dynamic lighting mode: OFF, FAST, REALTIME");
        cfg.maxDynamicLights = forge.getInt(
                "maxDynamicLights", EngineConfig.CAT_QUALITY, cfg.maxDynamicLights, EngineConfig.MIN_DYNAMIC_LIGHTS, EngineConfig.MAX_DYNAMIC_LIGHTS,
                "Maximum active GPU dynamic light sources.");
        cfg.disableLightsInLiquids = forge.getBoolean(
                "disableLightsInLiquids", EngineConfig.CAT_QUALITY, cfg.disableLightsInLiquids,
                "Smoothly dims flame-based dynamic lights when submerged inside water or liquids.");
        cfg.enableCustomFog = forge.getBoolean(
                "enableCustomFog", EngineConfig.CAT_QUALITY, cfg.enableCustomFog,
                "Enables configurable distance and density fog controls.");
        cfg.fogStartChunks = forge.getInt(
                "fogStartChunks", EngineConfig.CAT_QUALITY, cfg.fogStartChunks, EngineConfig.MIN_FOG_START_CHUNKS, EngineConfig.MAX_FOG_START_CHUNKS,
                "Fog start distance in chunks from the player (0 = Auto/Vanilla).");
        cfg.fogDensity = forge.getFloat(
                "fogDensity", EngineConfig.CAT_QUALITY, cfg.fogDensity, EngineConfig.MIN_FOG_DENSITY, EngineConfig.MAX_FOG_DENSITY,
                "Multiplier for fog curve density/steepness.");
        cfg.enableAtmosphericFog = forge.getBoolean(
                "enableAtmosphericFog", EngineConfig.CAT_QUALITY, cfg.enableAtmosphericFog,
                "Modulates fog subtly during rain, snow, and deep underground caves.");
        cfg.enableSkyHorizonFix = forge.getBoolean(
                "enableSkyHorizonFix", EngineConfig.CAT_QUALITY, cfg.enableSkyHorizonFix,
                "[WIP] Replaces vanilla's finite sky cap and horizon cutoff with an unbroken radial sky dome.");

        cfg.enableCtm = forge.getBoolean(
                "enableCtm", EngineConfig.CAT_RESOURCE_PACKS, cfg.enableCtm,
                "Enables OptiFine/MCPatcher Connected Textures evaluated during chunk meshing.");
        cfg.betterGrassMode = readEnum(forge, EngineConfig.CAT_RESOURCE_PACKS, "betterGrassMode", EngineConfig.BetterGrassMode.class, cfg.betterGrassMode,
                "Better Grass mode: OFF, FAST, FANCY");
        cfg.enableBetterSnow = forge.getBoolean(
                "enableBetterSnow", EngineConfig.CAT_RESOURCE_PACKS, cfg.enableBetterSnow,
                "Renders snow layers under compatible partial blocks adjacent to snow.");
        cfg.enableCustomSky = forge.getBoolean(
                "enableCustomSky", EngineConfig.CAT_RESOURCE_PACKS, cfg.enableCustomSky,
                "Enables OptiFine Custom Sky layers.");
        cfg.enableCustomColormaps = forge.getBoolean(
                "enableCustomColormaps", EngineConfig.CAT_RESOURCE_PACKS, cfg.enableCustomColormaps,
                "Enables OptiFine Custom Colormaps.");
        cfg.enableCem = forge.getBoolean(
                "enableCem", EngineConfig.CAT_RESOURCE_PACKS, cfg.enableCem,
                "Enables OptiFine Custom Entity Models.");
        cfg.enableRandomEntities = forge.getBoolean(
                "enableRandomEntities", EngineConfig.CAT_RESOURCE_PACKS, cfg.enableRandomEntities,
                "Enables OptiFine Random Entities textures.");
        cfg.enableEmissiveTextures = forge.getBoolean(
                "enableEmissiveTextures", EngineConfig.CAT_RESOURCE_PACKS, cfg.enableEmissiveTextures,
                "Enables OptiFine Emissive Textures (*_e.png fullbright overlays).");

        cfg.fpsDisplayMode = readEnum(forge, EngineConfig.CAT_HUD, "fpsDisplayMode", EngineConfig.FpsDisplayMode.class, cfg.fpsDisplayMode,
                "On-screen FPS HUD mode: OFF, SIMPLE, EXTENDED, ADVANCED");
        cfg.fpsHudPosition = readEnum(forge, EngineConfig.CAT_HUD, "fpsHudPosition", EngineConfig.FpsHudPosition.class, cfg.fpsHudPosition,
                "Screen anchor position for the FPS HUD.");
        cfg.fpsHudStyle = readEnum(forge, EngineConfig.CAT_HUD, "fpsHudStyle", EngineConfig.FpsHudStyle.class, cfg.fpsHudStyle,
                "Visual box style for the FPS HUD: BOX, COMPACT, TRANSPARENT");
        cfg.fpsHudColorMode = readEnum(forge, EngineConfig.CAT_HUD, "fpsHudColorMode", EngineConfig.FpsHudColorMode.class, cfg.fpsHudColorMode,
                "Color mode for the FPS value: NEUTRAL, DYNAMIC, ACCENT");
        cfg.fpsHudScale = forge.getFloat(
                "fpsHudScale", EngineConfig.CAT_HUD, cfg.fpsHudScale, EngineConfig.MIN_FPS_HUD_SCALE, EngineConfig.MAX_FPS_HUD_SCALE,
                "Scale multiplier for the FPS HUD.");
        cfg.fpsHudOpacity = forge.getFloat(
                "fpsHudOpacity", EngineConfig.CAT_HUD, cfg.fpsHudOpacity, EngineConfig.MIN_FPS_HUD_OPACITY, EngineConfig.MAX_FPS_HUD_OPACITY,
                "Background opacity for the FPS HUD.");
        cfg.fpsHudOffsetX = forge.getInt(
                "fpsHudOffsetX", EngineConfig.CAT_HUD, cfg.fpsHudOffsetX, EngineConfig.MIN_FPS_HUD_OFFSET, EngineConfig.MAX_FPS_HUD_OFFSET,
                "Horizontal margin in pixels from the selected anchor.");
        cfg.fpsHudOffsetY = forge.getInt(
                "fpsHudOffsetY", EngineConfig.CAT_HUD, cfg.fpsHudOffsetY, EngineConfig.MIN_FPS_HUD_OFFSET, EngineConfig.MAX_FPS_HUD_OFFSET,
                "Vertical margin in pixels from the selected anchor.");
        cfg.fpsHudShowMemory = forge.getBoolean(
                "fpsHudShowMemory", EngineConfig.CAT_HUD, cfg.fpsHudShowMemory,
                "Appends JVM heap memory percentage to the FPS HUD.");
        cfg.fpsHudHideInF3 = forge.getBoolean(
                "fpsHudHideInF3", EngineConfig.CAT_HUD, cfg.fpsHudHideInF3,
                "Hides the FPS HUD while the F3 debug screen is open.");
        cfg.enableF3Overlay = forge.getBoolean(
                "enableF3Overlay", EngineConfig.CAT_HUD, cfg.enableF3Overlay,
                "Shows renderer telemetry in the F3 debug screen.");

        cfg.enableZoom = forge.getBoolean(
                "enableZoom", EngineConfig.CAT_ZOOM, cfg.enableZoom,
                "Enables configurable camera zoom keybind.");
        cfg.zoomMode = readEnum(forge, EngineConfig.CAT_ZOOM, "zoomMode", EngineConfig.ZoomMode.class, cfg.zoomMode,
                "Zoom activation mode: HOLD, TOGGLE, PERSISTENT");
        cfg.zoomDivisor = forge.getFloat(
                "zoomDivisor", EngineConfig.CAT_ZOOM, cfg.zoomDivisor, EngineConfig.MIN_ZOOM_DIVISOR, EngineConfig.MAX_ZOOM_DIVISOR,
                "Base zoom magnification divisor.");
        cfg.zoomScroll = forge.getBoolean(
                "zoomScroll", EngineConfig.CAT_ZOOM, cfg.zoomScroll,
                "Allows adjusting zoom level with the mouse wheel.");
        cfg.zoomScrollStep = forge.getFloat(
                "zoomScrollStep", EngineConfig.CAT_ZOOM, cfg.zoomScrollStep, EngineConfig.MIN_ZOOM_SCROLL_STEP, EngineConfig.MAX_ZOOM_SCROLL_STEP,
                "Multiplicative step applied per mouse scroll notch.");
        cfg.zoomRememberScroll = forge.getBoolean(
                "zoomRememberScroll", EngineConfig.CAT_ZOOM, cfg.zoomRememberScroll,
                "Remembers scrolled zoom level across zoom activations.");
        cfg.zoomTransition = readEnum(forge, EngineConfig.CAT_ZOOM, "zoomTransition", EngineConfig.ZoomTransition.class, cfg.zoomTransition,
                "Zoom FOV interpolation curve: OFF, SMOOTH, LINEAR, EASE_OUT");
        cfg.zoomTransitionSpeed = forge.getFloat(
                "zoomTransitionSpeed", EngineConfig.CAT_ZOOM, cfg.zoomTransitionSpeed, EngineConfig.MIN_ZOOM_TRANSITION_SPEED, EngineConfig.MAX_ZOOM_TRANSITION_SPEED,
                "Speed multiplier for zoom FOV transitions.");
        cfg.zoomRelativeSensitivity = forge.getFloat(
                "zoomRelativeSensitivity", EngineConfig.CAT_ZOOM, cfg.zoomRelativeSensitivity, EngineConfig.MIN_ZOOM_RELATIVE_SENSITIVITY, EngineConfig.MAX_ZOOM_RELATIVE_SENSITIVITY,
                "Strength of proportional mouse sensitivity scaling while zoomed (0 = off, 1 = full).");
        cfg.zoomCinematicMode = readEnum(forge, EngineConfig.CAT_ZOOM, "zoomCinematicMode", EngineConfig.ZoomCinematicMode.class, cfg.zoomCinematicMode,
                "Cinematic camera mode while zooming: OFF, VANILLA, MULTIPLIED");
        cfg.zoomDisableBobbing = forge.getBoolean(
                "zoomDisableBobbing", EngineConfig.CAT_ZOOM, cfg.zoomDisableBobbing,
                "Suppresses camera view bobbing while zoomed.");
        cfg.zoomVignette = forge.getBoolean(
                "zoomVignette", EngineConfig.CAT_ZOOM, cfg.zoomVignette,
                "Draws a subtle edge vignette proportional to zoom progress.");
        cfg.zoomHideHand = forge.getBoolean(
                "zoomHideHand", EngineConfig.CAT_ZOOM, cfg.zoomHideHand,
                "Hides the first-person hand/item while zooming.");

        cfg.chunkFovBiasStrength = forge.getFloat(
                "chunkFovBiasStrength", EngineConfig.CAT_INTERNALS, cfg.chunkFovBiasStrength,
                EngineConfig.MIN_CHUNK_FOV_BIAS, EngineConfig.MAX_CHUNK_FOV_BIAS,
                "Subtle view-direction priority bias over Euclidean distance (0.0 = pure distance, 0.18 = subtle).");
        cfg.chunkVerticalDistanceWeight = forge.getFloat(
                "chunkVerticalDistanceWeight", EngineConfig.CAT_INTERNALS, cfg.chunkVerticalDistanceWeight,
                EngineConfig.MIN_CHUNK_VERTICAL_WEIGHT, EngineConfig.MAX_CHUNK_VERTICAL_WEIGHT,
                "Weight applied to vertical delta in 3D chunk priority distance.");
        cfg.maxPendingMeshTasks = forge.getInt(
                "maxPendingMeshTasks", EngineConfig.CAT_INTERNALS, cfg.maxPendingMeshTasks,
                EngineConfig.MIN_PENDING_MESH_TASKS, EngineConfig.MAX_PENDING_MESH_TASKS,
                "Maximum queued meshing tasks awaiting worker pickup.");
        cfg.maxCompletedMeshBackpressure = forge.getInt(
                "maxCompletedMeshBackpressure", EngineConfig.CAT_INTERNALS, cfg.maxCompletedMeshBackpressure,
                EngineConfig.MIN_COMPLETED_MESH_BACKPRESSURE, EngineConfig.MAX_COMPLETED_MESH_BACKPRESSURE,
                "Maximum completed meshes buffered before workers apply backpressure.");
        cfg.reprioritizeAngleDeg = forge.getFloat(
                "reprioritizeAngleDeg", EngineConfig.CAT_INTERNALS, cfg.reprioritizeAngleDeg,
                EngineConfig.MIN_REPRIORITIZE_ANGLE_DEG, EngineConfig.MAX_REPRIORITIZE_ANGLE_DEG,
                "Camera turn angle threshold in degrees before re-prioritizing queued mesh tasks.");
        cfg.captureBudgetMs = forge.getFloat(
                "captureBudgetMs", EngineConfig.CAT_INTERNALS, cfg.captureBudgetMs,
                EngineConfig.MIN_MANUAL_BUDGET_MS, EngineConfig.MAX_CAPTURE_BUDGET_MS,
                "Manual client-thread snapshot capture budget per frame in milliseconds (0.0 = Auto).");
        cfg.uploadBudgetMs = forge.getFloat(
                "uploadBudgetMs", EngineConfig.CAT_INTERNALS, cfg.uploadBudgetMs,
                EngineConfig.MIN_MANUAL_BUDGET_MS, EngineConfig.MAX_UPLOAD_BUDGET_MS,
                "Manual GPU mesh upload budget per frame in milliseconds (0.0 = Auto).");
        cfg.unlimitedFrameFloorMs = forge.getFloat(
                "unlimitedFrameFloorMs", EngineConfig.CAT_INTERNALS, cfg.unlimitedFrameFloorMs,
                EngineConfig.MIN_UNLIMITED_FLOOR_MS, EngineConfig.MAX_UNLIMITED_FLOOR_MS,
                "Minimum combined streaming budget in unlimited FPS mode (ms).");
        cfg.maxRegionCreatesPerFrame = forge.getInt(
                "maxRegionCreatesPerFrame", EngineConfig.CAT_INTERNALS, cfg.maxRegionCreatesPerFrame,
                EngineConfig.MIN_REGION_CREATES_PER_FRAME, EngineConfig.MAX_REGION_CREATES_PER_FRAME,
                "Maximum new GPU render regions allocated per frame while within upload budget.");
        cfg.maxVboGrowsPerFrame = forge.getInt(
                "maxVboGrowsPerFrame", EngineConfig.CAT_INTERNALS, cfg.maxVboGrowsPerFrame,
                EngineConfig.MIN_VBO_GROWS_PER_FRAME, EngineConfig.MAX_VBO_GROWS_PER_FRAME,
                "Maximum GPU VBO growth copy operations allowed per frame.");
        cfg.coarseVisibilityAngleDeg = forge.getFloat(
                "coarseVisibilityAngleDeg", EngineConfig.CAT_INTERNALS, cfg.coarseVisibilityAngleDeg,
                EngineConfig.MIN_COARSE_VISIBILITY_ANGLE_DEG, EngineConfig.MAX_COARSE_VISIBILITY_ANGLE_DEG,
                "Angular hysteresis threshold in degrees for coarse CPU column visibility rebuilds in GPU culling mode.");
        cfg.coarseVisibilityMoveBlocks = forge.getFloat(
                "coarseVisibilityMoveBlocks", EngineConfig.CAT_INTERNALS, cfg.coarseVisibilityMoveBlocks,
                EngineConfig.MIN_COARSE_VISIBILITY_MOVE_BLOCKS, EngineConfig.MAX_COARSE_VISIBILITY_MOVE_BLOCKS,
                "Camera movement threshold in blocks for coarse CPU column visibility rebuilds in GPU culling mode.");
        cfg.dynamicLightScanIntervalTicks = forge.getInt(
                "dynamicLightScanIntervalTicks", EngineConfig.CAT_INTERNALS, cfg.dynamicLightScanIntervalTicks,
                EngineConfig.MIN_DYNAMIC_LIGHT_SCAN_INTERVAL_TICKS, EngineConfig.MAX_DYNAMIC_LIGHT_SCAN_INTERVAL_TICKS,
                "Client tick interval for scanning luminous entities in surrounding chunks.");
        cfg.autoDeferDynamicLightsToPulsar = forge.getBoolean(
                "autoDeferDynamicLightsToPulsar", EngineConfig.CAT_INTERNALS, cfg.autoDeferDynamicLightsToPulsar,
                "Automatically defers internal GPU dynamic lights when Pulsar Dynamic Lights is active.");
        cfg.enableFlareMetadataExport = forge.getBoolean(
                "enableFlareMetadataExport", EngineConfig.CAT_INTERNALS, cfg.enableFlareMetadataExport,
                "Exports live renderer diagnostics into Flare profiler metadata reports.");
        cfg.enableExternalSpriteSync = forge.getBoolean(
                "enableExternalSpriteSync", EngineConfig.CAT_INTERNALS, cfg.enableExternalSpriteSync,
                "Synchronizes visible animated sprites with Chibi/LoliASM/NormalASM and VintageFix.");
        cfg.enableVintageFixPalettePrewarm = forge.getBoolean(
                "enableVintageFixPalettePrewarm", EngineConfig.CAT_INTERNALS, cfg.enableVintageFixPalettePrewarm,
                "Pre-warms uncached VintageFix dynamic models on the client thread from section palettes.");
    }

    private static void writeToForge(EngineConfig cfg, Configuration forge) {
        EngineConfig def = EngineConfig.defaults();
        forge.get(EngineConfig.CAT_PERFORMANCE, "hardwareInitialized", def.hardwareInitialized).set(cfg.hardwareInitialized);
        forge.get(EngineConfig.CAT_PERFORMANCE, "vramPreset", def.vramPreset.name()).set(cfg.vramPreset.name());
        forge.get(EngineConfig.CAT_PERFORMANCE, "terrainCullingMode", def.terrainCullingMode.name()).set(cfg.terrainCullingMode.name());
        forge.get(EngineConfig.CAT_PERFORMANCE, "meshingThreads", def.meshingThreads).set(cfg.meshingThreads);
        forge.get(EngineConfig.CAT_PERFORMANCE, "enableFastTesrBatching", def.enableFastTesrBatching).set(cfg.enableFastTesrBatching);
        forge.get(EngineConfig.CAT_PERFORMANCE, "enableSmartAnimations", def.enableSmartAnimations).set(cfg.enableSmartAnimations);
        forge.get(EngineConfig.CAT_PERFORMANCE, "enableCaveCulling", def.enableCaveCulling).set(cfg.enableCaveCulling);
        forge.get(EngineConfig.CAT_PERFORMANCE, "enableCircularRenderDistance", def.enableCircularRenderDistance).set(cfg.enableCircularRenderDistance);
        forge.get(EngineConfig.CAT_PERFORMANCE, "enableFogCulling", def.enableFogCulling).set(cfg.enableFogCulling);
        forge.get(EngineConfig.CAT_PERFORMANCE, "enableFastParticles", def.enableFastParticles).set(cfg.enableFastParticles);
        forge.get(EngineConfig.CAT_PERFORMANCE, "maxParticlesPerCell", def.maxParticlesPerCell).set(cfg.maxParticlesPerCell);
        forge.get(EngineConfig.CAT_PERFORMANCE, "enableFastClouds", def.enableFastClouds).set(cfg.enableFastClouds);
        forge.get(EngineConfig.CAT_PERFORMANCE, "enableFastWeather", def.enableFastWeather).set(cfg.enableFastWeather);
        forge.get(EngineConfig.CAT_PERFORMANCE, "skipClientRelightNonSurface", def.skipClientRelightNonSurface).set(cfg.skipClientRelightNonSurface);
        forge.get(EngineConfig.CAT_PERFORMANCE, "enableFastEntityUnload", def.enableFastEntityUnload).set(cfg.enableFastEntityUnload);
        forge.get(EngineConfig.CAT_PERFORMANCE, "suppressReplacedModsNotice", def.suppressReplacedModsNotice).set(cfg.suppressReplacedModsNotice);

        forge.get(EngineConfig.CAT_POWER, "enableFpsReducer", def.enableFpsReducer).set(cfg.enableFpsReducer);
        forge.get(EngineConfig.CAT_POWER, "unfocusedMaxFps", def.unfocusedMaxFps).set(cfg.unfocusedMaxFps);
        forge.get(EngineConfig.CAT_POWER, "minimizedMaxFps", def.minimizedMaxFps).set(cfg.minimizedMaxFps);
        forge.get(EngineConfig.CAT_POWER, "idleTimeoutSeconds", def.idleTimeoutSeconds).set(cfg.idleTimeoutSeconds);
        forge.get(EngineConfig.CAT_POWER, "idleMaxFps", def.idleMaxFps).set(cfg.idleMaxFps);
        forge.get(EngineConfig.CAT_POWER, "fpsReducerVolume", def.fpsReducerVolume).set(cfg.fpsReducerVolume);
        forge.get(EngineConfig.CAT_POWER, "fpsReducerPauseAnimations", def.fpsReducerPauseAnimations).set(cfg.fpsReducerPauseAnimations);

        forge.get(EngineConfig.CAT_QUALITY, "enableSmoothFluidLighting", def.enableSmoothFluidLighting).set(cfg.enableSmoothFluidLighting);
        forge.get(EngineConfig.CAT_QUALITY, "enableClearWater", def.enableClearWater).set(cfg.enableClearWater);
        forge.get(EngineConfig.CAT_QUALITY, "enableFastLeavesFill", def.enableFastLeavesFill).set(cfg.enableFastLeavesFill);
        forge.get(EngineConfig.CAT_QUALITY, "dynamicLightMode", def.dynamicLightMode.name()).set(cfg.dynamicLightMode.name());
        forge.get(EngineConfig.CAT_QUALITY, "maxDynamicLights", def.maxDynamicLights).set(cfg.maxDynamicLights);
        forge.get(EngineConfig.CAT_QUALITY, "disableLightsInLiquids", def.disableLightsInLiquids).set(cfg.disableLightsInLiquids);
        forge.get(EngineConfig.CAT_QUALITY, "enableCustomFog", def.enableCustomFog).set(cfg.enableCustomFog);
        forge.get(EngineConfig.CAT_QUALITY, "fogStartChunks", def.fogStartChunks).set(cfg.fogStartChunks);
        forge.get(EngineConfig.CAT_QUALITY, "fogDensity", def.fogDensity).set(cfg.fogDensity);
        forge.get(EngineConfig.CAT_QUALITY, "enableAtmosphericFog", def.enableAtmosphericFog).set(cfg.enableAtmosphericFog);
        forge.get(EngineConfig.CAT_QUALITY, "enableSkyHorizonFix", def.enableSkyHorizonFix).set(cfg.enableSkyHorizonFix);

        forge.get(EngineConfig.CAT_RESOURCE_PACKS, "enableCtm", def.enableCtm).set(cfg.enableCtm);
        forge.get(EngineConfig.CAT_RESOURCE_PACKS, "betterGrassMode", def.betterGrassMode.name()).set(cfg.betterGrassMode.name());
        forge.get(EngineConfig.CAT_RESOURCE_PACKS, "enableBetterSnow", def.enableBetterSnow).set(cfg.enableBetterSnow);
        forge.get(EngineConfig.CAT_RESOURCE_PACKS, "enableCustomSky", def.enableCustomSky).set(cfg.enableCustomSky);
        forge.get(EngineConfig.CAT_RESOURCE_PACKS, "enableCustomColormaps", def.enableCustomColormaps).set(cfg.enableCustomColormaps);
        forge.get(EngineConfig.CAT_RESOURCE_PACKS, "enableCem", def.enableCem).set(cfg.enableCem);
        forge.get(EngineConfig.CAT_RESOURCE_PACKS, "enableRandomEntities", def.enableRandomEntities).set(cfg.enableRandomEntities);
        forge.get(EngineConfig.CAT_RESOURCE_PACKS, "enableEmissiveTextures", def.enableEmissiveTextures).set(cfg.enableEmissiveTextures);

        forge.get(EngineConfig.CAT_HUD, "fpsDisplayMode", def.fpsDisplayMode.name()).set(cfg.fpsDisplayMode.name());
        forge.get(EngineConfig.CAT_HUD, "fpsHudPosition", def.fpsHudPosition.name()).set(cfg.fpsHudPosition.name());
        forge.get(EngineConfig.CAT_HUD, "fpsHudStyle", def.fpsHudStyle.name()).set(cfg.fpsHudStyle.name());
        forge.get(EngineConfig.CAT_HUD, "fpsHudColorMode", def.fpsHudColorMode.name()).set(cfg.fpsHudColorMode.name());
        forge.get(EngineConfig.CAT_HUD, "fpsHudScale", def.fpsHudScale).set(cfg.fpsHudScale);
        forge.get(EngineConfig.CAT_HUD, "fpsHudOpacity", def.fpsHudOpacity).set(cfg.fpsHudOpacity);
        forge.get(EngineConfig.CAT_HUD, "fpsHudOffsetX", def.fpsHudOffsetX).set(cfg.fpsHudOffsetX);
        forge.get(EngineConfig.CAT_HUD, "fpsHudOffsetY", def.fpsHudOffsetY).set(cfg.fpsHudOffsetY);
        forge.get(EngineConfig.CAT_HUD, "fpsHudShowMemory", def.fpsHudShowMemory).set(cfg.fpsHudShowMemory);
        forge.get(EngineConfig.CAT_HUD, "fpsHudHideInF3", def.fpsHudHideInF3).set(cfg.fpsHudHideInF3);
        forge.get(EngineConfig.CAT_HUD, "enableF3Overlay", def.enableF3Overlay).set(cfg.enableF3Overlay);

        forge.get(EngineConfig.CAT_ZOOM, "enableZoom", def.enableZoom).set(cfg.enableZoom);
        forge.get(EngineConfig.CAT_ZOOM, "zoomMode", def.zoomMode.name()).set(cfg.zoomMode.name());
        forge.get(EngineConfig.CAT_ZOOM, "zoomDivisor", def.zoomDivisor).set(cfg.zoomDivisor);
        forge.get(EngineConfig.CAT_ZOOM, "zoomScroll", def.zoomScroll).set(cfg.zoomScroll);
        forge.get(EngineConfig.CAT_ZOOM, "zoomScrollStep", def.zoomScrollStep).set(cfg.zoomScrollStep);
        forge.get(EngineConfig.CAT_ZOOM, "zoomRememberScroll", def.zoomRememberScroll).set(cfg.zoomRememberScroll);
        forge.get(EngineConfig.CAT_ZOOM, "zoomTransition", def.zoomTransition.name()).set(cfg.zoomTransition.name());
        forge.get(EngineConfig.CAT_ZOOM, "zoomTransitionSpeed", def.zoomTransitionSpeed).set(cfg.zoomTransitionSpeed);
        forge.get(EngineConfig.CAT_ZOOM, "zoomRelativeSensitivity", def.zoomRelativeSensitivity).set(cfg.zoomRelativeSensitivity);
        forge.get(EngineConfig.CAT_ZOOM, "zoomCinematicMode", def.zoomCinematicMode.name()).set(cfg.zoomCinematicMode.name());
        forge.get(EngineConfig.CAT_ZOOM, "zoomDisableBobbing", def.zoomDisableBobbing).set(cfg.zoomDisableBobbing);
        forge.get(EngineConfig.CAT_ZOOM, "zoomVignette", def.zoomVignette).set(cfg.zoomVignette);
        forge.get(EngineConfig.CAT_ZOOM, "zoomHideHand", def.zoomHideHand).set(cfg.zoomHideHand);

        forge.get(EngineConfig.CAT_INTERNALS, "chunkFovBiasStrength", def.chunkFovBiasStrength).set(cfg.chunkFovBiasStrength);
        forge.get(EngineConfig.CAT_INTERNALS, "chunkVerticalDistanceWeight", def.chunkVerticalDistanceWeight).set(cfg.chunkVerticalDistanceWeight);
        forge.get(EngineConfig.CAT_INTERNALS, "maxPendingMeshTasks", def.maxPendingMeshTasks).set(cfg.maxPendingMeshTasks);
        forge.get(EngineConfig.CAT_INTERNALS, "maxCompletedMeshBackpressure", def.maxCompletedMeshBackpressure).set(cfg.maxCompletedMeshBackpressure);
        forge.get(EngineConfig.CAT_INTERNALS, "reprioritizeAngleDeg", def.reprioritizeAngleDeg).set(cfg.reprioritizeAngleDeg);
        forge.get(EngineConfig.CAT_INTERNALS, "captureBudgetMs", def.captureBudgetMs).set(cfg.captureBudgetMs);
        forge.get(EngineConfig.CAT_INTERNALS, "uploadBudgetMs", def.uploadBudgetMs).set(cfg.uploadBudgetMs);
        forge.get(EngineConfig.CAT_INTERNALS, "unlimitedFrameFloorMs", def.unlimitedFrameFloorMs).set(cfg.unlimitedFrameFloorMs);
        forge.get(EngineConfig.CAT_INTERNALS, "maxRegionCreatesPerFrame", def.maxRegionCreatesPerFrame).set(cfg.maxRegionCreatesPerFrame);
        forge.get(EngineConfig.CAT_INTERNALS, "maxVboGrowsPerFrame", def.maxVboGrowsPerFrame).set(cfg.maxVboGrowsPerFrame);
        forge.get(EngineConfig.CAT_INTERNALS, "coarseVisibilityAngleDeg", def.coarseVisibilityAngleDeg).set(cfg.coarseVisibilityAngleDeg);
        forge.get(EngineConfig.CAT_INTERNALS, "coarseVisibilityMoveBlocks", def.coarseVisibilityMoveBlocks).set(cfg.coarseVisibilityMoveBlocks);
        forge.get(EngineConfig.CAT_INTERNALS, "dynamicLightScanIntervalTicks", def.dynamicLightScanIntervalTicks).set(cfg.dynamicLightScanIntervalTicks);
        forge.get(EngineConfig.CAT_INTERNALS, "autoDeferDynamicLightsToPulsar", def.autoDeferDynamicLightsToPulsar).set(cfg.autoDeferDynamicLightsToPulsar);
        forge.get(EngineConfig.CAT_INTERNALS, "enableFlareMetadataExport", def.enableFlareMetadataExport).set(cfg.enableFlareMetadataExport);
        forge.get(EngineConfig.CAT_INTERNALS, "enableExternalSpriteSync", def.enableExternalSpriteSync).set(cfg.enableExternalSpriteSync);
        forge.get(EngineConfig.CAT_INTERNALS, "enableVintageFixPalettePrewarm", def.enableVintageFixPalettePrewarm).set(cfg.enableVintageFixPalettePrewarm);
    }

    private static <E extends Enum<E>> E readEnum(
            Configuration forge,
            String category,
            String key,
            Class<E> type,
            E current,
            String comment
    ) {
        E[] constants = type.getEnumConstants();
        String[] valid = new String[constants.length];
        for (int i = 0; i < constants.length; i++) {
            valid[i] = constants[i].name();
        }
        String raw = forge.getString(key, category, current.name(), comment, valid);
        return parseEnum(type, raw, current);
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String raw, E fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return fallback;
        }
    }
}
