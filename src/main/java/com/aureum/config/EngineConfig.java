package com.aureum.config;

import com.aureum.engine.EngineConstants;
import net.minecraftforge.common.config.Configuration;

import java.nio.file.Path;
import java.util.Locale;

public final class EngineConfig {
    public static final String CAT_ENGINE = "engine";
    public static final String CAT_QUALITY = "quality";
    public static final String CAT_POWER = "power";
    public static final String CAT_EXTRA = "extra";
    public static final String CAT_FEATURES = "features";

    public static final int MIN_DYNAMIC_LIGHTS = 0;
    public static final int MAX_DYNAMIC_LIGHTS = EngineConstants.MAX_DYNAMIC_LIGHTS;
    public static final int MIN_UNFOCUSED_FPS = 0;
    public static final int MAX_UNFOCUSED_FPS = 240;
    public static final int MIN_MINIMIZED_FPS = 0;
    public static final int MAX_MINIMIZED_FPS = 60;
    public static final int MIN_MESHING_THREADS = 0;
    public static final int MAX_MESHING_THREADS = 32;
    public static final int MIN_FOG_START_CHUNKS = 0;
    public static final int MAX_FOG_START_CHUNKS = EngineConstants.MAX_RENDER_DISTANCE;
    public static final float MIN_FOG_DENSITY = 0.1f;
    public static final float MAX_FOG_DENSITY = 3.0f;
    public static final float MIN_ZOOM_DIVISOR = 1.5f;
    public static final float MAX_ZOOM_DIVISOR = 12.0f;

    public enum FpsDisplayMode {
        OFF,
        SIMPLE,
        ADVANCED
    }

    public enum VramPreset {
        AUTO,
        CONSERVATIVE,
        BALANCED,
        GENEROUS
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

    public boolean hardwareInitialized = false;
    public VramPreset vramPreset = VramPreset.AUTO;

    public boolean enableFastTesrBatching = true;
    public boolean enableSmartAnimations = true;
    public boolean enableCaveCulling = true;
    public boolean enableCircularRenderDistance = true;
    public boolean enableFogCulling = true;
    public boolean enableFastParticles = true;
    public boolean enableFastClouds = true;
    public boolean enableFastWeather = true;
    public boolean skipClientRelightNonSurface = false;
    public boolean enableFastEntityUnload = true;
    public boolean enableCustomFog = true;
    public int fogStartChunks = 0;
    public float fogDensity = 1.0f;
    public boolean enableAtmosphericFog = true;
    public boolean enableF3Overlay = true;

    public volatile boolean enableCtm = true;
    public volatile BetterGrassMode betterGrassMode = BetterGrassMode.OFF;
    public volatile boolean enableBetterSnow = false;
    public boolean enableCustomSky = true;
    public volatile boolean enableCustomColormaps = true;
    public boolean enableCem = true;
    public boolean enableRandomEntities = true;
    public volatile boolean enableEmissiveTextures = true;

    public DynamicLightMode dynamicLightMode = DynamicLightMode.FAST;
    public int maxDynamicLights = 32;

    public boolean enableDynamicFps = true;
    public int unfocusedMaxFps = 15;
    public int minimizedMaxFps = 5;
    public boolean pauseAnimationsWhenUnfocused = true;

    public FpsDisplayMode fpsDisplayMode = FpsDisplayMode.OFF;
    public boolean enableZoom = true;
    public float zoomDivisor = 4.0f;
    public boolean zoomSmooth = true;
    public boolean zoomScroll = true;
    public boolean zoomCinematic = true;
    public boolean zoomHideHand = true;
    public boolean suppressReplacedModsNotice = false;

    public int meshingThreads = 0;

    public static EngineConfig defaults() {
        return new EngineConfig();
    }

    public static EngineConfig loadOrCreate(Path path) {
        EngineConfig cfg = new EngineConfig();
        Configuration forge = new Configuration(path.toFile());
        forge.load();
        cfg.syncFromForge(forge);
        cfg.sanitize();
        if (forge.hasChanged()) {
            forge.save();
        }
        return cfg;
    }

    public void save(Path path) {
        sanitize();
        Configuration forge = new Configuration(path.toFile());
        forge.load();
        writeToForge(forge);
        forge.save();
    }

