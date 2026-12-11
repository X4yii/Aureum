package com.aureum.gui.settings;

public interface SettingsSectionProvider {
    SettingsCategory category();

    int order();

    void register(OptionRegistrar registrar, SettingsContext ctx);
}
