package com.aureum.gui;

import com.aureum.gui.recommendation.OptionRecommendation;
import com.x4yi.x4ui.api.client.gui.IGraphics;
import com.x4yi.x4ui.client.gui.utils.DefaultTheme;

import java.util.List;

public final class UiTheme extends DefaultTheme {
    public record TooltipContext(
            SmartTooltipLayout.Placement placement,
            OptionRecommendation.Level level
    ) {
    }

    @FunctionalInterface
    public interface TooltipContextProvider {
        TooltipContext resolve(int mouseX, int mouseY);
    }

    public static final UiTheme INSTANCE = new UiTheme();
    private SmartTooltipLayout.Placement activeTooltipPlacement = SmartTooltipLayout.Placement.AUTO;
    private OptionRecommendation.Level activeTooltipLevel = OptionRecommendation.Level.NONE;
    private TooltipContextProvider activeTooltipContextProvider = null;

    private UiTheme() {
    }

    public void setActiveTooltipPlacement(SmartTooltipLayout.Placement placement) {
        this.activeTooltipPlacement = placement != null ? placement : SmartTooltipLayout.Placement.AUTO;
    }

    public void setActiveTooltipContext(
            SmartTooltipLayout.Placement placement,
            OptionRecommendation.Level level
    ) {
        this.activeTooltipPlacement = placement != null ? placement : SmartTooltipLayout.Placement.AUTO;
        this.activeTooltipLevel = level != null ? level : OptionRecommendation.Level.NONE;
        this.activeTooltipContextProvider = null;
    }

    public void setActiveTooltipContextProvider(TooltipContextProvider provider) {
        this.activeTooltipContextProvider = provider;
    }

    public void resetTooltipContext() {
        this.activeTooltipPlacement = SmartTooltipLayout.Placement.AUTO;
        this.activeTooltipLevel = OptionRecommendation.Level.NONE;
        this.activeTooltipContextProvider = null;
    }

    @Override
    public void drawTooltip(IGraphics g, List<String> lines, int mouseX, int mouseY, int screenWidth, int screenHeight) {
        if (g == null || lines == null || lines.isEmpty()) {
            return;
        }
        int maxTextWidth = SmartTooltipLayout.computeMaxTextWidth(screenWidth);
        List<String> wrapped = SmartTooltipLayout.wrapLines(lines, g::getStringWidth, maxTextWidth);
        int lastParagraphStart = findLastParagraphStart(wrapped);
        if (lastParagraphStart < 0) {
            return;
        }

        SmartTooltipLayout.Placement placement = activeTooltipPlacement;
        OptionRecommendation.Level level = activeTooltipLevel;
        TooltipContextProvider provider = activeTooltipContextProvider;
        if (provider != null) {
            TooltipContext resolved = provider.resolve(mouseX, mouseY);
            if (resolved != null) {
                if (resolved.placement() != null) {
                    placement = resolved.placement();
                }
                if (resolved.level() != null) {
                    level = resolved.level();
                }
            }
        }

        int pad = getTooltipPadding();
        int gap = getTooltipGap();
        int fontH = Math.max(1, g.getFontHeight());
        int paragraphGap = Math.max(2, fontH / 2);

        int maxLineW = 0;
        int contentH = 0;
        for (int i = 0, n = wrapped.size(); i < n; i++) {
            String line = wrapped.get(i);
            if (line.isEmpty()) {
                contentH += paragraphGap;
            } else {
                int w = g.getStringWidth(line);
                if (w > maxLineW) {
                    maxLineW = w;
                }
                contentH += fontH;
                if (i + 1 < n && !wrapped.get(i + 1).isEmpty()) {
                    contentH += gap;
                }
            }
        }
        int boxW = maxLineW + pad * 2;
        int boxH = contentH + pad * 2;

        SmartTooltipLayout.Position pos = SmartTooltipLayout.computePosition(
                boxW, boxH, mouseX, mouseY, screenWidth, screenHeight, placement);

        g.drawBorder(pos.x(), pos.y(), boxW, boxH, 1, getTooltipBorderColor());
        g.drawRect(pos.x() + 1, pos.y() + 1, boxW - 2, boxH - 2, getTooltipBackgroundColor());

        int textY = pos.y() + pad;
        int suffixColor = resolveRecommendationColor(level);
        int suffixStartIndex = -1;
        if (suffixColor != 0) {
            if (lastParagraphStart > 0 || detectLocalizedRecommendationColor(wrapped.get(lastParagraphStart)) != 0) {
                suffixStartIndex = lastParagraphStart;
            }
        } else {
            int detected = detectLocalizedRecommendationColor(wrapped.get(lastParagraphStart));
            if (detected != 0) {
                suffixColor = detected;
                suffixStartIndex = lastParagraphStart;
            }
        }
        for (int i = 0, n = wrapped.size(); i < n; i++) {
            String line = wrapped.get(i);
            if (line.isEmpty()) {
                textY += paragraphGap;
                continue;
            }
            int color = (suffixColor != 0 && suffixStartIndex >= 0 && i >= suffixStartIndex)
                    ? suffixColor
                    : getTooltipTextColor();
            g.drawString(line, (float) (pos.x() + pad), (float) textY, color, true);
            textY += fontH;
            if (i + 1 < n && !wrapped.get(i + 1).isEmpty()) {
                textY += gap;
            }
        }
    }

