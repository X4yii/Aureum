package com.aureum.gui;

import com.aureum.AureumMod;
import com.aureum.config.AureumConfig;
import com.aureum.engine.AureumWorldRenderer;
import com.aureum.gui.components.AureumCommitSliderFloat;
import com.aureum.gui.components.AureumCommitSliderInt;
import com.x4yi.x4ui.client.gui.base.GuiBaseScreen;
import com.x4yi.x4ui.client.gui.component.GuiButton;
import com.x4yi.x4ui.client.gui.component.GuiComponent;
import com.x4yi.x4ui.client.gui.component.GuiLabel;
import com.x4yi.x4ui.client.gui.component.GuiPanel;
import com.x4yi.x4ui.client.gui.component.GuiScrollPanel;
import com.x4yi.x4ui.client.gui.component.GuiTextInput;
import com.x4yi.x4ui.client.gui.component.layout.FlexAlign;
import com.x4yi.x4ui.client.gui.component.layout.FlexDirection;
import com.x4yi.x4ui.client.gui.utils.Insets;
import com.x4yi.x4ui.common.State;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.settings.GameSettings;
import org.lwjgl.opengl.Display;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

public final class AureumVideoSettingsScreen extends GuiBaseScreen {
    private enum Category {
        GENERAL("General"),
        QUALITY("Quality"),
        ENGINE("Aureum"),
        POWER("Power"),
        EXTRA("Extra");

        final String label;

        Category(String label) {
            this.label = label;
        }
    }

    private record OptionEntry(
            Category category,
            String section,
            String searchText,
            String title,
            String tooltip,
            Supplier<GuiComponent> controlFactory
    ) {
    }

    private Category activeCategory = Category.GENERAL;
    private String searchQuery = "";
    private GuiPanel window;
    private GuiScrollPanel contentScroll;
    private GuiPanel tabsRow;
    private int scrollViewWidth = 400;
    private final List<GuiButton> tabButtons = new ArrayList<>();
    private final List<OptionEntry> allOptions = new ArrayList<>();
    private final List<Runnable> activeCommitters = new ArrayList<>();
    private boolean closingScreen = false;

    public AureumVideoSettingsScreen(GuiScreen parent) {
        super(parent, "Video Settings");
        this.dimColor = 0xB8080A10;
    }

    @Override
    protected void initComponents() {
        setTheme(AureumTheme.INSTANCE);
        tabButtons.clear();
        allOptions.clear();
        activeCommitters.clear();
        closingScreen = false;

        int winW = Math.max(260, Math.min(this.width - 16, 560));
        int winH = Math.max(190, Math.min(this.height - 16, 330));
        this.window = createCenteredWindow(winW, winH);
        this.window.setTheme(AureumTheme.INSTANCE);
        this.window.setPadding(new Insets(8));
        this.window.setGap(6);

        GuiPanel header = GuiPanel.row(6);
        header.addChild(new GuiLabel(0, 0, "Video Settings", AureumTheme.INSTANCE.getPrimaryColor()));
        header.addChild(GuiPanel.spacer());

        int searchW = winW < 360 ? 96 : 136;
        GuiTextInput searchInput = new GuiTextInput(0, 0, searchW, 16);
        searchInput.setPlaceholder("Search...");
        searchInput.setOnTextChanged(q -> {
            this.searchQuery = q != null ? q.trim().toLowerCase(Locale.ROOT) : "";
            rebuildGrid();
        });
        header.addChild(searchInput);
        window.addChild(header);

        this.tabsRow = GuiPanel.row(4);
        int tabW = Math.max(52, (winW - 16 - (Category.values().length - 1) * 4) / Category.values().length);
        for (Category cat : Category.values()) {
            GuiButton tabBtn = new GuiButton(0, 0, tabW, 18, cat.label, () -> {
                this.activeCategory = cat;
                updateTabButtons();
                rebuildGrid();
            }).withVariant(GuiButton.Variant.GHOST);
            tabButtons.add(tabBtn);
            tabsRow.addChild(tabBtn);
        }
        window.addChild(tabsRow);

        this.scrollViewWidth = winW - 16;
        int scrollH = Math.max(80, winH - 90);
        this.contentScroll = new GuiScrollPanel(0, 0, this.scrollViewWidth, scrollH);
        this.contentScroll.setFlexGrow(1.0f);
        window.addChild(this.contentScroll);

        GuiPanel footer = GuiPanel.row(6);
        GuiButton resetBtn = new GuiButton(0, 0, 62, 18, net.minecraft.client.resources.I18n.format("aureum.gui.reset"), this::resetAureumDefaults);
        GuiButton reloadBtn = new GuiButton(0, 0, 62, 18, net.minecraft.client.resources.I18n.format("aureum.gui.reload"), this::recalculateHardwareDefaults);
        footer.addChild(resetBtn);
        footer.addChild(reloadBtn);
        footer.addChild(GuiPanel.spacer());
        GuiButton doneBtn = new GuiButton(0, 0, 76, 18, net.minecraft.client.resources.I18n.format("aureum.gui.done"), this::closeScreen)
                .withVariant(GuiButton.Variant.PRIMARY);
        footer.addChild(doneBtn);
        window.addChild(footer);

        registerOptions();
        updateTabButtons();
        rebuildGrid();
    }