    public void resetToDefaults() {
        EngineConfig def = defaults();
        this.hardwareInitialized = def.hardwareInitialized;
        this.vramPreset = def.vramPreset;
        this.enableFastTesrBatching = def.enableFastTesrBatching;
        this.enableSmartAnimations = def.enableSmartAnimations;
        this.enableCaveCulling = def.enableCaveCulling;
        this.enableCircularRenderDistance = def.enableCircularRenderDistance;
        this.enableFogCulling = def.enableFogCulling;
        this.enableFastParticles = def.enableFastParticles;
        this.enableFastClouds = def.enableFastClouds;
        this.enableFastWeather = def.enableFastWeather;
        this.skipClientRelightNonSurface = def.skipClientRelightNonSurface;
        this.enableFastEntityUnload = def.enableFastEntityUnload;
        this.enableCustomFog = def.enableCustomFog;
        this.fogStartChunks = def.fogStartChunks;
        this.fogDensity = def.fogDensity;
        this.enableAtmosphericFog = def.enableAtmosphericFog;
        this.enableF3Overlay = def.enableF3Overlay;
        this.enableCtm = def.enableCtm;
        this.betterGrassMode = def.betterGrassMode;
        this.enableBetterSnow = def.enableBetterSnow;
        this.enableCustomSky = def.enableCustomSky;
        this.enableCustomColormaps = def.enableCustomColormaps;
        this.enableCem = def.enableCem;
        this.enableRandomEntities = def.enableRandomEntities;
        this.enableEmissiveTextures = def.enableEmissiveTextures;
        this.dynamicLightMode = def.dynamicLightMode;
        this.maxDynamicLights = def.maxDynamicLights;
        this.enableDynamicFps = def.enableDynamicFps;
        this.unfocusedMaxFps = def.unfocusedMaxFps;
        this.minimizedMaxFps = def.minimizedMaxFps;
        this.pauseAnimationsWhenUnfocused = def.pauseAnimationsWhenUnfocused;
        this.fpsDisplayMode = def.fpsDisplayMode;
        this.enableZoom = def.enableZoom;
        this.zoomDivisor = def.zoomDivisor;
        this.zoomSmooth = def.zoomSmooth;
        this.zoomScroll = def.zoomScroll;
        this.zoomCinematic = def.zoomCinematic;
        this.zoomHideHand = def.zoomHideHand;
        this.suppressReplacedModsNotice = def.suppressReplacedModsNotice;
        this.meshingThreads = def.meshingThreads;
    }

    public void sanitize() {
        if (vramPreset == null) {
            vramPreset = VramPreset.AUTO;
        }
        if (dynamicLightMode == null) {
            dynamicLightMode = DynamicLightMode.FAST;
        }
        if (fpsDisplayMode == null) {
            fpsDisplayMode = FpsDisplayMode.OFF;
        }
        if (betterGrassMode == null) {
            betterGrassMode = BetterGrassMode.OFF;
        }
        maxDynamicLights = Math.max(MIN_DYNAMIC_LIGHTS, Math.min(MAX_DYNAMIC_LIGHTS, maxDynamicLights));
        unfocusedMaxFps = Math.max(MIN_UNFOCUSED_FPS, Math.min(MAX_UNFOCUSED_FPS, unfocusedMaxFps));
        minimizedMaxFps = Math.max(MIN_MINIMIZED_FPS, Math.min(MAX_MINIMIZED_FPS, minimizedMaxFps));
        meshingThreads = Math.max(MIN_MESHING_THREADS, Math.min(MAX_MESHING_THREADS, meshingThreads));
        fogStartChunks = Math.max(MIN_FOG_START_CHUNKS, Math.min(MAX_FOG_START_CHUNKS, fogStartChunks));
        if (Float.isNaN(fogDensity) || Float.isInfinite(fogDensity)) {
            fogDensity = 1.0f;
        }
        fogDensity = Math.max(MIN_FOG_DENSITY, Math.min(MAX_FOG_DENSITY, fogDensity));
        if (Float.isNaN(zoomDivisor) || Float.isInfinite(zoomDivisor)) {
            zoomDivisor = 4.0f;
        }
        zoomDivisor = Math.max(MIN_ZOOM_DIVISOR, Math.min(MAX_ZOOM_DIVISOR, zoomDivisor));
    }

