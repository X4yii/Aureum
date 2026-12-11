package com.aureum.gui.components;

import com.x4yi.x4ui.api.client.gui.IGraphics;
import com.x4yi.x4ui.client.gui.component.GuiComponent;

public final class ClippedLabel extends GuiComponent {
    private String text;
    private int color;
    private Boolean shadow = null;
    private boolean rightAligned = false;

    public ClippedLabel(int width, int height, String text, int color) {
        super(0, 0, Math.max(0, width), Math.max(9, height));
        this.text = text != null ? text : "";
        this.color = color;
    }

    public void setText(String text) {
        this.text = text != null ? text : "";
    }

    public String getText() {
        return text;
    }

    public void setColor(int color) {
        this.color = color;
    }

    public ClippedLabel withShadow(boolean shadow) {
        this.shadow = shadow;
        return this;
    }

    public boolean isShadowEnabled() {
        return shadow != null ? shadow : getTheme().hasPanelTextShadow();
    }

    public ClippedLabel withRightAligned(boolean rightAligned) {
        this.rightAligned = rightAligned;
        return this;
    }

    @Override
    protected void renderSelf(IGraphics g, int mouseX, int mouseY, float partialTicks) {
        if (text.isEmpty() || width <= 0) {
            return;
        }
        String display = text;
        if (g.getStringWidth(display) > width) {
            int ellipsisW = g.getStringWidth("...");
            if (width > ellipsisW) {
                display = g.trimStringToWidth(display, width - ellipsisW) + "...";
            } else {
                display = g.trimStringToWidth(display, width);
            }
        }
        int absX = getAbsoluteX();
        int absY = getAbsoluteY();
        int textY = absY + Math.max(0, (height - g.getFontHeight()) / 2);
        boolean drawShadow = isShadowEnabled();
        if (rightAligned) {
            g.drawStringRightAligned(display, absX + width, textY, color, drawShadow);
        } else {
            g.drawString(display, absX, textY, color, drawShadow);
        }
    }
}
