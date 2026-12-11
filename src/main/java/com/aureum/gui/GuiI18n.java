package com.aureum.gui;

import net.minecraft.client.resources.I18n;

import java.util.Locale;

public final class GuiI18n {
    private GuiI18n() {
    }

    public static String tr(String key, String fallback, Object... args) {
        try {
            if (I18n.hasKey(key)) {
                String formatted = I18n.format(key, args);
                if (formatted != null && !formatted.equals(key)) {
                    return formatted;
                }
            }
        } catch (Throwable ignored) {
        }
        if (args == null || args.length == 0) {
            return fallback;
        }
        try {
            return String.format(Locale.ROOT, fallback, args);
        } catch (Throwable ignored) {
            return fallback;
        }
    }
}
