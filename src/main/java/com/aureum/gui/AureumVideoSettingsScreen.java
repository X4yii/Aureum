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
import java.util.List;
import java.util.Locale;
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
            String searchText,
            String title,
            String tooltip,
            GuiComponent control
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

    public AureumVideoSettingsScreen(GuiScreen parent) {
        super(parent, "Video Settings");
        this.dimColor = 0xB8080A10;
    }

    @Override
    protected void initComponents() {
        setTheme(AureumTheme.INSTANCE);
        tabButtons.clear();
        allOptions.clear();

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
        GuiButton resetBtn = new GuiButton(0, 0, 62, 18, "Reset", this::resetAureumDefaults);
        GuiButton reloadBtn = new GuiButton(0, 0, 62, 18, "Reload", () ->
                AureumWorldRenderer.getInstance().onReloadRenderers());
        footer.addChild(resetBtn);
        footer.addChild(reloadBtn);
        footer.addChild(GuiPanel.spacer());
        GuiButton doneBtn = new GuiButton(0, 0, 76, 18, "Done", this::closeScreen)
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

        // === GENERAL ===
        addIntSlider(Category.GENERAL, "Render Distance", "Visible chunk radius. Applies on release without clearing VRAM.",
                2, com.aureum.engine.EngineConstants.MAX_RENDER_DISTANCE, 1, gs.renderDistanceChunks,
                v -> v + " ch",
                VideoHotReloadCoordinator::applyRenderDistance);

        addIntSlider(Category.GENERAL, "Max Framerate", "Caps FPS (260 = Unlimited).",
                10, 260, 10, gs.limitFramerate,
                v -> v >= 260 ? "Max" : String.valueOf(v),
                v -> VideoHotReloadCoordinator.applyInstant("Max FPS", () -> gs.limitFramerate = v));

        addFloatSlider(Category.GENERAL, "Brightness", "World gamma / brightness.",
                0.0f, 1.0f, 0.05f, gs.gammaSetting,
                v -> v <= 0.01f ? "Moody" : (v >= 0.99f ? "Bright" : Math.round(v * 100) + "%"),
                v -> VideoHotReloadCoordinator.applyInstant("Brightness", () -> gs.gammaSetting = v));

        addIntSlider(Category.GENERAL, "GUI Scale", "Interface scale (0 = Auto). Applies on release.",
                0, 4, 1, gs.guiScale,
                v -> v == 0 ? "Auto" : v + "x",
                v -> VideoHotReloadCoordinator.applyGuiScale(v, () -> {
                    if (this.mc != null) {
                        this.mc.displayGuiScreen(new AureumVideoSettingsScreen(this.parentScreen));
                    }
                }));

        addToggle(Category.GENERAL, "VSync", "Sync frames with monitor refresh.",
                () -> gs.enableVsync,
                () -> {
                    gs.enableVsync = !gs.enableVsync;
                    Display.setVSyncEnabled(gs.enableVsync);
                    VideoHotReloadCoordinator.applyInstant("VSync", null);
                });

        addToggle(Category.GENERAL, "View Bobbing", "Camera bobbing while walking.",
                () -> gs.viewBobbing,
                () -> {
                    gs.viewBobbing = !gs.viewBobbing;
                    VideoHotReloadCoordinator.applyInstant("Bobbing", null);
                });

        addCycle(Category.GENERAL, "Attack Indicator", "Cooldown indicator placement.",
                () -> switch (gs.attackIndicator) {
                    case 0 -> "OFF";
                    case 1 -> "Crosshair";
                    default -> "Hotbar";
                },
                () -> {
                    gs.attackIndicator = (gs.attackIndicator + 1) % 3;
                    VideoHotReloadCoordinator.applyInstant("Attack Indicator", null);
                });

        // === QUALITY (includes Lighting) ===
        addToggle(Category.QUALITY, "Fancy Graphics", "Translucent leaves and detailed effects.",
                () -> gs.fancyGraphics,
                () -> {
                    gs.fancyGraphics = !gs.fancyGraphics;
                    VideoHotReloadCoordinator.applyEngineRestart("Graphics");
                });

        addCycle(Category.QUALITY, "Smooth Lighting", "Per-vertex ambient occlusion.",
                () -> switch (gs.ambientOcclusion) {
                    case 0 -> "OFF";
                    case 1 -> "Minimum";
                    default -> "Maximum";
                },
                () -> VideoHotReloadCoordinator.applyAmbientOcclusion((gs.ambientOcclusion + 1) % 3));

        addCycle(Category.QUALITY, "Dynamic Lights", "GPU light volume: OFF, FAST (10Hz), REALTIME.",
                () -> cfg.dynamicLightMode.name(),
                () -> {
                    AureumConfig.DynamicLightMode[] vals = AureumConfig.DynamicLightMode.values();
                    cfg.dynamicLightMode = vals[(cfg.dynamicLightMode.ordinal() + 1) % vals.length];
                    VideoHotReloadCoordinator.applyShaderReload("DynLights");
                });

        addIntSlider(Category.QUALITY, "Max Dyn Lights", "Maximum active GPU light sources.",
                0, 64, 4, cfg.maxDynamicLights,
                String::valueOf,
                v -> {
                    cfg.maxDynamicLights = v;
                    VideoHotReloadCoordinator.applyInstant("Max DynLights", null);
                });

        addIntSlider(Category.QUALITY, "Mipmap Levels", "Texture mipmap filtering. Applies on release.",
                0, 4, 1, gs.mipmapLevels,
                v -> v == 0 ? "OFF" : String.valueOf(v),
                VideoHotReloadCoordinator::applyMipmapLevels);

        addCycle(Category.QUALITY, "Clouds", "Sky cloud rendering.",
                () -> switch (gs.clouds) {
                    case 0 -> "OFF";
                    case 1 -> "Fast";
                    default -> "Fancy";
                },
                () -> {
                    gs.clouds = (gs.clouds + 1) % 3;
                    VideoHotReloadCoordinator.applyInstant("Clouds", null);
                });

        addCycle(Category.QUALITY, "Particles", "Particle density.",
                () -> switch (gs.particleSetting) {
                    case 0 -> "All";
                    case 1 -> "Decreased";
                    default -> "Minimal";
                },
                () -> {
                    gs.particleSetting = (gs.particleSetting + 1) % 3;
                    VideoHotReloadCoordinator.applyInstant("Particles", null);
                });

        addToggle(Category.QUALITY, "Entity Shadows", "Ground drop-shadows under entities.",
                () -> gs.entityShadows,
                () -> {
                    gs.entityShadows = !gs.entityShadows;
                    VideoHotReloadCoordinator.applyInstant("Entity Shadows", null);
                });

        addToggle(Category.QUALITY, "Fast Clouds", "Static greedy-meshed cloud VBO instead of per-frame rebuilds.",
                () -> cfg.enableFastClouds,
                () -> {
                    cfg.enableFastClouds = !cfg.enableFastClouds;
                    VideoHotReloadCoordinator.applyInstant("Fast Clouds", null);
                });

        addToggle(Category.QUALITY, "Fast Weather", "Cached, frustum-culled, batched rain and snow rendering.",
                () -> cfg.enableFastWeather,
                () -> {
                    cfg.enableFastWeather = !cfg.enableFastWeather;
                    VideoHotReloadCoordinator.applyInstant("Fast Weather", null);
                });

        addToggle(Category.QUALITY, "Custom Fog", "Enables Aureum fog start and density controls.",
                () -> cfg.enableCustomFog,
                () -> {
                    cfg.enableCustomFog = !cfg.enableCustomFog;
                    VideoHotReloadCoordinator.applyInstant("Custom Fog", null);
                });

        addIntSlider(Category.QUALITY, "Fog Start", "Fog start distance in chunks (0 = Auto).",
                AureumConfig.MIN_FOG_START_CHUNKS, AureumConfig.MAX_FOG_START_CHUNKS, 1, cfg.fogStartChunks,
                v -> v == 0 ? "Auto" : v + " ch",
                v -> {
                    cfg.fogStartChunks = v;
                    VideoHotReloadCoordinator.applyInstant("Fog Start", null);
                });

        addFloatSlider(Category.QUALITY, "Fog Density", "Fog curve density multiplier.",
                AureumConfig.MIN_FOG_DENSITY, AureumConfig.MAX_FOG_DENSITY, 0.1f, cfg.fogDensity,
                v -> String.format(Locale.ROOT, "%.1fx", v),
                v -> {
                    cfg.fogDensity = v;
                    VideoHotReloadCoordinator.applyInstant("Fog Density", null);
                });

        addToggle(Category.QUALITY, "Atmospheric Fog", "Subtle fog modulation in rain, snow, and deep caves.",
                () -> cfg.enableAtmosphericFog,
                () -> {
                    cfg.enableAtmosphericFog = !cfg.enableAtmosphericFog;
                    VideoHotReloadCoordinator.applyInstant("Atmospheric Fog", null);
                });

        // === AUREUM ENGINE ===
        addCycle(Category.ENGINE, "Profile", "Tunes worker threads and VRAM budget.",
                () -> cfg.profile.name(),
                () -> {
                    AureumConfig.ProfileMode[] vals = AureumConfig.ProfileMode.values();
                    cfg.profile = vals[(cfg.profile.ordinal() + 1) % vals.length];
                    VideoHotReloadCoordinator.applyEngineRestart("Profile");
                });

        addToggle(Category.ENGINE, "MDI Chunk Renderer", "Replaces vanilla chunk renderer with Multi-Draw Indirect.",
                () -> cfg.enableChunkRenderer,
                () -> {
                    cfg.enableChunkRenderer = !cfg.enableChunkRenderer;
                    VideoHotReloadCoordinator.applyEngineRestart("Chunk Renderer");
                });

        int maxCores = Math.max(2, Runtime.getRuntime().availableProcessors());
        addIntSlider(Category.ENGINE, "Meshing Threads", "Async meshing threads (0 = Auto). Applies on release.",
                0, maxCores, 1, Math.min(maxCores, cfg.meshingThreadsOverride),
                v -> v == 0 ? "Auto" : v + "t",
                v -> {
                    cfg.meshingThreadsOverride = v;
                    VideoHotReloadCoordinator.applyEngineRestart("Threads");
                });

        addToggle(Category.ENGINE, "Entity Batching", "Groups FastTESRs and sorts entities by type.",
                () -> cfg.enableImmediateBatching,
                () -> {
                    cfg.enableImmediateBatching = !cfg.enableImmediateBatching;
                    VideoHotReloadCoordinator.applyInstant("Batching", null);
                });

        addToggle(Category.ENGINE, "Smart Animations", "Only ticks animated block textures visible in frustum.",
                () -> cfg.enableSmartAnimations,
                () -> {
                    cfg.enableSmartAnimations = !cfg.enableSmartAnimations;
                    VideoHotReloadCoordinator.applyInstant("Smart Anims", null);
                });

        addToggle(Category.ENGINE, "Fast Particles", "GPU instanced rendering and overdraw capping for particles.",
                () -> cfg.enableFastParticles,
                () -> {
                    cfg.enableFastParticles = !cfg.enableFastParticles;
                    VideoHotReloadCoordinator.applyInstant("Fast Particles", null);
                });

        addToggle(Category.EXTRA, "F3 Overlay", "Shows Aureum telemetry in F3 debug screen.",
                () -> cfg.enableF3Overlay,
                () -> {
                    cfg.enableF3Overlay = !cfg.enableF3Overlay;
                    VideoHotReloadCoordinator.applyInstant("F3", null);
                });

        addToggle(Category.EXTRA, "CTM", "Connected textures support (Reserved for future features).",
                () -> cfg.enableCtm,
                () -> {
                    cfg.enableCtm = !cfg.enableCtm;
                    VideoHotReloadCoordinator.applyInstant("CTM", null);
                });

        addToggle(Category.EXTRA, "Custom Sky", "Custom skybox support (Reserved for future features).",
                () -> cfg.enableCustomSky,
                () -> {
                    cfg.enableCustomSky = !cfg.enableCustomSky;
                    VideoHotReloadCoordinator.applyInstant("Custom Sky", null);
                });

        addToggle(Category.EXTRA, "CEM", "Custom entity models support (Reserved for future features).",
                () -> cfg.enableCem,
                () -> {
                    cfg.enableCem = !cfg.enableCem;
                    VideoHotReloadCoordinator.applyInstant("CEM", null);
                });

        addCycle(Category.EXTRA, "Show FPS", "On-screen FPS HUD mode.",
                () -> cfg.fpsDisplayMode.name(),
                () -> {
                    AureumConfig.FpsDisplayMode[] vals = AureumConfig.FpsDisplayMode.values();
                    cfg.fpsDisplayMode = vals[(cfg.fpsDisplayMode.ordinal() + 1) % vals.length];
                    VideoHotReloadCoordinator.applyInstant("Show FPS", null);
                });

        addToggle(Category.EXTRA, "Zoom", "Enables configurable camera zoom keybind (Default: C).",
                () -> cfg.enableZoom,
                () -> {
                    cfg.enableZoom = !cfg.enableZoom;
                    VideoHotReloadCoordinator.applyInstant("Zoom", null);
                });

        addFloatSlider(Category.EXTRA, "Zoom Level", "Base zoom magnification divisor.",
                AureumConfig.MIN_ZOOM_DIVISOR, AureumConfig.MAX_ZOOM_DIVISOR, 0.5f, cfg.zoomDivisor,
                v -> String.format(Locale.ROOT, "%.1fx", v),
                v -> {
                    cfg.zoomDivisor = v;
                    VideoHotReloadCoordinator.applyInstant("Zoom Level", null);
                });

        addToggle(Category.EXTRA, "Smooth Zoom", "Smoothly interpolates FOV when toggling zoom.",
                () -> cfg.zoomSmooth,
                () -> {
                    cfg.zoomSmooth = !cfg.zoomSmooth;
                    VideoHotReloadCoordinator.applyInstant("Smooth Zoom", null);
                });

        addToggle(Category.EXTRA, "Scroll Zoom", "Allows adjusting zoom level with the mouse wheel.",
                () -> cfg.zoomScroll,
                () -> {
                    cfg.zoomScroll = !cfg.zoomScroll;
                    VideoHotReloadCoordinator.applyInstant("Scroll Zoom", null);
                });

        addToggle(Category.EXTRA, "Zoom Cinematic", "Enables smooth cinematic camera while zooming.",
                () -> cfg.zoomCinematic,
                () -> {
                    cfg.zoomCinematic = !cfg.zoomCinematic;
                    VideoHotReloadCoordinator.applyInstant("Zoom Cinematic", null);
                });

        addToggle(Category.EXTRA, "Zoom Hide Hand", "Hides the first-person hand/item while zooming.",
                () -> cfg.zoomHideHand,
                () -> {
                    cfg.zoomHideHand = !cfg.zoomHideHand;
                    VideoHotReloadCoordinator.applyInstant("Zoom Hide Hand", null);
                });

        // === POWER ===
        addToggle(Category.POWER, "Dynamic FPS", "Throttles FPS when window is unfocused/minimized.",
                () -> cfg.enableDynamicFps,
                () -> {
                    cfg.enableDynamicFps = !cfg.enableDynamicFps;
                    VideoHotReloadCoordinator.applyInstant("Dynamic FPS", null);
                });

        addIntSlider(Category.POWER, "Unfocused FPS", "FPS cap when unfocused (0 = OFF).",
                AureumConfig.MIN_UNFOCUSED_FPS, AureumConfig.MAX_UNFOCUSED_FPS, 5, cfg.unfocusedMaxFps,
                v -> v == 0 ? "OFF" : String.valueOf(v),
                v -> {
                    cfg.unfocusedMaxFps = v;
                    VideoHotReloadCoordinator.applyInstant("Unfocused FPS", null);
                });

        addIntSlider(Category.POWER, "Minimized FPS", "FPS cap when minimized (0 = OFF).",
                AureumConfig.MIN_MINIMIZED_FPS, AureumConfig.MAX_MINIMIZED_FPS, 5, cfg.minimizedMaxFps,
                v -> v == 0 ? "OFF" : String.valueOf(v),
                v -> {
                    cfg.minimizedMaxFps = v;
                    VideoHotReloadCoordinator.applyInstant("Minimized FPS", null);
                });

        addToggle(Category.POWER, "Pause BG Anims", "Pauses texture animations while unfocused.",
                () -> cfg.pauseAnimationsWhenUnfocused,
                () -> {
                    cfg.pauseAnimationsWhenUnfocused = !cfg.pauseAnimationsWhenUnfocused;
                    VideoHotReloadCoordinator.applyInstant("Pause Anims", null);
                });
    }

    private void addIntSlider(
            Category cat,
            String title,
            String tooltip,
            int min,
            int max,
            int step,
            int initial,
            java.util.function.IntFunction<String> formatter,
            java.util.function.IntConsumer onCommit
    ) {
        State<Integer> state = new State<>(Math.max(min, Math.min(max, initial)));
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

        GuiPanel controlRow = GuiPanel.row(4);
        controlRow.setHugContent(false);
        controlRow.withPercentWidth(-1.0f);
        controlRow.setWidth(116);
        controlRow.setHeight(18);
        controlRow.addChild(slider);
        controlRow.addChild(valLabel);
        allOptions.add(new OptionEntry(cat, (title + " " + tooltip).toLowerCase(Locale.ROOT), title, tooltip, controlRow));
    }

    private void addFloatSlider(
            Category cat,
            String title,
            String tooltip,
            float min,
            float max,
            float step,
            float initial,
            java.util.function.Function<Float, String> formatter,
            java.util.function.Consumer<Float> onCommit
    ) {
        State<Float> state = new State<>(Math.max(min, Math.min(max, initial)));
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

        GuiPanel controlRow = GuiPanel.row(4);
        controlRow.setHugContent(false);
        controlRow.withPercentWidth(-1.0f);
        controlRow.setWidth(116);
        controlRow.setHeight(18);
        controlRow.addChild(slider);
        controlRow.addChild(valLabel);
        allOptions.add(new OptionEntry(cat, (title + " " + tooltip).toLowerCase(Locale.ROOT), title, tooltip, controlRow));
    }

    private void addToggle(Category cat, String title, String tooltip, Supplier<Boolean> getter, Runnable onToggle) {
        GuiButton btn = new GuiButton(0, 0, 54, 18, getter.get() ? "ON" : "OFF", null);
        btn.withVariant(getter.get() ? GuiButton.Variant.SUCCESS : GuiButton.Variant.DEFAULT);
        btn.setOnClick(() -> {
            onToggle.run();
            boolean now = getter.get();
            btn.setText(now ? "ON" : "OFF");
            btn.withVariant(now ? GuiButton.Variant.SUCCESS : GuiButton.Variant.DEFAULT);
        });
        allOptions.add(new OptionEntry(cat, (title + " " + tooltip).toLowerCase(Locale.ROOT), title, tooltip, btn));
    }

    private void addCycle(Category cat, String title, String tooltip, Supplier<String> labelGetter, Runnable onCycle) {
        GuiButton btn = new GuiButton(0, 0, 86, 18, labelGetter.get(), null);
        btn.setOnClick(() -> {
            onCycle.run();
            btn.setText(labelGetter.get());
        });
        allOptions.add(new OptionEntry(cat, (title + " " + tooltip).toLowerCase(Locale.ROOT), title, tooltip, btn));
    }

    private void rebuildGrid() {
        GuiPanel content = this.contentScroll.getContentPanel();
        content.clearChildren();
        content.setGap(5);

        int usableW = Math.max(200, this.scrollViewWidth - 10);
        boolean twoColumns = usableW >= 430;
        int cardW = twoColumns ? (usableW - 6) / 2 : usableW;

        boolean searching = !searchQuery.isEmpty();
        List<OptionEntry> filtered = new ArrayList<>();
        for (OptionEntry entry : allOptions) {
            if (searching ? entry.searchText.contains(searchQuery) : entry.category == activeCategory) {
                filtered.add(entry);
            }
        }

        if (twoColumns) {
            for (int i = 0; i < filtered.size(); i += 2) {
                GuiPanel pairRow = GuiPanel.row(6);
                pairRow.setHugContent(false);
                pairRow.withPercentWidth(-1.0f);
                pairRow.setWidth(usableW);
                pairRow.setHeight(28);
                pairRow.addChild(buildOptionTile(filtered.get(i), cardW));
                if (i + 1 < filtered.size()) {
                    pairRow.addChild(buildOptionTile(filtered.get(i + 1), cardW));
                }
                this.contentScroll.addChild(pairRow);
            }
        } else {
            for (OptionEntry entry : filtered) {
                this.contentScroll.addChild(buildOptionTile(entry, cardW));
            }
        }
        this.contentScroll.setScrollY(0);
        this.contentScroll.requestLayout();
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

        GuiLabel lbl = new GuiLabel(0, 0, entry.title, AureumTheme.INSTANCE.getTextColor());
        lbl.setFlexGrow(1.0f);
        lbl.setWidth(Math.max(40, cardW - entry.control.getWidth() - 22));
        tile.addChild(lbl);
        tile.addChild(entry.control);
        return tile;
    }

    private void updateTabButtons() {
        Category[] cats = Category.values();
        for (int i = 0; i < tabButtons.size() && i < cats.length; i++) {
            tabButtons.get(i).setSelected(cats[i] == activeCategory);
        }
    }

    private void resetAureumDefaults() {
        AureumMod.getConfig().resetToDefaults();
        VideoHotReloadCoordinator.applyEngineRestart("Reset");
        this.mc.displayGuiScreen(new AureumVideoSettingsScreen(this.parentScreen));
    }
}
