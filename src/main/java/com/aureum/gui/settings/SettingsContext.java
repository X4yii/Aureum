package com.aureum.gui.settings;

import com.aureum.config.EngineConfig;
import net.minecraft.client.settings.GameSettings;

public record SettingsContext(
        GameSettings gameSettings,
        EngineConfig config,
        Runnable onReopenScreen
) {
}
