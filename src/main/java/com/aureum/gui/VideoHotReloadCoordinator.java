package com.aureum.gui;

import com.aureum.AureumMod;
import com.aureum.config.EngineConfig;
import com.aureum.engine.WorldRenderer;
import com.aureum.engine.pipeline.SkyCapRenderer;
import com.aureum.features.ctm.CtmRegistry;
import com.aureum.features.entitymodels.cem.CemRegistry;
import com.aureum.features.entitymodels.random.RandomEntitiesManager;
import com.aureum.features.fpsreducer.FpsReducerController;
import com.aureum.features.leaves.FastLeavesBackdropManager;
import com.aureum.features.zoom.ZoomController;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.Display;

public final class VideoHotReloadCoordinator {
    private VideoHotReloadCoordinator() {
    }

    public static void applyInstant(String ignoredLabel, Runnable action) {
        if (action != null) {
            action.run();
        }
        saveSettings();
    }

    public static void applyVsync(boolean enabled) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && mc.gameSettings != null) {
            mc.gameSettings.enableVsync = enabled;
        }
        Display.setVSyncEnabled(enabled);
        saveSettings();
    }

    public static void applyRenderDistance(int chunks) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && mc.gameSettings != null) {
            mc.gameSettings.renderDistanceChunks = chunks;
            mc.gameSettings.saveOptions();
        }
        WorldRenderer.getInstance().invalidateCulling();
    }

    public static void applyShaderReload(String ignoredLabel) {
        AureumMod.saveConfigAndRefreshProfile();
        WorldRenderer.getInstance().reloadShaders();
    }

    public static void applyAmbientOcclusion(int aoLevel) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && mc.gameSettings != null) {
            mc.gameSettings.ambientOcclusion = aoLevel;
            mc.gameSettings.saveOptions();
        }
        reloadRenderers(false);
    }

    public static void applyMipmapLevels(int levels) {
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
    }

    public static void applyGuiScale(int scale, Runnable onRescale) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && mc.gameSettings != null) {
            mc.gameSettings.guiScale = scale;
            mc.gameSettings.saveOptions();
        }
        if (onRescale != null) {
            onRescale.run();
        }
    }

    public static void applyEngineRestart(String ignoredLabel) {
        AureumMod.saveConfigAndRefreshProfile();
        reloadRenderers(false);
    }

    public static void applyResourceReload(String ignoredLabel) {
        AureumMod.saveConfigAndRefreshProfile();
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null) {
            mc.refreshResources();
        } else {
            reloadRenderers(false);
        }
    }

    public static void recalculateHardwareDefaults() {
        AureumMod.recalculateHardwareConfig();
        reloadRenderers(true);
    }

    public static void resetInternals() {
        EngineConfig cfg = AureumMod.getConfig();
        cfg.resetInternalsToDefaults();
        WorldRenderer.getInstance().invalidateCulling();
        AureumMod.saveConfigAndRefreshProfile();
    }

    public static void resetDefaults() {
        EngineConfig cfg = AureumMod.getConfig();
        cfg.resetToDefaults();
        cfg.hardwareInitialized = true;
        ZoomController.getInstance().resetScrollToBase();
        FpsReducerController.getInstance().onConfigChanged();
        FastLeavesBackdropManager.getInstance().reapplyToAtlas();
        SkyCapRenderer.getInstance().destroy();
        CemRegistry.getInstance().reapplyAll();
        RandomEntitiesManager.getInstance().clearWorldCache();
        WorldRenderer.getInstance().reloadShaders();
        if (CtmRegistry.getInstance().needsResourceReloadToEnable()) {
            applyResourceReload("Reset Defaults");
        } else {
            AureumMod.saveConfigAndRefreshProfile();
            reloadRenderers(false);
        }
    }

    public static void reloadRenderers(boolean resetCircuitBreaker) {
        WorldRenderer renderer = WorldRenderer.getInstance();
        Minecraft mc = Minecraft.getMinecraft();
        if (resetCircuitBreaker && (renderer.isActive() || renderer.isCircuitBreakerTripped())) {
            renderer.resetCircuitBreakerAndReload();
            return;
        }
        if (mc != null && mc.renderGlobal != null && mc.world != null) {
            mc.renderGlobal.loadRenderers();
        } else {
            renderer.onReloadRenderers();
        }
    }

    public static void saveSettings() {
        AureumMod.saveConfigAndRefreshProfile();
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && mc.gameSettings != null) {
            mc.gameSettings.saveOptions();
        }
    }
}
