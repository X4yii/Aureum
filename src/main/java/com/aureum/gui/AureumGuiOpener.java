package com.aureum.gui;

import com.aureum.AureumMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraftforge.fml.common.Loader;

public final class AureumGuiOpener {
    private AureumGuiOpener() {
    }

    public static boolean tryOpenVideoSettings(Minecraft mc, GuiScreen parent) {
        if (!Loader.isModLoaded("x4ui")) {
            return false;
        }
        try {
            ScreenBridge.open(mc, parent);
            return true;
        } catch (Throwable t) {
            AureumMod.LOGGER.error("Failed to open Aureum video settings screen", t);
            return false;
        }
    }

    private static final class ScreenBridge {
        static void open(Minecraft mc, GuiScreen parent) {
            mc.displayGuiScreen(new AureumVideoSettingsScreen(parent));
        }
    }
}
