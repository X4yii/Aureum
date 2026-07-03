package com.aureum.gui;

import com.x4yi.x4ui.client.gui.utils.DefaultTheme;

public final class AureumTheme extends DefaultTheme {
    public static final AureumTheme INSTANCE = new AureumTheme();

    private AureumTheme() {
    }

    @Override
    public int getPrimaryColor() {
        return 0xFFE5B842;
    }

    @Override
    public int getSecondaryColor() {
        return 0xFFC49628;
    }

    @Override
    public int getBackgroundColor() {
        return 0xF20D0F14;
    }

    @Override
    public int getTextColor() {
        return 0xFFF3F4F6;
    }

    @Override
    public int getDisabledTextColor() {
        return 0xFF6B7280;
    }

    @Override
    public int getButtonBackgroundColor() {
        return 0xFF1B202C;
    }

    @Override
    public int getButtonHoverColor() {
        return 0xFF283042;
    }

    @Override
    public int getButtonDisabledColor() {
        return 0xFF141720;
    }

    @Override
    public int getCardBackgroundColor() {
        return 0xFF151922;
    }

    @Override
    public int getCardBorderColor() {
        return 0xFF262C3A;
    }

    @Override
    public int getScrollbarTrackColor() {
        return 0xFF10131A;
    }

    @Override
    public int getScrollbarThumbColor() {
        return 0xFF394154;
    }

    @Override
    public int getScrollbarThumbHoverColor() {
        return 0xFFE5B842;
    }

    @Override
    public int getSliderTrackColor() {
        return 0xFF202532;
    }

    @Override
    public int getSliderFillColor() {
        return 0xFFE5B842;
    }

    @Override
    public int getSliderHandleColor() {
        return 0xFFF7E7B4;
    }

    @Override
    public int getSliderHandleHoverColor() {
        return 0xFFFFFFFF;
    }

    @Override
    public int getTextInputBackgroundColor() {
        return 0xFF0A0C10;
    }

    @Override
    public int getTextInputBorderColor() {
        return 0xFF262C3A;
    }

    @Override
    public int getTextInputFocusedBorderColor() {
        return 0xFFE5B842;
    }

    @Override
    public int getToggleOnColor() {
        return 0xFF34D399;
    }

    @Override
    public int getToggleOffColor() {
        return 0xFF333B4D;
    }

    @Override
    public int getTooltipBackgroundColor() {
        return 0xF50B0D12;
    }

    @Override
    public int getTooltipBorderColor() {
        return 0xFFE5B842;
    }
}