    @Override
    protected void onScreenResize(int newWidth, int newHeight) {
        if (this.window == null) {
            return;
        }
        int winW = Math.max(260, Math.min(newWidth - 16, 560));
        int winH = Math.max(190, Math.min(newHeight - 16, 330));
        this.window.setWidth(winW);
        this.window.setHeight(winH);
        this.window.setX((newWidth - winW) / 2);
        this.window.setY((newHeight - winH) / 2);

        int tabW = Math.max(52, (winW - 16 - (Category.values().length - 1) * 4) / Category.values().length);
        for (GuiButton btn : tabButtons) {
            btn.setWidth(tabW);
        }

        this.scrollViewWidth = winW - 16;
        if (this.contentScroll != null) {
            this.contentScroll.setWidth(this.scrollViewWidth);
            this.contentScroll.setHeight(Math.max(80, winH - 90));
        }
        rebuildGrid();
        this.rootPanel.requestLayout();
    }

    private void registerOptions() {
        GameSettings gs = this.mc.gameSettings;
        AureumConfig cfg = AureumMod.getConfig();

        addIntSlider(Category.GENERAL, "Display & Camera", "Render Distance", "Visible chunk radius. Applies on release without clearing VRAM.",
                2, com.aureum.engine.EngineConstants.MAX_RENDER_DISTANCE, 1, () -> gs.renderDistanceChunks,
                v -> v + " ch",
                VideoHotReloadCoordinator::applyRenderDistance);

        addIntSlider(Category.GENERAL, "Display & Camera", "Max Framerate", "Caps FPS (260 = Unlimited).",
                10, 260, 10, () -> gs.limitFramerate,
                v -> v >= 260 ? "Max" : String.valueOf(v),
                v -> VideoHotReloadCoordinator.applyInstant("Max FPS", () -> gs.limitFramerate = v));

        addToggle(Category.GENERAL, "Display & Camera", "VSync", "Synchronizes frames with monitor refresh rate.",
                () -> gs.enableVsync,
                () -> {
                    gs.enableVsync = !gs.enableVsync;
                    Display.setVSyncEnabled(gs.enableVsync);
                    VideoHotReloadCoordinator.applyInstant("VSync", null);
                });

        addFloatSlider(Category.GENERAL, "Display & Camera", "Brightness", "World gamma and ambient brightness.",
                0.0f, 1.0f, 0.05f, () -> gs.gammaSetting,
                v -> v <= 0.01f ? "Moody" : (v >= 0.99f ? "Bright" : Math.round(v * 100) + "%"),
                v -> VideoHotReloadCoordinator.applyInstant("Brightness", () -> gs.gammaSetting = v));

        addIntSlider(Category.GENERAL, "Display & Camera", "GUI Scale", "Interface scale (0 = Auto). Applies on release.",
                0, 4, 1, () -> gs.guiScale,
                v -> v == 0 ? "Auto" : v + "x",
                v -> VideoHotReloadCoordinator.applyGuiScale(v, () -> {
                    if (!this.closingScreen && this.mc != null) {
                        this.mc.displayGuiScreen(new AureumVideoSettingsScreen(this.parentScreen));
                    }
                }));

        addToggle(Category.GENERAL, "Display & Camera", "View Bobbing", "Camera bobbing while walking.",
                () -> gs.viewBobbing,
                () -> {
                    gs.viewBobbing = !gs.viewBobbing;
                    VideoHotReloadCoordinator.applyInstant("Bobbing", null);
                });

        addCycle(Category.GENERAL, "Display & Camera", "Attack Indicator", "Attack cooldown indicator placement.",
                () -> switch (gs.attackIndicator) {
                    case 0 -> "OFF";
                    case 1 -> "Crosshair";
                    default -> "Hotbar";
                },
                () -> {
                    gs.attackIndicator = (gs.attackIndicator + 1) % 3;
                    VideoHotReloadCoordinator.applyInstant("Attack Indicator", null);
                });

        addToggle(Category.QUALITY, "Lighting & Graphics", "Fancy Graphics", "Translucent leaves and full block detail.",
                () -> gs.fancyGraphics,
                () -> {
                    gs.fancyGraphics = !gs.fancyGraphics;
                    net.minecraft.init.Blocks.LEAVES.setGraphicsLevel(gs.fancyGraphics);
                    net.minecraft.init.Blocks.LEAVES2.setGraphicsLevel(gs.fancyGraphics);
                    gs.saveOptions();
                    VideoHotReloadCoordinator.applyEngineRestart("Graphics");
                });

        addCycle(Category.QUALITY, "Lighting & Graphics", "Smooth Lighting", "Per-vertex ambient occlusion and smooth light interpolation.",
                () -> switch (gs.ambientOcclusion) {
                    case 0 -> "OFF";
                    case 1 -> "Minimum";
                    default -> "Maximum";
                },
                () -> VideoHotReloadCoordinator.applyAmbientOcclusion((gs.ambientOcclusion + 1) % 3));

        addCycle(Category.QUALITY, "Lighting & Graphics", "Dynamic Lights", "GPU light volume: OFF, FAST (10Hz), REALTIME.",
                () -> cfg.dynamicLightMode.name(),
                () -> {
                    AureumConfig.DynamicLightMode[] vals = AureumConfig.DynamicLightMode.values();
                    cfg.dynamicLightMode = vals[(cfg.dynamicLightMode.ordinal() + 1) % vals.length];
                    VideoHotReloadCoordinator.applyShaderReload("DynLights");
                });

        addIntSlider(Category.QUALITY, "Lighting & Graphics", "Max Dyn Lights", "Maximum simultaneous GPU dynamic light sources.",
                0, 64, 4, () -> cfg.maxDynamicLights,
                String::valueOf,
                v -> {
                    cfg.maxDynamicLights = v;
                    VideoHotReloadCoordinator.applyInstant("Max DynLights", null);
                });

        addIntSlider(Category.QUALITY, "Lighting & Graphics", "Mipmap Levels", "Texture mipmap filtering. Applies on release.",
                0, 4, 1, () -> gs.mipmapLevels,
                v -> v == 0 ? "OFF" : String.valueOf(v),
                VideoHotReloadCoordinator::applyMipmapLevels);

        addCycle(Category.QUALITY, "Lighting & Graphics", "Particles", "World particle density.",
                () -> switch (gs.particleSetting) {
                    case 0 -> "All";
                    case 1 -> "Decreased";
                    default -> "Minimal";
                },
                () -> {
                    gs.particleSetting = (gs.particleSetting + 1) % 3;
                    VideoHotReloadCoordinator.applyInstant("Particles", null);
                });

        addToggle(Category.QUALITY, "Lighting & Graphics", "Entity Shadows", "Ground drop-shadows under entities.",
                () -> gs.entityShadows,
                () -> {
                    gs.entityShadows = !gs.entityShadows;
                    VideoHotReloadCoordinator.applyInstant("Entity Shadows", null);
                });

        addToggle(Category.QUALITY, "Details & Textures", "Connected Textures", "Connects glass/bookshelves by default and loads OptiFine/MCPatcher CTM packs.",
                () -> cfg.enableCtm,
                () -> {
                    cfg.enableCtm = !cfg.enableCtm;
                    VideoHotReloadCoordinator.applyEngineRestart("Connected Textures");
                });

        addCycle(Category.QUALITY, "Details & Textures", "Better Grass", "Extends grass, mycelium, and podzol onto block sides (OFF, FAST, FANCY).",
                () -> cfg.betterGrassMode.name(),
                () -> {
                    AureumConfig.BetterGrassMode[] vals = AureumConfig.BetterGrassMode.values();
                    cfg.betterGrassMode = vals[(cfg.betterGrassMode.ordinal() + 1) % vals.length];
                    VideoHotReloadCoordinator.applyEngineRestart("Better Grass");
                });

        addToggle(Category.QUALITY, "Details & Textures", "Better Snow", "Renders snow layers under partial blocks next to snow.",
                () -> cfg.enableBetterSnow,
                () -> {
                    cfg.enableBetterSnow = !cfg.enableBetterSnow;
                    VideoHotReloadCoordinator.applyEngineRestart("Better Snow");
                });

        addToggle(Category.QUALITY, "Details & Textures", "Custom Sky", "Renders OptiFine/MCPatcher skybox layers with underground culling.",
                () -> cfg.enableCustomSky,
                () -> {
                    cfg.enableCustomSky = !cfg.enableCustomSky;
                    VideoHotReloadCoordinator.applyInstant("Custom Sky", null);
                });

        addToggle(Category.QUALITY, "Details & Textures", "Custom Colormaps", "Applies OptiFine/MCPatcher biome, water, foliage, and fog colormaps.",
                () -> cfg.enableCustomColormaps,
                () -> {
                    cfg.enableCustomColormaps = !cfg.enableCustomColormaps;
                    VideoHotReloadCoordinator.applyEngineRestart("Custom Colormaps");
                });

        addToggle(Category.QUALITY, "Details & Textures", "Custom Entity Models", "Loads OptiFine/MCPatcher .jem entity models and animations.",
                () -> cfg.enableCem,
                () -> {
                    cfg.enableCem = !cfg.enableCem;
                    com.aureum.features.entitymodels.cem.CemRegistry.getInstance().reapplyAll();
                    VideoHotReloadCoordinator.applyInstant("CEM", null);
                });

        addToggle(Category.QUALITY, "Details & Textures", "Random Entities", "Applies OptiFine/MCPatcher random and conditional entity textures.",
                () -> cfg.enableRandomEntities,
                () -> {
                    cfg.enableRandomEntities = !cfg.enableRandomEntities;
                    com.aureum.features.entitymodels.random.RandomEntitiesManager.getInstance().clearWorldCache();
                    VideoHotReloadCoordinator.applyInstant("Random Entities", null);
                });

        addCycle(Category.QUALITY, "Details & Textures", "Clouds", "Sky cloud style.",
                () -> switch (gs.clouds) {
                    case 0 -> "OFF";
                    case 1 -> "Fast";
                    default -> "Fancy";
                },
                () -> {
                    gs.clouds = (gs.clouds + 1) % 3;
                    VideoHotReloadCoordinator.applyInstant("Clouds", null);
                });

        addToggle(Category.QUALITY, "Details & Textures", "Fast Clouds", "Static greedy-meshed cloud VBO instead of per-frame rebuilds.",
                () -> cfg.enableFastClouds,
                () -> {
                    cfg.enableFastClouds = !cfg.enableFastClouds;
                    VideoHotReloadCoordinator.applyInstant("Fast Clouds", null);
                });

        addToggle(Category.QUALITY, "Details & Textures", "Fast Weather", "Cached, frustum-culled, batched rain and snow rendering.",
                () -> cfg.enableFastWeather,
                () -> {
                    cfg.enableFastWeather = !cfg.enableFastWeather;
                    VideoHotReloadCoordinator.applyInstant("Fast Weather", null);
                });

        addToggle(Category.QUALITY, "Atmosphere & Fog", "Custom Fog", "Enables configurable fog start distance and density.",
                () -> cfg.enableCustomFog,
                () -> {
                    cfg.enableCustomFog = !cfg.enableCustomFog;
                    VideoHotReloadCoordinator.applyInstant("Custom Fog", null);
                });

        addIntSlider(Category.QUALITY, "Atmosphere & Fog", "Fog Start", "Fog start distance in chunks (0 = Auto).",
                AureumConfig.MIN_FOG_START_CHUNKS, AureumConfig.MAX_FOG_START_CHUNKS, 1, () -> cfg.fogStartChunks,
                v -> v == 0 ? "Auto" : v + " ch",
                v -> {
                    cfg.fogStartChunks = v;
                    VideoHotReloadCoordinator.applyInstant("Fog Start", null);
                });

        addFloatSlider(Category.QUALITY, "Atmosphere & Fog", "Fog Density", "Fog curve steepness multiplier.",
                AureumConfig.MIN_FOG_DENSITY, AureumConfig.MAX_FOG_DENSITY, 0.1f, () -> cfg.fogDensity,
                v -> String.format(Locale.ROOT, "%.1fx", v),
                v -> {
                    cfg.fogDensity = v;
                    VideoHotReloadCoordinator.applyInstant("Fog Density", null);
                });

        addToggle(Category.QUALITY, "Atmosphere & Fog", "Atmospheric Fog", "Subtle fog modulation during rain, snow, and deep caves.",
                () -> cfg.enableAtmosphericFog,
                () -> {
                    cfg.enableAtmosphericFog = !cfg.enableAtmosphericFog;
                    VideoHotReloadCoordinator.applyInstant("Atmospheric Fog", null);
                });

        addCycle(Category.ENGINE, "Core Engine", "VRAM Budget", "High-level VRAM budget preset (AUTO adapts to detected hardware).",
                () -> cfg.vramPreset.name(),
                () -> {
                    AureumConfig.VramPreset[] vals = AureumConfig.VramPreset.values();
                    cfg.vramPreset = vals[(cfg.vramPreset.ordinal() + 1) % vals.length];
                    VideoHotReloadCoordinator.applyEngineRestart("VRAM Budget");
                });

        addToggle(Category.ENGINE, "Core Engine", "MDI Chunk Renderer", "OpenGL 4.3+ Multi-Draw Indirect chunk rendering pipeline.",
                () -> cfg.enableChunkRenderer,
                () -> {
                    cfg.enableChunkRenderer = !cfg.enableChunkRenderer;
                    VideoHotReloadCoordinator.applyEngineRestart("Chunk Renderer");
                });

        int maxCores = Math.min(AureumConfig.MAX_MESHING_THREADS, Math.max(2, Runtime.getRuntime().availableProcessors()));
        addIntSlider(Category.ENGINE, "Core Engine", "Meshing Threads", "Async chunk meshing worker count (0 = Auto).",
                0, maxCores, 1, () -> Math.min(maxCores, cfg.meshingThreads),
                v -> v == 0 ? "Auto" : v + "t",
                v -> {
                    cfg.meshingThreads = v;
                    VideoHotReloadCoordinator.applyEngineRestart("Threads");
                });

        addToggle(Category.ENGINE, "Optimizations", "Cave Culling", "Directional occlusion graph culling for hidden caves and terrain.",
                () -> cfg.enableCaveCulling,
                () -> {
                    cfg.enableCaveCulling = !cfg.enableCaveCulling;
                    AureumWorldRenderer.getInstance().invalidateCulling();
                    VideoHotReloadCoordinator.applyInstant("Cave Culling", null);
                });

        addToggle(Category.ENGINE, "Optimizations", "Circular Distance", "Renders chunks in a circular radius instead of a square.",
                () -> cfg.enableCircularRenderDistance,
                () -> {
                    cfg.enableCircularRenderDistance = !cfg.enableCircularRenderDistance;
                    AureumWorldRenderer.getInstance().invalidateCulling();
                    VideoHotReloadCoordinator.applyInstant("Circular Distance", null);
                });

        addToggle(Category.ENGINE, "Optimizations", "Fog Culling", "Skips sections beyond active linear fog end distance.",
                () -> cfg.enableFogCulling,
                () -> {
                    cfg.enableFogCulling = !cfg.enableFogCulling;
                    AureumWorldRenderer.getInstance().invalidateCulling();
                    VideoHotReloadCoordinator.applyInstant("Fog Culling", null);
                });

        addToggle(Category.ENGINE, "Optimizations", "FastTESR Batching", "Batches compatible FastTESR tile entities into a single draw pass.",
                () -> cfg.enableFastTesrBatching,
                () -> {
                    cfg.enableFastTesrBatching = !cfg.enableFastTesrBatching;
                    VideoHotReloadCoordinator.applyInstant("FastTESR Batching", null);
                });

        addToggle(Category.ENGINE, "Optimizations", "Smart Animations", "Only ticks animated block textures visible inside the frustum.",
                () -> cfg.enableSmartAnimations,
                () -> {
                    cfg.enableSmartAnimations = !cfg.enableSmartAnimations;
                    VideoHotReloadCoordinator.applyInstant("Smart Anims", null);
                });

        addToggle(Category.ENGINE, "Optimizations", "Fast Particles", "GPU instanced particle rendering with overdraw capping.",
                () -> cfg.enableFastParticles,
                () -> {
                    cfg.enableFastParticles = !cfg.enableFastParticles;
                    VideoHotReloadCoordinator.applyInstant("Fast Particles", null);
                });

        addToggle(Category.POWER, "Background Throttling", "Dynamic FPS", "Throttles FPS when window is unfocused or minimized.",
                () -> cfg.enableDynamicFps,
                () -> {
                    cfg.enableDynamicFps = !cfg.enableDynamicFps;
                    VideoHotReloadCoordinator.applyInstant("Dynamic FPS", null);
                });

        addIntSlider(Category.POWER, "Background Throttling", "Unfocused FPS", "FPS cap while window is unfocused (0 = OFF).",
                AureumConfig.MIN_UNFOCUSED_FPS, AureumConfig.MAX_UNFOCUSED_FPS, 5, () -> cfg.unfocusedMaxFps,
                v -> v == 0 ? "OFF" : String.valueOf(v),
                v -> {
                    cfg.unfocusedMaxFps = v;
                    VideoHotReloadCoordinator.applyInstant("Unfocused FPS", null);
                });

        addIntSlider(Category.POWER, "Background Throttling", "Minimized FPS", "FPS cap while window is minimized (0 = OFF).",
                AureumConfig.MIN_MINIMIZED_FPS, AureumConfig.MAX_MINIMIZED_FPS, 5, () -> cfg.minimizedMaxFps,
                v -> v == 0 ? "OFF" : String.valueOf(v),
                v -> {
                    cfg.minimizedMaxFps = v;
                    VideoHotReloadCoordinator.applyInstant("Minimized FPS", null);
                });

        addToggle(Category.POWER, "Background Throttling", "Pause BG Anims", "Pauses texture animations while the window is unfocused.",
                () -> cfg.pauseAnimationsWhenUnfocused,
                () -> {
                    cfg.pauseAnimationsWhenUnfocused = !cfg.pauseAnimationsWhenUnfocused;
                    VideoHotReloadCoordinator.applyInstant("Pause Anims", null);
                });

        addCycle(Category.EXTRA, "HUD & Debug", "Show FPS", "On-screen FPS counter mode.",
                () -> cfg.fpsDisplayMode.name(),
                () -> {
                    AureumConfig.FpsDisplayMode[] vals = AureumConfig.FpsDisplayMode.values();
                    cfg.fpsDisplayMode = vals[(cfg.fpsDisplayMode.ordinal() + 1) % vals.length];
                    VideoHotReloadCoordinator.applyInstant("Show FPS", null);
                });

        addToggle(Category.EXTRA, "HUD & Debug", "F3 Overlay", "Shows Aureum renderer telemetry in the F3 debug screen.",
                () -> cfg.enableF3Overlay,
                () -> {
                    cfg.enableF3Overlay = !cfg.enableF3Overlay;
                    VideoHotReloadCoordinator.applyInstant("F3", null);
                });

        addToggle(Category.EXTRA, "Zoom", "Zoom", "Enables camera zoom keybind (Default: C).",
                () -> cfg.enableZoom,
                () -> {
                    cfg.enableZoom = !cfg.enableZoom;
                    VideoHotReloadCoordinator.applyInstant("Zoom", null);
                });

        addFloatSlider(Category.EXTRA, "Zoom", "Zoom Level", "Base zoom magnification divisor.",
                AureumConfig.MIN_ZOOM_DIVISOR, AureumConfig.MAX_ZOOM_DIVISOR, 0.5f, () -> cfg.zoomDivisor,
                v -> String.format(Locale.ROOT, "%.1fx", v),
                v -> {
                    cfg.zoomDivisor = v;
                    VideoHotReloadCoordinator.applyInstant("Zoom Level", null);
                });

        addToggle(Category.EXTRA, "Zoom", "Smooth Zoom", "Smoothly interpolates FOV when toggling zoom.",
                () -> cfg.zoomSmooth,
                () -> {
                    cfg.zoomSmooth = !cfg.zoomSmooth;
                    VideoHotReloadCoordinator.applyInstant("Smooth Zoom", null);
                });

        addToggle(Category.EXTRA, "Zoom", "Scroll Zoom", "Adjusts zoom magnification with the mouse wheel.",
                () -> cfg.zoomScroll,
                () -> {
                    cfg.zoomScroll = !cfg.zoomScroll;
                    VideoHotReloadCoordinator.applyInstant("Scroll Zoom", null);
                });

        addToggle(Category.EXTRA, "Zoom", "Zoom Cinematic", "Smooth cinematic camera movement while zooming.",
                () -> cfg.zoomCinematic,
                () -> {
                    cfg.zoomCinematic = !cfg.zoomCinematic;
                    VideoHotReloadCoordinator.applyInstant("Zoom Cinematic", null);
                });

        addToggle(Category.EXTRA, "Zoom", "Zoom Hide Hand", "Hides the first-person hand while zooming.",
                () -> cfg.zoomHideHand,
                () -> {
                    cfg.zoomHideHand = !cfg.zoomHideHand;
                    VideoHotReloadCoordinator.applyInstant("Zoom Hide Hand", null);
                });
    }