    private void syncFromForge(Configuration forge) {
        hardwareInitialized = forge.getBoolean(
                "hardwareInitialized", CAT_ENGINE, hardwareInitialized,
                "Indicates whether dynamic hardware auto-configuration has been applied.");

        String vramRaw = forge.getString(
                "vramPreset", CAT_ENGINE, vramPreset.name(),
                "High-level VRAM budget preset: AUTO, CONSERVATIVE, BALANCED, GENEROUS",
                new String[]{"AUTO", "CONSERVATIVE", "BALANCED", "GENEROUS"});
        vramPreset = parseEnum(VramPreset.class, vramRaw, VramPreset.AUTO);

        meshingThreads = forge.getInt(
                "meshingThreads", CAT_ENGINE, meshingThreads, MIN_MESHING_THREADS, MAX_MESHING_THREADS,
                "Async chunk meshing worker threads (0 = Auto).");
        enableFastTesrBatching = forge.getBoolean(
                "enableFastTesrBatching", CAT_ENGINE, enableFastTesrBatching,
                "Batches compatible FastTESR tile entities into a single draw pass.");
        enableSmartAnimations = forge.getBoolean(
                "enableSmartAnimations", CAT_ENGINE, enableSmartAnimations,
                "Only updates animated block textures visible inside the frustum.");
        enableCaveCulling = forge.getBoolean(
                "enableCaveCulling", CAT_ENGINE, enableCaveCulling,
                "Enables directional occlusion graph culling for hidden caves and terrain.");
        enableCircularRenderDistance = forge.getBoolean(
                "enableCircularRenderDistance", CAT_ENGINE, enableCircularRenderDistance,
                "Uses a circular render distance instead of a square grid.");
        enableFogCulling = forge.getBoolean(
                "enableFogCulling", CAT_ENGINE, enableFogCulling,
                "Skips chunk sections beyond the active linear fog end distance.");
        enableFastParticles = forge.getBoolean(
                "enableFastParticles", CAT_ENGINE, enableFastParticles,
                "Uses GPU instanced rendering and overdraw capping for standard particles.");
        enableF3Overlay = forge.getBoolean(
                "enableF3Overlay", CAT_ENGINE, enableF3Overlay,
                "Shows renderer telemetry in the F3 debug screen.");
        skipClientRelightNonSurface = forge.getBoolean(
                "skipClientRelightNonSurface", CAT_ENGINE, skipClientRelightNonSurface,
                "Skips vanilla client resetRelightChecks on full chunks in non-surface dimensions when Alfheim is absent.");
        enableFastEntityUnload = forge.getBoolean(
                "enableFastEntityUnload", CAT_ENGINE, enableFastEntityUnload,
                "Uses O(n+m) set-based removal instead of O(n*m) ArrayList.removeAll during client entity unloads.");

        String dlRaw = forge.getString(
                "dynamicLightMode", CAT_QUALITY, dynamicLightMode.name(),
                "GPU dynamic lighting mode: OFF, FAST, REALTIME",
                new String[]{"OFF", "FAST", "REALTIME"});
        dynamicLightMode = parseEnum(DynamicLightMode.class, dlRaw, DynamicLightMode.FAST);

        maxDynamicLights = forge.getInt(
                "maxDynamicLights", CAT_QUALITY, maxDynamicLights, MIN_DYNAMIC_LIGHTS, MAX_DYNAMIC_LIGHTS,
                "Maximum active GPU dynamic light sources.");
        enableFastClouds = forge.getBoolean(
                "enableFastClouds", CAT_QUALITY, enableFastClouds,
                "Uses static greedy-meshed cloud VBO instead of rebuilding cloud quads every frame.");
        enableFastWeather = forge.getBoolean(
                "enableFastWeather", CAT_QUALITY, enableFastWeather,
                "Uses cached, frustum-culled, batched rain and snow rendering.");
        enableCustomFog = forge.getBoolean(
                "enableCustomFog", CAT_QUALITY, enableCustomFog,
                "Enables configurable distance and density fog controls.");
        fogStartChunks = forge.getInt(
                "fogStartChunks", CAT_QUALITY, fogStartChunks, MIN_FOG_START_CHUNKS, MAX_FOG_START_CHUNKS,
                "Fog start distance in chunks from the player (0 = Auto/Vanilla).");
        fogDensity = forge.getFloat(
                "fogDensity", CAT_QUALITY, fogDensity, MIN_FOG_DENSITY, MAX_FOG_DENSITY,
                "Multiplier for fog curve density/steepness.");
        enableAtmosphericFog = forge.getBoolean(
                "enableAtmosphericFog", CAT_QUALITY, enableAtmosphericFog,
                "Modulates fog subtly during rain, snow, and deep underground caves.");

        enableDynamicFps = forge.getBoolean(
                "enableDynamicFps", CAT_POWER, enableDynamicFps,
                "Throttles FPS when window is unfocused or minimized.");
        unfocusedMaxFps = forge.getInt(
                "unfocusedMaxFps", CAT_POWER, unfocusedMaxFps, MIN_UNFOCUSED_FPS, MAX_UNFOCUSED_FPS,
                "FPS cap while window is unfocused (0 = OFF).");
        minimizedMaxFps = forge.getInt(
                "minimizedMaxFps", CAT_POWER, minimizedMaxFps, MIN_MINIMIZED_FPS, MAX_MINIMIZED_FPS,
                "FPS cap while window is minimized (0 = OFF).");
        pauseAnimationsWhenUnfocused = forge.getBoolean(
                "pauseAnimationsWhenUnfocused", CAT_POWER, pauseAnimationsWhenUnfocused,
                "Pauses texture animations while window is unfocused.");

        String fpsRaw = forge.getString(
                "fpsDisplayMode", CAT_EXTRA, fpsDisplayMode.name(),
                "On-screen FPS HUD mode: OFF, SIMPLE, ADVANCED",
                new String[]{"OFF", "SIMPLE", "ADVANCED"});
        fpsDisplayMode = parseEnum(FpsDisplayMode.class, fpsRaw, FpsDisplayMode.OFF);
        enableZoom = forge.getBoolean(
                "enableZoom", CAT_EXTRA, enableZoom,
                "Enables configurable camera zoom keybind.");
        zoomDivisor = forge.getFloat(
                "zoomDivisor", CAT_EXTRA, zoomDivisor, MIN_ZOOM_DIVISOR, MAX_ZOOM_DIVISOR,
                "Base zoom magnification divisor.");
        zoomSmooth = forge.getBoolean(
                "zoomSmooth", CAT_EXTRA, zoomSmooth,
                "Smoothly interpolates FOV when toggling zoom.");
        zoomScroll = forge.getBoolean(
                "zoomScroll", CAT_EXTRA, zoomScroll,
                "Allows adjusting zoom level with the mouse wheel.");
        zoomCinematic = forge.getBoolean(
                "zoomCinematic", CAT_EXTRA, zoomCinematic,
                "Enables cinematic smooth camera while zooming.");
        zoomHideHand = forge.getBoolean(
                "zoomHideHand", CAT_EXTRA, zoomHideHand,
                "Hides the first-person hand/item while zooming.");
        suppressReplacedModsNotice = forge.getBoolean(
                "suppressReplacedModsNotice", CAT_EXTRA, suppressReplacedModsNotice,
                "Suppresses the startup notice listing mods replaced by built-in features.");

        enableCtm = forge.getBoolean(
                "enableCtm", CAT_FEATURES, enableCtm,
                "Enables OptiFine/MCPatcher Connected Textures evaluated during chunk meshing.");
        String bgRaw = forge.getString(
                "betterGrassMode", CAT_FEATURES, betterGrassMode.name(),
                "Better Grass mode: OFF, FAST, FANCY",
                new String[]{"OFF", "FAST", "FANCY"});
        betterGrassMode = parseEnum(BetterGrassMode.class, bgRaw, BetterGrassMode.OFF);
        enableBetterSnow = forge.getBoolean(
                "enableBetterSnow", CAT_FEATURES, enableBetterSnow,
                "Renders snow layers under compatible partial blocks adjacent to snow.");
        enableCustomSky = forge.getBoolean(
                "enableCustomSky", CAT_FEATURES, enableCustomSky,
                "Enables OptiFine Custom Sky layers.");
        enableCustomColormaps = forge.getBoolean(
                "enableCustomColormaps", CAT_FEATURES, enableCustomColormaps,
                "Enables OptiFine Custom Colormaps.");
        enableCem = forge.getBoolean(
                "enableCem", CAT_FEATURES, enableCem,
                "Enables OptiFine Custom Entity Models.");
        enableRandomEntities = forge.getBoolean(
                "enableRandomEntities", CAT_FEATURES, enableRandomEntities,
                "Enables OptiFine Random Entities textures.");
        enableEmissiveTextures = forge.getBoolean(
                "enableEmissiveTextures", CAT_FEATURES, enableEmissiveTextures,
                "Enables OptiFine Emissive Textures (*_e.png fullbright overlays).");
    }

