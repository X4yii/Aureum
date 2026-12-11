package com.aureum.gui.settings;

import com.aureum.gui.GuiI18n;

public enum SettingsCategory {
    GENERAL("aureum.gui.tab.general", "General", false),
    QUALITY("aureum.gui.tab.quality", "Quality", false),
    PERFORMANCE("aureum.gui.tab.performance", "Performance", false),
    EXTRAS("aureum.gui.tab.extras", "Extras", false),
    HARDWARE("aureum.gui.tab.hardware", "Hardware", false),
    INTERNALS("aureum.gui.tab.internals", "Internals", true);

    private final String langKey;
    private final String fallback;
    private final boolean hiddenByDefault;

    SettingsCategory(String langKey, String fallback, boolean hiddenByDefault) {
        this.langKey = langKey;
        this.fallback = fallback;
        this.hiddenByDefault = hiddenByDefault;
    }

    public String label() {
        return GuiI18n.tr(langKey, fallback);
    }

    public boolean isHiddenByDefault() {
        return hiddenByDefault;
    }
}