    private void addIntSlider(
            Category cat,
            String section,
            String title,
            String tooltip,
            int min,
            int max,
            int step,
            java.util.function.IntSupplier valueGetter,
            java.util.function.IntFunction<String> formatter,
            java.util.function.IntConsumer onCommit
    ) {
        Supplier<GuiComponent> factory = () -> {
            State<Integer> state = new State<>(Math.max(min, Math.min(max, valueGetter.getAsInt())));
            GuiLabel valLabel = new GuiLabel(0, 0, formatter.apply(state.get()), AureumTheme.INSTANCE.getPrimaryColor());
            valLabel.setWidth(36);
            AureumCommitSliderInt slider = new AureumCommitSliderInt(
                    76, 14, state, min, max, step,
                    v -> {
                        valLabel.setText(formatter.apply(v));
                        valLabel.setWidth(36);
                    },
                    onCommit
            );
            activeCommitters.add(slider::commitIfChanged);

            GuiPanel controlRow = GuiPanel.row(4);
            controlRow.setHugContent(false);
            controlRow.withPercentWidth(-1.0f);
            controlRow.setWidth(116);
            controlRow.setHeight(18);
            controlRow.addChild(slider);
            controlRow.addChild(valLabel);
            return controlRow;
        };
        allOptions.add(new OptionEntry(cat, section, (section + " " + title + " " + tooltip).toLowerCase(Locale.ROOT), title, tooltip, factory));
    }

