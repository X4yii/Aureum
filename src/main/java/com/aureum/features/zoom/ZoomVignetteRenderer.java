package com.aureum.features.zoom;

import com.aureum.AureumMod;
import com.aureum.config.EngineConfig;
import com.x4yi.x4ui.api.client.gui.IGraphics;
import com.x4yi.x4ui.impl.client.gui.GLGraphics;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

public final class ZoomVignetteRenderer {
    static final float EDGE_FRACTION = 0.28f;
    static final float MIN_ALPHA = 0.004f;

    @SubscribeEvent
    public void onRenderOverlayPre(RenderGameOverlayEvent.Pre event) {
        if (event.getType() != RenderGameOverlayEvent.ElementType.ALL) {
            return;
        }
        EngineConfig cfg = AureumMod.getConfig();
        if (!cfg.enableZoom || !cfg.zoomVignette) {
            return;
        }
        float alpha = ZoomMath.computeVignetteAlpha(ZoomController.getInstance().getEasedProgress(), true);
        if (alpha <= MIN_ALPHA) {
            return;
        }
        ScaledResolution sr = event.getResolution();
        if (sr == null) {
            return;
        }
        GLGraphics.INSTANCE.reset();
        renderVignette(GLGraphics.INSTANCE, sr.getScaledWidth(), sr.getScaledHeight(), alpha);
    }

    public static void renderVignette(IGraphics g, int width, int height, float alpha) {
        if (g == null || width <= 0 || height <= 0 || !Float.isFinite(alpha) || alpha <= MIN_ALPHA) {
            return;
        }
        int alphaByte = Math.max(0, Math.min(255, Math.round(alpha * 255.0f)));
        if (alphaByte == 0) {
            return;
        }
        int edgeColor = alphaByte << 24;
        int clearColor = 0x00000000;

        int leftW = Math.min(Math.round(width * EDGE_FRACTION), width / 2);
        int rightW = leftW;
        int centerW = width - leftW - rightW;
        int topH = Math.min(Math.round(height * EDGE_FRACTION), height / 2);
        int bottomH = topH;
        int centerH = height - topH - bottomH;
        int rightX = leftW + centerW;
        int bottomY = topH + centerH;

        g.save();
        try {
            if (centerW > 0 && topH > 0) {
                g.drawGradient(leftW, 0, centerW, topH, edgeColor, clearColor);
            }
            if (centerW > 0 && bottomH > 0) {
                g.drawGradient(leftW, bottomY, centerW, bottomH, clearColor, edgeColor);
            }
            if (leftW > 0 && centerH > 0) {
                g.drawGradientHorizontal(0, topH, leftW, centerH, edgeColor, clearColor);
            }
            if (rightW > 0 && centerH > 0) {
                g.drawGradientHorizontal(rightX, topH, rightW, centerH, clearColor, edgeColor);
            }
            if (leftW > 0 && topH > 0) {
                g.drawGradient4Corners(0, 0, leftW, topH, edgeColor, edgeColor, edgeColor, clearColor);
            }
            if (rightW > 0 && topH > 0) {
                g.drawGradient4Corners(rightX, 0, rightW, topH, edgeColor, edgeColor, clearColor, edgeColor);
            }
            if (leftW > 0 && bottomH > 0) {
                g.drawGradient4Corners(0, bottomY, leftW, bottomH, edgeColor, clearColor, edgeColor, edgeColor);
            }
            if (rightW > 0 && bottomH > 0) {
                g.drawGradient4Corners(rightX, bottomY, rightW, bottomH, clearColor, edgeColor, edgeColor, edgeColor);
            }
        } finally {
            g.resetColor();
            g.restore();
        }
    }
}
