package com.aureum.features.water;

import com.aureum.compat.ecosystem.AquaAcrobaticsCompatBridge;
import com.aureum.config.EngineConfig;
import net.minecraft.init.Blocks;

public final class WaterClarityController {
    public static final int MODERN_WATER_LIGHT_OPACITY = 1;
    public static final int MODERN_WATER_SURFACE_ALPHA = 0x88;
    private static final int FALLBACK_VANILLA_WATER_OPACITY = 3;

    private static volatile boolean originalOpacityCaptured = false;
    private static volatile int originalWaterOpacity = FALLBACK_VANILLA_WATER_OPACITY;
    private static volatile int originalFlowingWaterOpacity = FALLBACK_VANILLA_WATER_OPACITY;
    private static volatile boolean appliedModernOpacity = false;

    private WaterClarityController() {
    }

    public static boolean isDeferredToAquaAcrobatics() {
        return AquaAcrobaticsCompatBridge.isPresent();
    }

    public static boolean isEffectiveEnabled(EngineConfig cfg) {
        return cfg != null && cfg.enableClearWater && !isDeferredToAquaAcrobatics();
    }

    public static void applyLightOpacity(EngineConfig cfg) {
        if (isDeferredToAquaAcrobatics()) {
            return;
        }
        boolean enable = cfg != null && cfg.enableClearWater;
        try {
            if (Blocks.WATER == null || Blocks.FLOWING_WATER == null) {
                return;
            }
            if (!originalOpacityCaptured) {
                originalWaterOpacity = Math.max(0, Math.min(255, Blocks.WATER.getDefaultState().getLightOpacity()));
                originalFlowingWaterOpacity = Math.max(0, Math.min(255, Blocks.FLOWING_WATER.getDefaultState().getLightOpacity()));
                originalOpacityCaptured = true;
            }
            if (enable) {
                Blocks.WATER.setLightOpacity(MODERN_WATER_LIGHT_OPACITY);
                Blocks.FLOWING_WATER.setLightOpacity(MODERN_WATER_LIGHT_OPACITY);
                appliedModernOpacity = true;
            } else if (appliedModernOpacity) {
                Blocks.WATER.setLightOpacity(originalWaterOpacity);
                Blocks.FLOWING_WATER.setLightOpacity(originalFlowingWaterOpacity);
                appliedModernOpacity = false;
            }
        } catch (Throwable ignored) {
        }
    }

    public static int resolveWaterSurfaceAlpha(int baseAlpha, boolean isVanillaWater, boolean clearWaterEnabled) {
        int clamped = Math.max(0, Math.min(255, baseAlpha));
        if (!isVanillaWater || !clearWaterEnabled || isDeferredToAquaAcrobatics()) {
            return clamped;
        }
        return (clamped * MODERN_WATER_SURFACE_ALPHA + 127) / 255;
    }

    public static boolean isModernOpacityApplied() {
        return appliedModernOpacity;
    }
}