    private void addFloatSlider(
            Category cat,
            String section,
            String title,
            String tooltip,
            float min,
            float max,
            float step,
            Supplier<Float> valueGetter,
            java.util.function.Function<Float, String> formatter,
            java.util.function.Consumer<Float> onCommit
    ) {
        Supplier<GuiComponent> factory = () -> {
            State<Float> state = new State<>(Math.max(min, Math.min(max, valueGetter.get())));
            GuiLabel valLabel = new GuiLabel(0, 0, formatter.apply(state.get()), AureumTheme.INSTANCE.getPrimaryColor());
            valLabel.setWidth(36);
            AureumCommitSliderFloat slider = new AureumCommitSliderFloat(
                    76, 14, state, min, max, step,
                    v -> {
                        valLabel.setText(formatter.apply(v));
                        valLabel.setWidth(36);
                    },
                    onCommit
            );
            activeCommitters.add(slider::commitIfChanged);

            GuiPanel controlRow = GuiPanel.row(4);
            controlRow.setHugContent(false);
            controlRow.withPercentWidth(-1.0f);
            controlRow.setWidth(116);
            controlRow.setHeight(18);
            controlRow.addChild(slider);
            controlRow.addChild(valLabel);
            return controlRow;
        };
        allOptions.add(new OptionEntry(cat, section, (section + " " + title + " " + tooltip).toLowerCase(Locale.ROOT), title, tooltip, factory));
    }

