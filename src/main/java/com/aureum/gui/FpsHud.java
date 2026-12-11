package com.aureum.gui;

import com.aureum.AureumMod;
import com.aureum.config.EngineConfig;
import com.aureum.core.FrameTimeTracker;
import com.aureum.features.fpsreducer.FpsReducerController;
import com.x4yi.x4ui.api.client.gui.IGraphics;
import com.x4yi.x4ui.impl.client.gui.GLGraphics;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.DisplayMode;

import java.util.Locale;

public final class FpsHud {
    public static final int UNLIMITED_FPS_CAP = 260;
    private static final int FALLBACK_REFRESH_HZ = 60;
    private static final int BG_BASE_RGB = UiTheme.INSTANCE.getBackgroundColor() & 0xFFFFFF;
    private static final int BORDER_BASE_RGB = UiTheme.INSTANCE.getCardBorderColor() & 0xFFFFFF;
    private static final int TEXT_PRIMARY = UiTheme.INSTANCE.getTextColor();
    private static final int TEXT_MUTED = UiTheme.INSTANCE.getMutedTextColor();
    private static final int COLOR_GOOD = UiTheme.INSTANCE.getStatusPassColor();
    private static final int COLOR_WARN = UiTheme.INSTANCE.getStatusWarnColor();
    private static final int COLOR_BAD = UiTheme.INSTANCE.getStatusFailColor();
    private static final double RATIO_GOOD = 0.90;
    private static final double RATIO_WARN = 0.70;
    private static final double RATIO_BAD = 0.45;

    private long lastTextRefreshNs = 0L;
    private long lastHzRefreshNs = 0L;
    private int cachedMonitorHz = FALLBACK_REFRESH_HZ;
    private int lastTrackerGeneration = -1;
    private EngineConfig.FpsDisplayMode lastMode = null;
    private boolean lastShowMemory = false;
    private String cachedText = "";

    public record AnchorPos(int x, int y) {
    }

    @SubscribeEvent
    public void onRenderOverlay(RenderGameOverlayEvent.Post event) {
        if (event.getType() != RenderGameOverlayEvent.ElementType.ALL) {
            return;
        }

        Minecraft mc = Minecraft.getMinecraft();
        EngineConfig cfg = AureumMod.getConfig();
        if (mc == null || mc.fontRenderer == null || mc.gameSettings == null
                || cfg.fpsDisplayMode == EngineConfig.FpsDisplayMode.OFF) {
            return;
        }
        if (cfg.fpsHudHideInF3 && mc.gameSettings.showDebugInfo) {
            return;
        }

        long now = System.nanoTime();
        FrameTimeTracker tracker = FrameTimeTracker.getInstance();
        int trackerGeneration = tracker.getGeneration();
        boolean generationUpdated = trackerGeneration != lastTrackerGeneration && tracker.hasSamples();
        if (cfg.fpsDisplayMode != lastMode
                || cfg.fpsHudShowMemory != lastShowMemory
                || generationUpdated
                || now - lastTextRefreshNs >= 150_000_000L
                || cachedText.isEmpty()) {
            lastMode = cfg.fpsDisplayMode;
            lastShowMemory = cfg.fpsHudShowMemory;
            lastTrackerGeneration = trackerGeneration;
            lastTextRefreshNs = now;
            cachedText = buildDisplayText(cfg.fpsDisplayMode, cfg.fpsHudShowMemory);
        }
        if (cachedText.isEmpty()) {
            return;
        }
        if (now - lastHzRefreshNs >= 2_000_000_000L) {
            lastHzRefreshNs = now;
            cachedMonitorHz = queryMonitorRefreshHz();
        }

        EngineConfig.FpsHudStyle style = cfg.fpsHudStyle != null ? cfg.fpsHudStyle : EngineConfig.FpsHudStyle.BOX;
        EngineConfig.FpsHudPosition pos = cfg.fpsHudPosition != null ? cfg.fpsHudPosition : EngineConfig.FpsHudPosition.TOP_LEFT;
        EngineConfig.FpsHudColorMode colorMode = cfg.fpsHudColorMode != null ? cfg.fpsHudColorMode : EngineConfig.FpsHudColorMode.NEUTRAL;
        float scale = sanitizeScale(cfg.fpsHudScale);

        GLGraphics.INSTANCE.reset();
        IGraphics g = GLGraphics.INSTANCE;
        int padX = resolvePadX(style);
        int padY = resolvePadY(style);
        int textW = g.getStringWidth(cachedText);
        int textH = g.getFontHeight();
        int boxW = textW + padX * 2;
        int boxH = textH + padY * 2;

        ScaledResolution sr = event.getResolution() != null ? event.getResolution() : new ScaledResolution(mc);
        int scaledW = Math.round(boxW * scale);
        int scaledH = Math.round(boxH * scale);
        AnchorPos anchor = computeAnchorPosition(
                pos,
                sr.getScaledWidth(),
                sr.getScaledHeight(),
                scaledW,
                scaledH,
                cfg.fpsHudOffsetX,
                cfg.fpsHudOffsetY
        );

        int vanillaLimit = mc.gameSettings.limitFramerate;
        int reducerCap = FpsReducerController.getInstance().getActiveCap(vanillaLimit >= UNLIMITED_FPS_CAP ? 0 : vanillaLimit);
        int targetFps = resolveReferenceTargetFps(
                mc.gameSettings.enableVsync,
                vanillaLimit,
                cachedMonitorHz,
                reducerCap
        );
        int leadColor = resolveFpsColor(colorMode, tracker.getAvgFps(), targetFps);

        g.save();
        try {
            g.translate(anchor.x(), anchor.y());
            g.scale(scale, scale);

            if (style != EngineConfig.FpsHudStyle.TRANSPARENT) {
                int bgColor = applyOpacity(BG_BASE_RGB, cfg.fpsHudOpacity);
                int borderColor = applyOpacity(BORDER_BASE_RGB, cfg.fpsHudOpacity * 0.65f);
                if ((bgColor >>> 24) > 0) {
                    g.drawRect(0, 0, boxW, boxH, bgColor);
                }
                if ((borderColor >>> 24) > 0) {
                    g.drawBorder(0, 0, boxW, boxH, 1, borderColor);
                }
            }

            boolean shadow = style == EngineConfig.FpsHudStyle.TRANSPARENT;
            String lead = extractLeadText(cachedText);
            if (lead != null) {
                g.drawString(lead, padX, padY, leadColor, shadow);
                String tail = cachedText.substring(lead.length());
                if (!tail.isEmpty()) {
                    g.drawString(tail, padX + g.getStringWidth(lead), padY, TEXT_MUTED, shadow);
                }
            } else {
                g.drawString(cachedText, padX, padY, leadColor, shadow);
            }
        } finally {
            g.restore();
            g.resetColor();
        }
    }

