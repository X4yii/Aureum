package com.aureum.gui;

import com.aureum.AureumMod;
import com.aureum.config.EngineConfig;
import com.aureum.core.FrameTimeTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.util.Locale;

public final class FpsHud {
    private static final int BG_COLOR = 0xAA141820;
    private static final int BORDER_COLOR = 0x66303A4A;
    private static final int TEXT_PRIMARY = 0xFFD4DAE4;
    private static final int TEXT_MUTED = 0xFF8C96A6;

    private long lastTextRefreshNs = 0L;
    private EngineConfig.FpsDisplayMode lastMode = null;
    private String cachedText = "";

    @SubscribeEvent
    public void onRenderOverlay(RenderGameOverlayEvent.Post event) {
        if (event.getType() != RenderGameOverlayEvent.ElementType.ALL) {
            return;
        }

        Minecraft mc = Minecraft.getMinecraft();
        EngineConfig cfg = AureumMod.getConfig();
        if (mc == null || mc.fontRenderer == null || mc.gameSettings.showDebugInfo
                || cfg.fpsDisplayMode == EngineConfig.FpsDisplayMode.OFF) {
            return;
        }

        long now = System.nanoTime();
        if (cfg.fpsDisplayMode != lastMode || now - lastTextRefreshNs >= 150_000_000L || cachedText.isEmpty()) {
            lastMode = cfg.fpsDisplayMode;
            lastTextRefreshNs = now;
            cachedText = buildDisplayText(cfg.fpsDisplayMode);
        }
        if (cachedText.isEmpty()) {
            return;
        }

        FontRenderer fr = mc.fontRenderer;
        int padX = 6;
        int padY = 4;
        int textW = fr.getStringWidth(cachedText);
        int textH = fr.FONT_HEIGHT;
        int boxW = textW + padX * 2;
        int boxH = textH + padY * 2;
        int x = 6;
        int y = 6;

        Gui.drawRect(x, y, x + boxW, y + boxH, BG_COLOR);
        Gui.drawRect(x, y, x + boxW, y + 1, BORDER_COLOR);
        Gui.drawRect(x, y + boxH - 1, x + boxW, y + boxH, BORDER_COLOR);
        Gui.drawRect(x, y + 1, x + 1, y + boxH - 1, BORDER_COLOR);
        Gui.drawRect(x + boxW - 1, y + 1, x + boxW, y + boxH - 1, BORDER_COLOR);

        String fpsLead = extractAdvancedLeadText(cfg.fpsDisplayMode, cachedText);
        if (fpsLead != null) {
            fr.drawString(fpsLead, x + padX, y + padY, TEXT_PRIMARY);
            String tail = cachedText.substring(fpsLead.length());
            if (!tail.isEmpty()) {
                fr.drawString(tail, x + padX + fr.getStringWidth(fpsLead), y + padY, TEXT_MUTED);
            }
        } else {
            fr.drawString(cachedText, x + padX, y + padY, TEXT_PRIMARY);
        }
        GlStateManager.color(1.0f, 1.0f, 1.0f, 1.0f);
    }

    public static String extractAdvancedLeadText(EngineConfig.FpsDisplayMode mode, String text) {
        if (mode != EngineConfig.FpsDisplayMode.ADVANCED || text == null) {
            return null;
        }
        int sep = text.indexOf(" |");
        return sep > 0 ? text.substring(0, sep) : null;
    }

    public static String buildDisplayText(EngineConfig.FpsDisplayMode mode) {
        if (mode == null || mode == EngineConfig.FpsDisplayMode.OFF) {
            return "";
        }
        FrameTimeTracker tracker = FrameTimeTracker.getInstance();
        if (!tracker.hasSamples()) {
            return "";
        }
        if (mode == EngineConfig.FpsDisplayMode.SIMPLE) {
            return tracker.getAvgFps() + " FPS";
        }
        return String.format(Locale.ROOT, "%d FPS | 1%% %d | %.1f ms (P95 %.1f)",
                tracker.getAvgFps(), tracker.getFps1Low(), tracker.getAvgMs(), tracker.getP95Ms());
    }
}