    private void addToggle(Category cat, String section, String title, String tooltip, Supplier<Boolean> getter, Runnable onToggle) {
        Supplier<GuiComponent> factory = () -> {
            boolean initial = getter.get();
            GuiButton btn = new GuiButton(0, 0, 54, 18, initial ? "ON" : "OFF", null);
            btn.withVariant(initial ? GuiButton.Variant.SUCCESS : GuiButton.Variant.DEFAULT);
            btn.setOnClick(() -> {
                onToggle.run();
                boolean now = getter.get();
                btn.setText(now ? "ON" : "OFF");
                btn.withVariant(now ? GuiButton.Variant.SUCCESS : GuiButton.Variant.DEFAULT);
            });
            return btn;
        };
        allOptions.add(new OptionEntry(cat, section, (section + " " + title + " " + tooltip).toLowerCase(Locale.ROOT), title, tooltip, factory));
    }

    private void addCycle(Category cat, String section, String title, String tooltip, Supplier<String> labelGetter, Runnable onCycle) {
        Supplier<GuiComponent> factory = () -> {
            GuiButton btn = new GuiButton(0, 0, 86, 18, labelGetter.get(), null);
            btn.setOnClick(() -> {
                onCycle.run();
                btn.setText(labelGetter.get());
            });
            return btn;
        };
        allOptions.add(new OptionEntry(cat, section, (section + " " + title + " " + tooltip).toLowerCase(Locale.ROOT), title, tooltip, factory));
    }

