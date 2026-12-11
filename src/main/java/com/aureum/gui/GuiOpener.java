package com.aureum.gui;

import com.aureum.AureumMod;
import com.aureum.compat.IncompatibleModRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraftforge.fml.common.Loader;

import java.util.List;

public final class GuiOpener {
    private GuiOpener() {
    }

    public static void registerTheme() {
        if (!Loader.isModLoaded("x4ui")) {
            return;
        }
        try {
            ScreenBridge.registerTheme();
        } catch (Throwable t) {
            AureumMod.LOGGER.warn("Failed to register Aureum UI theme", t);
        }
    }

    public static boolean tryOpenVideoSettings(Minecraft mc, GuiScreen parent) {
        if (!Loader.isModLoaded("x4ui")) {
            return false;
        }
        try {
            ScreenBridge.openVideoSettings(mc, parent);
            return true;
        } catch (Throwable t) {
            AureumMod.LOGGER.error("Failed to open Aureum video settings screen", t);
            return false;
        }
    }

    public static GuiScreen createCompatibilityScreen(
            GuiScreen parent,
            List<IncompatibleModRegistry.IncompatibleEntry> incompatible,
            List<IncompatibleModRegistry.IncompatibleEntry> replaced
    ) {
        try {
            if (!Loader.isModLoaded("x4ui")) {
                return null;
            }
            return ScreenBridge.createCompatibilityScreen(parent, incompatible, replaced);
        } catch (Throwable t) {
            AureumMod.LOGGER.error("Failed to create Aureum compatibility screen", t);
            return null;
        }
    }

    private static final class ScreenBridge {
        static void registerTheme() {
            com.x4yi.x4ui.client.gui.utils.ThemeRegistry.registerTheme("aureum:dark", UiTheme.INSTANCE);
        }

        static void openVideoSettings(Minecraft mc, GuiScreen parent) {
            com.x4yi.x4ui.client.gui.utils.GuiBuilder.open(new VideoSettingsScreen(parent));
        }

        static GuiScreen createCompatibilityScreen(
                GuiScreen parent,
                List<IncompatibleModRegistry.IncompatibleEntry> incompatible,
                List<IncompatibleModRegistry.IncompatibleEntry> replaced
        ) {
            return new CompatibilityScreen(parent, incompatible, replaced);
        }
    }
}
