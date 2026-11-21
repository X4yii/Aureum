package com.aureum.gui;

import com.aureum.AureumMod;
import com.aureum.engine.AureumWorldRenderer;
import net.minecraft.client.Minecraft;

public final class VideoHotReloadCoordinator {
    private VideoHotReloadCoordinator() {
    }

    public static String applyInstant(String statusMessage, Runnable action) {
        if (action != null) {
            action.run();
        }
        saveSettings();
        return statusMessage;
    }

    public static String applyRenderDistance(int chunks) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && mc.gameSettings != null) {
            mc.gameSettings.renderDistanceChunks = chunks;
            mc.gameSettings.saveOptions();
        }
        AureumWorldRenderer.getInstance().invalidateCulling();
        return "Applied Render Distance (" + chunks + " chunks) without clearing VRAM";
    }

    public static String applyShaderReload(String statusMessage) {
        AureumMod.saveConfigAndRefreshProfile();
        AureumWorldRenderer.getInstance().reloadShaders();
        return statusMessage;
    }

    public static String applyAmbientOcclusion(int aoLevel) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && mc.gameSettings != null) {
            mc.gameSettings.ambientOcclusion = aoLevel;
            mc.gameSettings.saveOptions();
        }
        AureumWorldRenderer renderer = AureumWorldRenderer.getInstance();
        if (renderer.isActive()) {
            renderer.onReloadRenderers();
        } else if (mc != null && mc.renderGlobal != null) {
            mc.renderGlobal.loadRenderers();
        }
        return "Updated Smooth Lighting";
    }

    public static String applyMipmapLevels(int levels) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && mc.gameSettings != null) {
            int prev = mc.gameSettings.mipmapLevels;
            mc.gameSettings.mipmapLevels = levels;
            mc.gameSettings.saveOptions();
            if (prev != levels) {
                mc.getTextureMapBlocks().setMipmapLevels(levels);
                mc.refreshResources();
            }
        }
        return "Applied Mipmap Levels (" + levels + ")";
    }

    public static String applyGuiScale(int scale, Runnable onRescale) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && mc.gameSettings != null) {
            mc.gameSettings.guiScale = scale;
            mc.gameSettings.saveOptions();
        }
        if (onRescale != null) {
            onRescale.run();
        }
        return "Applied GUI Scale";
    }

    public static String applyEngineRestart(String statusMessage) {
        AureumMod.saveConfigAndRefreshProfile();
        AureumWorldRenderer renderer = AureumWorldRenderer.getInstance();
        renderer.onReloadRenderers();
        if (!renderer.isActive()) {
            Minecraft mc = Minecraft.getMinecraft();
            if (mc != null && mc.renderGlobal != null && mc.world != null) {
                mc.renderGlobal.loadRenderers();
            }
        }
        return statusMessage;
    }

    public static void saveSettings() {
        AureumMod.saveConfigAndRefreshProfile();
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && mc.gameSettings != null) {
            mc.gameSettings.saveOptions();
        }
    }
}