    private void flushPendingCommits() {
        for (int i = 0, n = activeCommitters.size(); i < n; i++) {
            activeCommitters.get(i).run();
        }
    }

    @Override
    public void onGuiClosed() {
        closingScreen = true;
        flushPendingCommits();
        super.onGuiClosed();
    }

    private void rebuildGrid() {
        flushPendingCommits();
        activeCommitters.clear();
        GuiPanel content = this.contentScroll.getContentPanel();
        content.clearChildren();
        content.setGap(5);

        int usableW = Math.max(200, this.scrollViewWidth - 10);
        boolean twoColumns = usableW >= 430;
        int cardW = twoColumns ? (usableW - 6) / 2 : usableW;

        boolean searching = !searchQuery.isEmpty();
        if (searching) {
            List<OptionEntry> filtered = new ArrayList<>();
            for (OptionEntry entry : allOptions) {
                if (entry.searchText.contains(searchQuery)) {
                    filtered.add(entry);
                }
            }
            addOptionRows(filtered, usableW, cardW, twoColumns);
        } else {
            Map<String, List<OptionEntry>> bySection = new LinkedHashMap<>();
            for (OptionEntry entry : allOptions) {
                if (entry.category == activeCategory) {
                    bySection.computeIfAbsent(entry.section, k -> new ArrayList<>()).add(entry);
                }
            }
            boolean showHeaders = bySection.size() > 1;
            for (Map.Entry<String, List<OptionEntry>> group : bySection.entrySet()) {
                if (showHeaders) {
                    this.contentScroll.addChild(buildSectionHeader(group.getKey(), usableW));
                }
                addOptionRows(group.getValue(), usableW, cardW, twoColumns);
            }
        }
        this.contentScroll.setScrollY(0);
        this.contentScroll.requestLayout();
    }

