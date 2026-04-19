package com.aureum.core;

import com.aureum.AureumMod;
import com.aureum.config.AureumConfig;
import org.lwjgl.opengl.Display;

public final class DynamicFpsController {
    private static boolean lastFocused = true;
    private static boolean lastVisible = true;

    private DynamicFpsController() {
    }

    public static int applyLimit(int vanillaLimit) {
        AureumConfig cfg = AureumMod.getConfig();
        if (cfg == null || !cfg.enableDynamicFps) {
            lastFocused = true;
            lastVisible = true;
            return vanillaLimit;
        }
        boolean focused;
        boolean visible;
        try {
            focused = Display.isActive();
            visible = Display.isVisible();
        } catch (Throwable ignored) {
            return vanillaLimit;
        }
        lastFocused = focused;
        lastVisible = visible;
        return resolveTargetFps(
                cfg.enableDynamicFps,
                focused,
                visible,
                cfg.unfocusedMaxFps,
                cfg.minimizedMaxFps,
                vanillaLimit
        );
    }

    public static int resolveTargetFps(
            boolean enabled,
            boolean focused,
            boolean visible,
            int unfocusedMaxFps,
            int minimizedMaxFps,
            int vanillaLimit
    ) {
        if (!enabled) {
            return vanillaLimit;
        }
        if (!visible && minimizedMaxFps > 0) {
            return vanillaLimit > 0 ? Math.min(vanillaLimit, minimizedMaxFps) : minimizedMaxFps;
        }
        if (!focused && unfocusedMaxFps > 0) {
            return vanillaLimit > 0 ? Math.min(vanillaLimit, unfocusedMaxFps) : unfocusedMaxFps;
        }
        return vanillaLimit;
    }

    public static boolean shouldPauseAnimations() {
        AureumConfig cfg = AureumMod.getConfig();
        if (cfg == null || !cfg.enableDynamicFps || !cfg.pauseAnimationsWhenUnfocused) {
            return false;
        }
        return !lastFocused || !lastVisible;
    }

    public static boolean isWindowFocused() {
        return lastFocused && lastVisible;
    }
}