    private void writeToForge(Configuration forge) {
        forge.get(CAT_ENGINE, "hardwareInitialized", false).set(hardwareInitialized);
        forge.get(CAT_ENGINE, "vramPreset", VramPreset.AUTO.name()).set(vramPreset.name());
        forge.get(CAT_ENGINE, "meshingThreads", 0).set(meshingThreads);
        forge.get(CAT_ENGINE, "enableFastTesrBatching", true).set(enableFastTesrBatching);
        forge.get(CAT_ENGINE, "enableSmartAnimations", true).set(enableSmartAnimations);
        forge.get(CAT_ENGINE, "enableCaveCulling", true).set(enableCaveCulling);
        forge.get(CAT_ENGINE, "enableCircularRenderDistance", true).set(enableCircularRenderDistance);
        forge.get(CAT_ENGINE, "enableFogCulling", true).set(enableFogCulling);
        forge.get(CAT_ENGINE, "enableFastParticles", true).set(enableFastParticles);
        forge.get(CAT_ENGINE, "enableF3Overlay", true).set(enableF3Overlay);
        forge.get(CAT_ENGINE, "skipClientRelightNonSurface", false).set(skipClientRelightNonSurface);
        forge.get(CAT_ENGINE, "enableFastEntityUnload", true).set(enableFastEntityUnload);

        forge.get(CAT_QUALITY, "dynamicLightMode", DynamicLightMode.FAST.name()).set(dynamicLightMode.name());
        forge.get(CAT_QUALITY, "maxDynamicLights", 32).set(maxDynamicLights);
        forge.get(CAT_QUALITY, "enableFastClouds", true).set(enableFastClouds);
        forge.get(CAT_QUALITY, "enableFastWeather", true).set(enableFastWeather);
        forge.get(CAT_QUALITY, "enableCustomFog", true).set(enableCustomFog);
        forge.get(CAT_QUALITY, "fogStartChunks", 0).set(fogStartChunks);
        forge.get(CAT_QUALITY, "fogDensity", 1.0f).set(fogDensity);
        forge.get(CAT_QUALITY, "enableAtmosphericFog", true).set(enableAtmosphericFog);

        forge.get(CAT_POWER, "enableDynamicFps", true).set(enableDynamicFps);
        forge.get(CAT_POWER, "unfocusedMaxFps", 15).set(unfocusedMaxFps);
        forge.get(CAT_POWER, "minimizedMaxFps", 5).set(minimizedMaxFps);
        forge.get(CAT_POWER, "pauseAnimationsWhenUnfocused", true).set(pauseAnimationsWhenUnfocused);

        forge.get(CAT_EXTRA, "fpsDisplayMode", FpsDisplayMode.OFF.name()).set(fpsDisplayMode.name());
        forge.get(CAT_EXTRA, "enableZoom", true).set(enableZoom);
        forge.get(CAT_EXTRA, "zoomDivisor", 4.0f).set(zoomDivisor);
        forge.get(CAT_EXTRA, "zoomSmooth", true).set(zoomSmooth);
        forge.get(CAT_EXTRA, "zoomScroll", true).set(zoomScroll);
        forge.get(CAT_EXTRA, "zoomCinematic", true).set(zoomCinematic);
        forge.get(CAT_EXTRA, "zoomHideHand", true).set(zoomHideHand);
        forge.get(CAT_EXTRA, "suppressReplacedModsNotice", false).set(suppressReplacedModsNotice);

        forge.get(CAT_FEATURES, "enableCtm", true).set(enableCtm);
        forge.get(CAT_FEATURES, "betterGrassMode", BetterGrassMode.OFF.name()).set(betterGrassMode.name());
        forge.get(CAT_FEATURES, "enableBetterSnow", false).set(enableBetterSnow);
        forge.get(CAT_FEATURES, "enableCustomSky", true).set(enableCustomSky);
        forge.get(CAT_FEATURES, "enableCustomColormaps", true).set(enableCustomColormaps);
        forge.get(CAT_FEATURES, "enableCem", true).set(enableCem);
        forge.get(CAT_FEATURES, "enableRandomEntities", true).set(enableRandomEntities);
        forge.get(CAT_FEATURES, "enableEmissiveTextures", true).set(enableEmissiveTextures);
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