    private void addOptionRows(List<OptionEntry> items, int usableW, int cardW, boolean twoColumns) {
        if (twoColumns) {
            for (int i = 0; i < items.size(); i += 2) {
                GuiPanel pairRow = GuiPanel.row(6);
                pairRow.setHugContent(false);
                pairRow.withPercentWidth(-1.0f);
                pairRow.setWidth(usableW);
                pairRow.setHeight(28);
                pairRow.addChild(buildOptionTile(items.get(i), cardW));
                if (i + 1 < items.size()) {
                    pairRow.addChild(buildOptionTile(items.get(i + 1), cardW));
                }
                this.contentScroll.addChild(pairRow);
            }
        } else {
            for (OptionEntry entry : items) {
                this.contentScroll.addChild(buildOptionTile(entry, cardW));
            }
        }
    }

    private static GuiPanel buildSectionHeader(String title, int width) {
        GuiPanel row = new GuiPanel(0, 0, width, 14);
        row.setFlexDirection(FlexDirection.HORIZONTAL);
        row.setAlignItems(FlexAlign.CENTER);
        row.setPadding(new Insets(2, 4, 0, 4));
        GuiLabel lbl = new GuiLabel(0, 0, title.toUpperCase(Locale.ROOT), AureumTheme.INSTANCE.getPrimaryColor());
        lbl.setWidth(width - 8);
        row.addChild(lbl);
        return row;
    }