    private static int resolvePadX(EngineConfig.FpsHudStyle style) {
        return switch (style) {
            case BOX -> 6;
            case COMPACT -> 3;
            case TRANSPARENT -> 1;
        };
    }

    private static int resolvePadY(EngineConfig.FpsHudStyle style) {
        return switch (style) {
            case BOX -> 4;
            case COMPACT -> 2;
            case TRANSPARENT -> 1;
        };
    }

    private static int queryMonitorRefreshHz() {
        try {
            DisplayMode current = Display.getDisplayMode();
            if (current != null && current.getFrequency() > 0) {
                return current.getFrequency();
            }
            DisplayMode desktop = Display.getDesktopDisplayMode();
            if (desktop != null && desktop.getFrequency() > 0) {
                return desktop.getFrequency();
            }
        } catch (Throwable ignored) {
        }
        return FALLBACK_REFRESH_HZ;
    }

    public static float sanitizeScale(float scale) {
        if (!Float.isFinite(scale)) {
            return 1.0f;
        }
        return Math.max(EngineConfig.MIN_FPS_HUD_SCALE, Math.min(EngineConfig.MAX_FPS_HUD_SCALE, scale));
    }

    public static AnchorPos computeAnchorPosition(
            EngineConfig.FpsHudPosition position,
            int screenW,
            int screenH,
            int scaledBoxW,
            int scaledBoxH,
            int offsetX,
            int offsetY
    ) {
        EngineConfig.FpsHudPosition pos = position != null ? position : EngineConfig.FpsHudPosition.TOP_LEFT;
        int safeW = Math.max(1, screenW);
        int safeH = Math.max(1, screenH);
        int boxW = Math.max(0, scaledBoxW);
        int boxH = Math.max(0, scaledBoxH);
        int ox = Math.max(0, offsetX);
        int oy = Math.max(0, offsetY);

        int x = switch (pos) {
            case TOP_LEFT, BOTTOM_LEFT -> ox;
            case TOP_CENTER -> (safeW - boxW) / 2;
            case TOP_RIGHT, BOTTOM_RIGHT -> safeW - boxW - ox;
        };
        int y = switch (pos) {
            case TOP_LEFT, TOP_CENTER, TOP_RIGHT -> oy;
            case BOTTOM_LEFT, BOTTOM_RIGHT -> safeH - boxH - oy;
        };

        int maxX = Math.max(0, safeW - boxW);
        int maxY = Math.max(0, safeH - boxH);
        return new AnchorPos(Math.max(0, Math.min(maxX, x)), Math.max(0, Math.min(maxY, y)));
    }