    private static int findLastParagraphStart(List<String> wrapped) {
        int lastStart = -1;
        for (int i = 0, n = wrapped.size(); i < n; i++) {
            if (!wrapped.get(i).isEmpty() && (i == 0 || wrapped.get(i - 1).isEmpty())) {
                lastStart = i;
            }
        }
        return lastStart;
    }

    private int detectLocalizedRecommendationColor(String line) {
        if (line.startsWith(GuiI18n.tr("aureum.rec.optimal", "[Recommended]"))) {
            return getStatusPassColor();
        }
        if (line.startsWith(GuiI18n.tr("aureum.rec.tip", "[Hardware Tip]"))) {
            return getRecommendationTipColor();
        }
        if (line.startsWith(GuiI18n.tr("aureum.rec.warn", "[Warning]"))) {
            return getRecommendationWarnColor();
        }
        if (line.startsWith(GuiI18n.tr("aureum.rec.fallback", "[Fallback]"))) {
            return getRecommendationFallbackColor();
        }
        return 0;
    }

    private int resolveRecommendationColor(OptionRecommendation.Level level) {
        if (level == null) {
            return 0;
        }
        return switch (level) {
            case OPTIMAL -> getStatusPassColor();
            case TIP -> getRecommendationTipColor();
            case WARN -> getRecommendationWarnColor();
            case FALLBACK -> getRecommendationFallbackColor();
            case NONE -> 0;
        };
    }

    public int getIncompatibleCardBorderColor() {
        return 0xFF5A3434;
    }

    public int getBadgeAlphaMask() {
        return 0x26000000;
    }

    @Override
    public int getPrimaryColor() {
        return 0xFF8AA8C7;
    }

    @Override
    public int getSecondaryColor() {
        return 0xFF6B85A0;
    }

    @Override
    public int getBackgroundColor() {
        return 0xF2121316;
    }

    @Override
    public int getTextColor() {
        return 0xFFE4E6EB;
    }

    @Override
    public int getDisabledTextColor() {
        return 0xFF565B66;
    }

    @Override
    public int getButtonBackgroundColor() {
        return 0xFF20232A;
    }

    @Override
    public int getButtonHoverColor() {
        return 0xFF292D36;
    }

    @Override
    public int getButtonDisabledColor() {
        return 0xFF15171B;
    }

    @Override
    public int getButtonPrimaryColor() {
        return 0xFF2F3B4D;
    }

    @Override
    public int getButtonSecondaryColor() {
        return 0xFF23262E;
    }

    @Override
    public int getButtonSuccessColor() {
        return 0xFF25473D;
    }

    @Override
    public int getButtonDangerColor() {
        return 0xFF5A2B2E;
    }

    @Override
    public int getCardBackgroundColor() {
        return 0xFF181A1F;
    }

    @Override
    public int getCardBorderColor() {
        return 0xFF262930;
    }

    @Override
    public int getScrollbarTrackColor() {
        return 0xFF0E1014;
    }

    @Override
    public int getScrollbarThumbColor() {
        return 0xFF2D313B;
    }

    @Override
    public int getScrollbarThumbHoverColor() {
        return 0xFF5B82A6;
    }

    @Override
    public int getSliderTrackColor() {
        return 0xFF0E1014;
    }

    @Override
    public int getSliderFillColor() {
        return 0xFF5B82A6;
    }

    @Override
    public int getSliderHandleColor() {
        return 0xFFD4D8E0;
    }

    @Override
    public int getSliderHandleHoverColor() {
        return 0xFFF0F2F5;
    }

    @Override
    public int getTextInputBackgroundColor() {
        return 0xFF0E1014;
    }

    @Override
    public int getTextInputBorderColor() {
        return 0xFF262930;
    }

    @Override
    public int getTextInputFocusedBorderColor() {
        return 0xFF5B82A6;
    }

    @Override
    public int getTextInputTextColor() {
        return getTextColor();
    }

    @Override
    public boolean hasPanelTextShadow() {
        return false;
    }

    @Override
    public int getToggleOnColor() {
        return 0xFF4A7C9B;
    }

    @Override
    public int getToggleOffColor() {
        return 0xFF2A2D35;
    }

    public int getWindowBorderColor() {
        return 0xFF22252B;
    }

    public int getDividerColor() {
        return 0xFF202228;
    }

    public int getWindowBackdropDimColor() {
        return 0xB807080A;
    }

    public int getMutedTextColor() {
        return 0xFF8E95A2;
    }

    public int getRecommendationOptimalColor() {
        return 0xFF2E3744;
    }

    public int getRecommendationTipColor() {
        return 0xFF7B9EC2;
    }

    public int getRecommendationTipBorderColor() {
        return 0xFF34465A;
    }

    public int getRecommendationWarnColor() {
        return 0xFFC49A5A;
    }

    public int getRecommendationFallbackColor() {
        return 0xFFC46B70;
    }

    public int getStatusPassColor() {
        return 0xFF5FA88E;
    }

    public int getStatusWarnColor() {
        return 0xFFC49A5A;
    }

    public int getStatusFailColor() {
        return 0xFFC46B70;
    }

    @Override
    public int getTooltipBackgroundColor() {
        return 0xF40D0E11;
    }

    @Override
    public int getTooltipBorderColor() {
        return 0xFF2A2E38;
    }

    @Override
    public int getTooltipTextColor() {
        return 0xFFE4E6EB;
    }

    @Override
    public int getTooltipPadding() {
        return 6;
    }

    @Override
    public int getTooltipGap() {
        return 3;
    }
}