    private static GuiPanel buildOptionTile(OptionEntry entry, int cardW) {
        GuiPanel tile = new GuiPanel(0, 0, cardW, 28);
        tile.setFlexDirection(FlexDirection.HORIZONTAL);
        tile.setAlignItems(FlexAlign.CENTER);
        tile.setPadding(new Insets(4, 8, 4, 8));
        tile.setGap(6);
        tile.setBackgroundColor(AureumTheme.INSTANCE.getCardBackgroundColor());
        tile.setBorderColor(AureumTheme.INSTANCE.getCardBorderColor());
        tile.setBorderWidth(1);
        tile.setCornerRadius(4);
        tile.setTooltip(entry.tooltip);

        GuiComponent control = entry.controlFactory.get();
        GuiLabel lbl = new GuiLabel(0, 0, entry.title, AureumTheme.INSTANCE.getTextColor());
        lbl.setFlexGrow(1.0f);
        lbl.setWidth(Math.max(40, cardW - control.getWidth() - 22));
        tile.addChild(lbl);
        tile.addChild(control);
        return tile;
    }

    private void updateTabButtons() {
        Category[] cats = Category.values();
        for (int i = 0; i < tabButtons.size() && i < cats.length; i++) {
            tabButtons.get(i).setSelected(cats[i] == activeCategory);
        }
    }

    private void recalculateHardwareDefaults() {
        activeCommitters.clear();
        AureumMod.recalculateHardwareConfig();
        AureumWorldRenderer renderer = AureumWorldRenderer.getInstance();
        if (renderer.isActive() || renderer.isCircuitBreakerTripped()) {
            renderer.resetCircuitBreakerAndReload();
        } else if (this.mc != null && this.mc.renderGlobal != null) {
            this.mc.renderGlobal.loadRenderers();
        }
        if (this.mc != null) {
            this.mc.displayGuiScreen(new AureumVideoSettingsScreen(this.parentScreen));
        }
    }

    private void resetAureumDefaults() {
        activeCommitters.clear();
        AureumMod.getConfig().resetToDefaults();
        com.aureum.features.entitymodels.cem.CemRegistry.getInstance().reapplyAll();
        com.aureum.features.entitymodels.random.RandomEntitiesManager.getInstance().clearWorldCache();
        VideoHotReloadCoordinator.applyEngineRestart("Reset");
        this.mc.displayGuiScreen(new AureumVideoSettingsScreen(this.parentScreen));
    }
}