    public static int resolveReferenceTargetFps(
            boolean vsyncEnabled,
            int limitFramerate,
            int monitorRefreshHz,
            int activeReducerCap
    ) {
        int safeHz = monitorRefreshHz > 0 ? monitorRefreshHz : FALLBACK_REFRESH_HZ;
        boolean hasManualCap = limitFramerate > 0 && limitFramerate < UNLIMITED_FPS_CAP;
        int target;
        if (vsyncEnabled) {
            target = hasManualCap ? Math.min(safeHz, limitFramerate) : safeHz;
        } else {
            target = hasManualCap ? limitFramerate : safeHz;
        }
        if (activeReducerCap > 0 && activeReducerCap < target) {
            target = activeReducerCap;
        }
        return Math.max(1, target);
    }

    public static int resolveFpsColor(EngineConfig.FpsHudColorMode mode, int fps, int targetFps) {
        if (mode == EngineConfig.FpsHudColorMode.ACCENT) {
            return UiTheme.INSTANCE.getPrimaryColor();
        }
        if (mode == EngineConfig.FpsHudColorMode.DYNAMIC) {
            return resolveDynamicColor(fps, targetFps);
        }
        return TEXT_PRIMARY;
    }

    public static int resolveDynamicColor(int fps, int targetFps) {
        int safeTarget = Math.max(1, targetFps);
        int safeFps = Math.max(0, fps);
        double ratio = (double) safeFps / (double) safeTarget;
        if (ratio >= RATIO_GOOD) {
            return COLOR_GOOD;
        }
        if (ratio <= RATIO_BAD) {
            return COLOR_BAD;
        }
        if (ratio >= RATIO_WARN) {
            double t = (ratio - RATIO_WARN) / (RATIO_GOOD - RATIO_WARN);
            return lerpRgb(COLOR_WARN, COLOR_GOOD, t);
        }
        double t = (ratio - RATIO_BAD) / (RATIO_WARN - RATIO_BAD);
        return lerpRgb(COLOR_BAD, COLOR_WARN, t);
    }

    private static int lerpRgb(int c0, int c1, double t) {
        double clamped = Math.max(0.0, Math.min(1.0, t));
        int r0 = (c0 >> 16) & 0xFF;
        int g0 = (c0 >> 8) & 0xFF;
        int b0 = c0 & 0xFF;
        int r1 = (c1 >> 16) & 0xFF;
        int g1 = (c1 >> 8) & 0xFF;
        int b1 = c1 & 0xFF;
        int r = (int) Math.round(r0 + (r1 - r0) * clamped);
        int g = (int) Math.round(g0 + (g1 - g0) * clamped);
        int b = (int) Math.round(b0 + (b1 - b0) * clamped);
        return 0xFF000000 | ((r & 0xFF) << 16) | ((g & 0xFF) << 8) | (b & 0xFF);
    }

    public static int applyOpacity(int baseRgb, float opacity) {
        float clamped = Float.isFinite(opacity) ? Math.max(0.0f, Math.min(1.0f, opacity)) : 0.70f;
        int alpha = Math.round(clamped * 255.0f) & 0xFF;
        return (alpha << 24) | (baseRgb & 0xFFFFFF);
    }

    public static String extractLeadText(String text) {
        if (text == null) {
            return null;
        }
        int sep = text.indexOf(" |");
        return sep > 0 ? text.substring(0, sep) : null;
    }

    public static String buildDisplayText(EngineConfig.FpsDisplayMode mode, boolean showMemory) {
        if (mode == null || mode == EngineConfig.FpsDisplayMode.OFF) {
            return "";
        }
        FrameTimeTracker tracker = FrameTimeTracker.getInstance();
        if (!tracker.hasSamples()) {
            return "";
        }
        String base = switch (mode) {
            case SIMPLE -> tracker.getAvgFps() + " FPS";
            case EXTENDED -> String.format(Locale.ROOT, "%d FPS | 1%% %d",
                    tracker.getAvgFps(), tracker.getFps1Low());
            case ADVANCED -> String.format(Locale.ROOT, "%d FPS | 1%% %d | %.1f ms (P95 %.1f)",
                    tracker.getAvgFps(), tracker.getFps1Low(), tracker.getAvgMs(), tracker.getP95Ms());
            default -> "";
        };
        if (base.isEmpty() || !showMemory) {
            return base;
        }
        return base + " | " + computeHeapUsagePercent() + "% RAM";
    }

    public static int computeHeapUsagePercent() {
        Runtime rt = Runtime.getRuntime();
        long max = rt.maxMemory();
        if (max <= 0L) {
            return 0;
        }
        long used = Math.max(0L, rt.totalMemory() - rt.freeMemory());
        return (int) Math.max(0L, Math.min(100L, (used * 100L) / max));
    }
}
