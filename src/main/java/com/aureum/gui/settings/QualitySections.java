package com.aureum.gui.settings;

import com.aureum.AureumMod;
import com.aureum.config.EngineConfig;
import com.aureum.engine.pipeline.SkyCapRenderer;
import com.aureum.features.ctm.CtmRegistry;
import com.aureum.features.entitymodels.cem.CemRegistry;
import com.aureum.features.entitymodels.random.RandomEntitiesManager;
import com.aureum.features.leaves.FastLeavesBackdropManager;
import com.aureum.features.water.WaterClarityController;
import com.aureum.gui.VideoHotReloadCoordinator;
import com.aureum.gui.recommendation.VisualRecommendationRules;

import java.util.Locale;

public final class QualitySections implements SettingsSectionProvider {
    private static final String SEC_LIGHTING = "Lighting & Foliage";
    private static final String SEC_FOG = "Atmosphere & Fog";
    private static final String SEC_RESOURCE_PACKS = "Resource Packs";

    @Override
    public SettingsCategory category() {
        return SettingsCategory.QUALITY;
    }

    @Override
    public int order() {
        return 20;
    }

    @Override
    public void register(OptionRegistrar reg, SettingsContext ctx) {
        EngineConfig cfg = ctx.config();
        if (cfg == null) {
            return;
        }

        reg.addToggle(SettingsCategory.QUALITY, OptionOrigin.QUALITY, SEC_LIGHTING,
                "Smooth Fluid Lighting [WIP]", "Work-in-progress per-vertex smooth light interpolation on water and non-emissive fluids.",
                () -> cfg.enableSmoothFluidLighting,
                () -> {
                    cfg.enableSmoothFluidLighting = !cfg.enableSmoothFluidLighting;
                    VideoHotReloadCoordinator.applyEngineRestart("Smooth Fluid Lighting [WIP]");
                },
                () -> VisualRecommendationRules.evaluateHeavyQualityFeature("Smooth Fluid Lighting", cfg.enableSmoothFluidLighting, AureumMod.getHardwareReport()));

        reg.addToggle(SettingsCategory.QUALITY, OptionOrigin.QUALITY, SEC_LIGHTING,
                "Clear Water", "Modern 1.13+ water transparency, deeper light penetration, and clear underwater fog. Auto-defers to Aqua Acrobatics.",
                () -> cfg.enableClearWater,
                () -> {
                    cfg.enableClearWater = !cfg.enableClearWater;
                    WaterClarityController.applyLightOpacity(cfg);
                    VideoHotReloadCoordinator.applyEngineRestart("Clear Water");
                });

        reg.addToggle(SettingsCategory.QUALITY, OptionOrigin.QUALITY, SEC_LIGHTING,
                "Fast Leaves Fill", "Fills transparent leaf gaps with a dynamic dark foliage tone in Fast graphics instead of pure black.",
                () -> cfg.enableFastLeavesFill,
                () -> {
                    cfg.enableFastLeavesFill = !cfg.enableFastLeavesFill;
                    FastLeavesBackdropManager.getInstance().reapplyToAtlas();
                    VideoHotReloadCoordinator.applyInstant("Fast Leaves Fill", null);
                });

        reg.addEnumCycle(SettingsCategory.QUALITY, OptionOrigin.QUALITY, SEC_LIGHTING,
                "Dynamic Lights", "GPU light volume: OFF, FAST (10Hz), REALTIME.",
                EngineConfig.DynamicLightMode.class, EngineConfig.DynamicLightMode.FAST,
                () -> cfg.dynamicLightMode,
                next -> {
                    cfg.dynamicLightMode = next;
                    VideoHotReloadCoordinator.applyShaderReload("DynLights");
                },
                null,
                () -> VisualRecommendationRules.evaluateDynamicLightMode(cfg.dynamicLightMode, AureumMod.getHardwareReport()));

        reg.addIntSlider(SettingsCategory.QUALITY, OptionOrigin.QUALITY, SEC_LIGHTING,
                "Max Dyn Lights", "Maximum simultaneous GPU dynamic light sources.",
                EngineConfig.MIN_DYNAMIC_LIGHTS, EngineConfig.MAX_DYNAMIC_LIGHTS, 4,
                () -> cfg.maxDynamicLights,
                String::valueOf,
                v -> {
                    cfg.maxDynamicLights = v;
                    VideoHotReloadCoordinator.applyInstant("Max DynLights", null);
                },
                () -> VisualRecommendationRules.evaluateMaxDynamicLights(cfg.maxDynamicLights, cfg.dynamicLightMode, AureumMod.getHardwareReport()));

        reg.addToggle(SettingsCategory.QUALITY, OptionOrigin.QUALITY, SEC_LIGHTING,
                "Disable Lights in Liquids", "Smoothly fades flame-based dynamic lights when submerged in water or liquids.",
                () -> cfg.disableLightsInLiquids,
                () -> {
                    cfg.disableLightsInLiquids = !cfg.disableLightsInLiquids;
                    VideoHotReloadCoordinator.applyInstant("Disable Lights in Liquids", null);
                });

        reg.addToggle(SettingsCategory.QUALITY, OptionOrigin.QUALITY, SEC_FOG,
                "Custom Fog", "Enables configurable fog start distance and density.",
                () -> cfg.enableCustomFog,
                () -> {
                    cfg.enableCustomFog = !cfg.enableCustomFog;
                    VideoHotReloadCoordinator.applyInstant("Custom Fog", null);
                });

        reg.addIntSlider(SettingsCategory.QUALITY, OptionOrigin.QUALITY, SEC_FOG,
                "Fog Start", "Fog start distance in chunks (0 = Auto).",
                EngineConfig.MIN_FOG_START_CHUNKS, EngineConfig.MAX_FOG_START_CHUNKS, 1,
                () -> cfg.fogStartChunks,
                v -> v == 0 ? "Auto" : v + " ch",
                v -> {
                    cfg.fogStartChunks = v;
                    VideoHotReloadCoordinator.applyInstant("Fog Start", null);
                });

        reg.addFloatSlider(SettingsCategory.QUALITY, OptionOrigin.QUALITY, SEC_FOG,
                "Fog Density", "Fog curve steepness multiplier.",
                EngineConfig.MIN_FOG_DENSITY, EngineConfig.MAX_FOG_DENSITY, 0.1f,
                () -> cfg.fogDensity,
                v -> String.format(Locale.ROOT, "%.1fx", v),
                v -> {
                    cfg.fogDensity = v;
                    VideoHotReloadCoordinator.applyInstant("Fog Density", null);
                });

        reg.addToggle(SettingsCategory.QUALITY, OptionOrigin.QUALITY, SEC_FOG,
                "Atmospheric Fog", "Subtle fog modulation during rain, snow, and deep caves.",
                () -> cfg.enableAtmosphericFog,
                () -> {
                    cfg.enableAtmosphericFog = !cfg.enableAtmosphericFog;
                    VideoHotReloadCoordinator.applyInstant("Atmospheric Fog", null);
                });

        reg.addToggle(SettingsCategory.QUALITY, OptionOrigin.QUALITY, SEC_FOG,
                "Sky Horizon Fix [WIP]", "Work-in-progress unbroken radial sky dome and horizon cutoff fix. Disable if a sky mod conflicts.",
                () -> cfg.enableSkyHorizonFix,
                () -> {
                    cfg.enableSkyHorizonFix = !cfg.enableSkyHorizonFix;
                    if (!cfg.enableSkyHorizonFix) {
                        SkyCapRenderer.getInstance().destroy();
                    }
                    VideoHotReloadCoordinator.applyInstant("Sky Horizon Fix [WIP]", null);
                });

        reg.addToggle(SettingsCategory.QUALITY, OptionOrigin.RESOURCE_PACKS, SEC_RESOURCE_PACKS,
                "Connected Textures", "Connects glass/bookshelves by default and loads OptiFine/MCPatcher CTM packs.",
                () -> cfg.enableCtm,
                () -> {
                    cfg.enableCtm = !cfg.enableCtm;
                    if (CtmRegistry.getInstance().needsResourceReloadToEnable()) {
                        VideoHotReloadCoordinator.applyResourceReload("Connected Textures");
                    } else {
                        VideoHotReloadCoordinator.applyEngineRestart("Connected Textures");
                    }
                });

        reg.addEnumCycle(SettingsCategory.QUALITY, OptionOrigin.RESOURCE_PACKS, SEC_RESOURCE_PACKS,
                "Better Grass", "Extends grass, mycelium, and podzol onto block sides (OFF, FAST, FANCY).",
                EngineConfig.BetterGrassMode.class, EngineConfig.BetterGrassMode.OFF,
                () -> cfg.betterGrassMode,
                next -> {
                    cfg.betterGrassMode = next;
                    VideoHotReloadCoordinator.applyEngineRestart("Better Grass");
                },
                null,
                () -> VisualRecommendationRules.evaluateHeavyQualityFeature(
                        "Better Grass FANCY", cfg.betterGrassMode == EngineConfig.BetterGrassMode.FANCY, AureumMod.getHardwareReport()));

        reg.addToggle(SettingsCategory.QUALITY, OptionOrigin.RESOURCE_PACKS, SEC_RESOURCE_PACKS,
                "Better Snow", "Renders snow layers under partial blocks next to snow.",
                () -> cfg.enableBetterSnow,
                () -> {
                    cfg.enableBetterSnow = !cfg.enableBetterSnow;
                    VideoHotReloadCoordinator.applyEngineRestart("Better Snow");
                },
                () -> VisualRecommendationRules.evaluateHeavyQualityFeature("Better Snow", cfg.enableBetterSnow, AureumMod.getHardwareReport()));

        reg.addToggle(SettingsCategory.QUALITY, OptionOrigin.RESOURCE_PACKS, SEC_RESOURCE_PACKS,
                "Custom Sky", "Renders OptiFine/MCPatcher skybox layers with underground culling.",
                () -> cfg.enableCustomSky,
                () -> {
                    cfg.enableCustomSky = !cfg.enableCustomSky;
                    VideoHotReloadCoordinator.applyInstant("Custom Sky", null);
                });

        reg.addToggle(SettingsCategory.QUALITY, OptionOrigin.RESOURCE_PACKS, SEC_RESOURCE_PACKS,
                "Custom Colormaps", "Applies OptiFine/MCPatcher biome, water, foliage, and fog colormaps.",
                () -> cfg.enableCustomColormaps,
                () -> {
                    cfg.enableCustomColormaps = !cfg.enableCustomColormaps;
                    VideoHotReloadCoordinator.applyEngineRestart("Custom Colormaps");
                });

        reg.addToggle(SettingsCategory.QUALITY, OptionOrigin.RESOURCE_PACKS, SEC_RESOURCE_PACKS,
                "Custom Entity Models", "Loads OptiFine/MCPatcher .jem entity models and animations.",
                () -> cfg.enableCem,
                () -> {
                    cfg.enableCem = !cfg.enableCem;
                    CemRegistry.getInstance().reapplyAll();
                    VideoHotReloadCoordinator.applyInstant("CEM", null);
                });

        reg.addToggle(SettingsCategory.QUALITY, OptionOrigin.RESOURCE_PACKS, SEC_RESOURCE_PACKS,
                "Random Entities", "Applies OptiFine/MCPatcher random and conditional entity textures.",
                () -> cfg.enableRandomEntities,
                () -> {
                    cfg.enableRandomEntities = !cfg.enableRandomEntities;
                    RandomEntitiesManager.getInstance().clearWorldCache();
                    VideoHotReloadCoordinator.applyInstant("Random Entities", null);
                });

        reg.addToggle(SettingsCategory.QUALITY, OptionOrigin.RESOURCE_PACKS, SEC_RESOURCE_PACKS,
                "Emissive Textures", "Renders OptiFine *_e.png fullbright overlays on blocks and entities.",
                () -> cfg.enableEmissiveTextures,
                () -> {
                    cfg.enableEmissiveTextures = !cfg.enableEmissiveTextures;
                    VideoHotReloadCoordinator.applyEngineRestart("Emissive Textures");
                });
    }
}
