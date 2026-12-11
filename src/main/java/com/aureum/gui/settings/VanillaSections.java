package com.aureum.gui.settings;

import com.aureum.AureumMod;
import com.aureum.engine.EngineConstants;
import com.aureum.gui.VideoHotReloadCoordinator;
import com.aureum.gui.recommendation.ResourceRecommendationRules;
import com.aureum.gui.recommendation.VisualRecommendationRules;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.init.Blocks;

public final class VanillaSections implements SettingsSectionProvider {
    private static final String SEC_DISPLAY = "Display & Camera";
    private static final String SEC_GRAPHICS = "Graphics";

    @Override
    public SettingsCategory category() {
        return SettingsCategory.GENERAL;
    }

    @Override
    public int order() {
        return 10;
    }

    @Override
    public void register(OptionRegistrar reg, SettingsContext ctx) {
        GameSettings gs = ctx.gameSettings();
        if (gs == null) {
            return;
        }

        reg.addIntSlider(SettingsCategory.GENERAL, OptionOrigin.VANILLA, SEC_DISPLAY,
                "Render Distance", "Visible chunk radius. Applies on release without clearing VRAM.",
                2, EngineConstants.MAX_RENDER_DISTANCE, 1,
                () -> gs.renderDistanceChunks,
                v -> v + " ch",
                VideoHotReloadCoordinator::applyRenderDistance,
                () -> ResourceRecommendationRules.evaluateRenderDistance(gs.renderDistanceChunks, AureumMod.getHardwareReport()));

        reg.addIntSlider(SettingsCategory.GENERAL, OptionOrigin.VANILLA, SEC_DISPLAY,
                "Max Framerate", "Caps FPS (260 = Unlimited).",
                10, 260, 10,
                () -> gs.limitFramerate,
                v -> v >= 260 ? "Max" : String.valueOf(v),
                v -> VideoHotReloadCoordinator.applyInstant("Max FPS", () -> gs.limitFramerate = v));

        reg.addToggle(SettingsCategory.GENERAL, OptionOrigin.VANILLA, SEC_DISPLAY,
                "VSync", "Synchronizes frames with monitor refresh rate.",
                () -> gs.enableVsync,
                () -> VideoHotReloadCoordinator.applyVsync(!gs.enableVsync));

        reg.addFloatSlider(SettingsCategory.GENERAL, OptionOrigin.VANILLA, SEC_DISPLAY,
                "Brightness", "World gamma and ambient brightness.",
                0.0f, 1.0f, 0.05f,
                () -> gs.gammaSetting,
                v -> v <= 0.01f ? "Moody" : (v >= 0.99f ? "Bright" : Math.round(v * 100) + "%"),
                v -> VideoHotReloadCoordinator.applyInstant("Brightness", () -> gs.gammaSetting = v));

        reg.addIntSlider(SettingsCategory.GENERAL, OptionOrigin.VANILLA, SEC_DISPLAY,
                "GUI Scale", "Interface scale (0 = Auto). Applies on release.",
                0, 4, 1,
                () -> gs.guiScale,
                v -> v == 0 ? "Auto" : v + "x",
                v -> VideoHotReloadCoordinator.applyGuiScale(v, ctx.onReopenScreen()));

        reg.addToggle(SettingsCategory.GENERAL, OptionOrigin.VANILLA, SEC_DISPLAY,
                "View Bobbing", "Camera bobbing while walking.",
                () -> gs.viewBobbing,
                () -> {
                    gs.viewBobbing = !gs.viewBobbing;
                    VideoHotReloadCoordinator.applyInstant("Bobbing", null);
                });

        reg.addCycle(SettingsCategory.GENERAL, OptionOrigin.VANILLA, SEC_DISPLAY,
                "Attack Indicator", "Attack cooldown indicator placement.",
                () -> switch (gs.attackIndicator) {
                    case 0 -> "OFF";
                    case 1 -> "Crosshair";
                    default -> "Hotbar";
                },
                () -> {
                    gs.attackIndicator = (gs.attackIndicator + 1) % 3;
                    VideoHotReloadCoordinator.applyInstant("Attack Indicator", null);
                });

        reg.addToggle(SettingsCategory.GENERAL, OptionOrigin.VANILLA, SEC_GRAPHICS,
                "Fancy Graphics", "Translucent leaves and full block detail.",
                () -> gs.fancyGraphics,
                () -> {
                    gs.fancyGraphics = !gs.fancyGraphics;
                    Blocks.LEAVES.setGraphicsLevel(gs.fancyGraphics);
                    Blocks.LEAVES2.setGraphicsLevel(gs.fancyGraphics);
                    gs.saveOptions();
                    VideoHotReloadCoordinator.applyEngineRestart("Graphics");
                },
                () -> VisualRecommendationRules.evaluateFancyGraphics(gs.fancyGraphics, AureumMod.getHardwareReport()));

        reg.addCycle(SettingsCategory.GENERAL, OptionOrigin.VANILLA, SEC_GRAPHICS,
                "Smooth Lighting", "Per-vertex ambient occlusion and smooth light interpolation.",
                () -> switch (gs.ambientOcclusion) {
                    case 0 -> "OFF";
                    case 1 -> "Minimum";
                    default -> "Maximum";
                },
                () -> VideoHotReloadCoordinator.applyAmbientOcclusion((gs.ambientOcclusion + 1) % 3),
                () -> VisualRecommendationRules.evaluateSmoothLighting(gs.ambientOcclusion, AureumMod.getHardwareReport()));

        reg.addIntSlider(SettingsCategory.GENERAL, OptionOrigin.VANILLA, SEC_GRAPHICS,
                "Mipmap Levels", "Texture mipmap filtering. Applies on release.",
                0, 4, 1,
                () -> gs.mipmapLevels,
                v -> v == 0 ? "OFF" : String.valueOf(v),
                VideoHotReloadCoordinator::applyMipmapLevels,
                () -> VisualRecommendationRules.evaluateMipmapLevels(gs.mipmapLevels, AureumMod.getHardwareReport()));

        reg.addCycle(SettingsCategory.GENERAL, OptionOrigin.VANILLA, SEC_GRAPHICS,
                "Particles", "World particle density.",
                () -> switch (gs.particleSetting) {
                    case 0 -> "All";
                    case 1 -> "Decreased";
                    default -> "Minimal";
                },
                () -> {
                    gs.particleSetting = (gs.particleSetting + 1) % 3;
                    VideoHotReloadCoordinator.applyInstant("Particles", null);
                });

        reg.addToggle(SettingsCategory.GENERAL, OptionOrigin.VANILLA, SEC_GRAPHICS,
                "Entity Shadows", "Ground drop-shadows under entities.",
                () -> gs.entityShadows,
                () -> {
                    gs.entityShadows = !gs.entityShadows;
                    VideoHotReloadCoordinator.applyInstant("Entity Shadows", null);
                });

        reg.addCycle(SettingsCategory.GENERAL, OptionOrigin.VANILLA, SEC_GRAPHICS,
                "Clouds", "Sky cloud style.",
                () -> switch (gs.clouds) {
                    case 0 -> "OFF";
                    case 1 -> "Fast";
                    default -> "Fancy";
                },
                () -> {
                    gs.clouds = (gs.clouds + 1) % 3;
                    VideoHotReloadCoordinator.applyInstant("Clouds", null);
                });
    }
}
