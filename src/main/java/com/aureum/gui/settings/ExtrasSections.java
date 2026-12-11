package com.aureum.gui.settings;

import com.aureum.config.EngineConfig;
import com.aureum.features.zoom.ZoomController;
import com.aureum.gui.VideoHotReloadCoordinator;

import java.util.Locale;

public final class ExtrasSections implements SettingsSectionProvider {
    private static final String SEC_FPS_HUD = "HUD - Show FPS";
    private static final String SEC_DIAGNOSTICS = "Diagnostics";
    private static final String SEC_ZOOM_BEHAVIOR = "Zoom - Behavior";
    private static final String SEC_ZOOM_CAMERA = "Zoom - Camera & Visuals";

    @Override
    public SettingsCategory category() {
        return SettingsCategory.EXTRAS;
    }

    @Override
    public int order() {
        return 40;
    }

    @Override
    public void register(OptionRegistrar reg, SettingsContext ctx) {
        EngineConfig cfg = ctx.config();
        if (cfg == null) {
            return;
        }

        reg.addEnumCycle(SettingsCategory.EXTRAS, OptionOrigin.HUD, SEC_FPS_HUD,
                "Show FPS", "On-screen FPS counter detail level (OFF, SIMPLE, EXTENDED, ADVANCED).",
                EngineConfig.FpsDisplayMode.class, EngineConfig.FpsDisplayMode.OFF,
                () -> cfg.fpsDisplayMode,
                next -> {
                    cfg.fpsDisplayMode = next;
                    VideoHotReloadCoordinator.applyInstant("Show FPS", null);
                },
                null);

        reg.addEnumCycle(SettingsCategory.EXTRAS, OptionOrigin.HUD, SEC_FPS_HUD,
                "HUD Position", "Anchor corner or top edge for the FPS HUD.",
                EngineConfig.FpsHudPosition.class, EngineConfig.FpsHudPosition.TOP_LEFT,
                () -> cfg.fpsHudPosition,
                next -> {
                    cfg.fpsHudPosition = next;
                    VideoHotReloadCoordinator.applyInstant("HUD Position", null);
                },
                ExtrasSections::formatHudPosition);

        reg.addEnumCycle(SettingsCategory.EXTRAS, OptionOrigin.HUD, SEC_FPS_HUD,
                "HUD Style", "Panel layout style (BOX, COMPACT, TRANSPARENT).",
                EngineConfig.FpsHudStyle.class, EngineConfig.FpsHudStyle.BOX,
                () -> cfg.fpsHudStyle,
                next -> {
                    cfg.fpsHudStyle = next;
                    VideoHotReloadCoordinator.applyInstant("HUD Style", null);
                },
                null);

        reg.addEnumCycle(SettingsCategory.EXTRAS, OptionOrigin.HUD, SEC_FPS_HUD,
                "HUD Color", "NEUTRAL, ACCENT, or DYNAMIC relative to active FPS cap and monitor Hz.",
                EngineConfig.FpsHudColorMode.class, EngineConfig.FpsHudColorMode.NEUTRAL,
                () -> cfg.fpsHudColorMode,
                next -> {
                    cfg.fpsHudColorMode = next;
                    VideoHotReloadCoordinator.applyInstant("HUD Color", null);
                },
                null);

        reg.addFloatSlider(SettingsCategory.EXTRAS, OptionOrigin.HUD, SEC_FPS_HUD,
                "HUD Scale", "Scale multiplier for the FPS HUD.",
                EngineConfig.MIN_FPS_HUD_SCALE, EngineConfig.MAX_FPS_HUD_SCALE, 0.25f,
                () -> cfg.fpsHudScale,
                v -> String.format(Locale.ROOT, "%.2fx", v),
                v -> {
                    cfg.fpsHudScale = v;
                    VideoHotReloadCoordinator.applyInstant("HUD Scale", null);
                });

        reg.addFloatSlider(SettingsCategory.EXTRAS, OptionOrigin.HUD, SEC_FPS_HUD,
                "HUD Opacity", "Background opacity for BOX and COMPACT HUD styles.",
                EngineConfig.MIN_FPS_HUD_OPACITY, EngineConfig.MAX_FPS_HUD_OPACITY, 0.05f,
                () -> cfg.fpsHudOpacity,
                v -> Math.round(v * 100.0f) + "%",
                v -> {
                    cfg.fpsHudOpacity = v;
                    VideoHotReloadCoordinator.applyInstant("HUD Opacity", null);
                });

        reg.addIntSlider(SettingsCategory.EXTRAS, OptionOrigin.HUD, SEC_FPS_HUD,
                "Offset X", "Horizontal margin in pixels from the selected anchor.",
                EngineConfig.MIN_FPS_HUD_OFFSET, EngineConfig.MAX_FPS_HUD_OFFSET, 2,
                () -> cfg.fpsHudOffsetX,
                v -> v + " px",
                v -> {
                    cfg.fpsHudOffsetX = v;
                    VideoHotReloadCoordinator.applyInstant("HUD Offset X", null);
                });

        reg.addIntSlider(SettingsCategory.EXTRAS, OptionOrigin.HUD, SEC_FPS_HUD,
                "Offset Y", "Vertical margin in pixels from the selected anchor.",
                EngineConfig.MIN_FPS_HUD_OFFSET, EngineConfig.MAX_FPS_HUD_OFFSET, 2,
                () -> cfg.fpsHudOffsetY,
                v -> v + " px",
                v -> {
                    cfg.fpsHudOffsetY = v;
                    VideoHotReloadCoordinator.applyInstant("HUD Offset Y", null);
                });

        reg.addToggle(SettingsCategory.EXTRAS, OptionOrigin.HUD, SEC_FPS_HUD,
                "Show Memory", "Appends JVM heap memory percentage to the FPS HUD.",
                () -> cfg.fpsHudShowMemory,
                () -> {
                    cfg.fpsHudShowMemory = !cfg.fpsHudShowMemory;
                    VideoHotReloadCoordinator.applyInstant("HUD Memory", null);
                });

        reg.addToggle(SettingsCategory.EXTRAS, OptionOrigin.HUD, SEC_FPS_HUD,
                "Hide in F3", "Hides the FPS HUD while the F3 debug screen is visible.",
                () -> cfg.fpsHudHideInF3,
                () -> {
                    cfg.fpsHudHideInF3 = !cfg.fpsHudHideInF3;
                    VideoHotReloadCoordinator.applyInstant("HUD Hide F3", null);
                });

        reg.addToggle(SettingsCategory.EXTRAS, OptionOrigin.HUD, SEC_DIAGNOSTICS,
                "F3 Overlay", "Shows renderer telemetry in the F3 debug screen.",
                () -> cfg.enableF3Overlay,
                () -> {
                    cfg.enableF3Overlay = !cfg.enableF3Overlay;
                    VideoHotReloadCoordinator.applyInstant("F3 Overlay", null);
                });

        reg.addToggle(SettingsCategory.EXTRAS, OptionOrigin.ZOOM, SEC_ZOOM_BEHAVIOR,
                "Zoom", "Enables camera zoom keybind (Default: C).",
                () -> cfg.enableZoom,
                () -> {
                    cfg.enableZoom = !cfg.enableZoom;
                    VideoHotReloadCoordinator.applyInstant("Zoom", null);
                });

        reg.addEnumCycle(SettingsCategory.EXTRAS, OptionOrigin.ZOOM, SEC_ZOOM_BEHAVIOR,
                "Zoom Mode", "Activation behavior: HOLD, TOGGLE, or PERSISTENT.",
                EngineConfig.ZoomMode.class, EngineConfig.ZoomMode.HOLD,
                () -> cfg.zoomMode,
                next -> {
                    cfg.zoomMode = next;
                    VideoHotReloadCoordinator.applyInstant("Zoom Mode", null);
                },
                null);

        reg.addFloatSlider(SettingsCategory.EXTRAS, OptionOrigin.ZOOM, SEC_ZOOM_BEHAVIOR,
                "Base Zoom", "Base zoom magnification divisor.",
                EngineConfig.MIN_ZOOM_DIVISOR, EngineConfig.MAX_ZOOM_DIVISOR, 0.5f,
                () -> cfg.zoomDivisor,
                v -> String.format(Locale.ROOT, "%.1fx", v),
                v -> {
                    cfg.zoomDivisor = v;
                    ZoomController.getInstance().resetScrollToBase();
                    VideoHotReloadCoordinator.applyInstant("Base Zoom", null);
                });

        reg.addToggle(SettingsCategory.EXTRAS, OptionOrigin.ZOOM, SEC_ZOOM_BEHAVIOR,
                "Scroll Zoom", "Adjusts zoom magnification with the mouse wheel (middle-click resets).",
                () -> cfg.zoomScroll,
                () -> {
                    cfg.zoomScroll = !cfg.zoomScroll;
                    VideoHotReloadCoordinator.applyInstant("Scroll Zoom", null);
                });

        reg.addFloatSlider(SettingsCategory.EXTRAS, OptionOrigin.ZOOM, SEC_ZOOM_BEHAVIOR,
                "Scroll Step", "Magnification multiplier per scroll notch or zoom in/out key.",
                EngineConfig.MIN_ZOOM_SCROLL_STEP, EngineConfig.MAX_ZOOM_SCROLL_STEP, 0.05f,
                () -> cfg.zoomScrollStep,
                v -> String.format(Locale.ROOT, "%.2fx", v),
                v -> {
                    cfg.zoomScrollStep = v;
                    VideoHotReloadCoordinator.applyInstant("Scroll Step", null);
                });

        reg.addToggle(SettingsCategory.EXTRAS, OptionOrigin.ZOOM, SEC_ZOOM_BEHAVIOR,
                "Remember Scroll", "Keeps scrolled magnification across zoom activations.",
                () -> cfg.zoomRememberScroll,
                () -> {
                    cfg.zoomRememberScroll = !cfg.zoomRememberScroll;
                    if (!cfg.zoomRememberScroll) {
                        ZoomController.getInstance().resetScrollToBase();
                    }
                    VideoHotReloadCoordinator.applyInstant("Remember Scroll", null);
                });

        reg.addEnumCycle(SettingsCategory.EXTRAS, OptionOrigin.ZOOM, SEC_ZOOM_CAMERA,
                "Transition", "FOV interpolation curve: OFF, SMOOTH, LINEAR, or EASE_OUT.",
                EngineConfig.ZoomTransition.class, EngineConfig.ZoomTransition.SMOOTH,
                () -> cfg.zoomTransition,
                next -> {
                    cfg.zoomTransition = next;
                    VideoHotReloadCoordinator.applyInstant("Zoom Transition", null);
                },
                ExtrasSections::formatZoomTransition);

        reg.addFloatSlider(SettingsCategory.EXTRAS, OptionOrigin.ZOOM, SEC_ZOOM_CAMERA,
                "Transition Speed", "Speed multiplier for zoom FOV transitions.",
                EngineConfig.MIN_ZOOM_TRANSITION_SPEED, EngineConfig.MAX_ZOOM_TRANSITION_SPEED, 0.25f,
                () -> cfg.zoomTransitionSpeed,
                v -> String.format(Locale.ROOT, "%.2fx", v),
                v -> {
                    cfg.zoomTransitionSpeed = v;
                    VideoHotReloadCoordinator.applyInstant("Transition Speed", null);
                });

        reg.addFloatSlider(SettingsCategory.EXTRAS, OptionOrigin.ZOOM, SEC_ZOOM_CAMERA,
                "Relative Sensitivity", "Scales mouse sensitivity proportionally with zoom level.",
                EngineConfig.MIN_ZOOM_RELATIVE_SENSITIVITY, EngineConfig.MAX_ZOOM_RELATIVE_SENSITIVITY, 0.05f,
                () -> cfg.zoomRelativeSensitivity,
                v -> Math.round(v * 100.0f) + "%",
                v -> {
                    cfg.zoomRelativeSensitivity = v;
                    VideoHotReloadCoordinator.applyInstant("Relative Sensitivity", null);
                });

        reg.addEnumCycle(SettingsCategory.EXTRAS, OptionOrigin.ZOOM, SEC_ZOOM_CAMERA,
                "Cinematic Camera", "Smooth camera inertia while zooming (OFF, VANILLA, MULTIPLIED).",
                EngineConfig.ZoomCinematicMode.class, EngineConfig.ZoomCinematicMode.OFF,
                () -> cfg.zoomCinematicMode,
                next -> {
                    cfg.zoomCinematicMode = next;
                    VideoHotReloadCoordinator.applyInstant("Cinematic Camera", null);
                },
                null);

        reg.addToggle(SettingsCategory.EXTRAS, OptionOrigin.ZOOM, SEC_ZOOM_CAMERA,
                "Disable Bobbing", "Suppresses camera view bobbing while zoomed.",
                () -> cfg.zoomDisableBobbing,
                () -> {
                    cfg.zoomDisableBobbing = !cfg.zoomDisableBobbing;
                    VideoHotReloadCoordinator.applyInstant("Disable Bobbing", null);
                });

        reg.addToggle(SettingsCategory.EXTRAS, OptionOrigin.ZOOM, SEC_ZOOM_CAMERA,
                "Zoom Vignette", "Draws a subtle edge vignette proportional to zoom progress.",
                () -> cfg.zoomVignette,
                () -> {
                    cfg.zoomVignette = !cfg.zoomVignette;
                    VideoHotReloadCoordinator.applyInstant("Zoom Vignette", null);
                });

        reg.addToggle(SettingsCategory.EXTRAS, OptionOrigin.ZOOM, SEC_ZOOM_CAMERA,
                "Hide Hand", "Hides the first-person hand while zooming.",
                () -> cfg.zoomHideHand,
                () -> {
                    cfg.zoomHideHand = !cfg.zoomHideHand;
                    VideoHotReloadCoordinator.applyInstant("Hide Hand", null);
                });
    }

    private static String formatHudPosition(EngineConfig.FpsHudPosition pos) {
        if (pos == null) {
            return "Top Left";
        }
        return switch (pos) {
            case TOP_LEFT -> "Top Left";
            case TOP_CENTER -> "Top Center";
            case TOP_RIGHT -> "Top Right";
            case BOTTOM_LEFT -> "Bot Left";
            case BOTTOM_RIGHT -> "Bot Right";
        };
    }

    private static String formatZoomTransition(EngineConfig.ZoomTransition transition) {
        if (transition == null) {
            return "Smooth";
        }
        return switch (transition) {
            case OFF -> "OFF";
            case SMOOTH -> "Smooth";
            case LINEAR -> "Linear";
            case EASE_OUT -> "Ease Out";
        };
    }
}
