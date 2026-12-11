package com.aureum.gui.recommendation;

import com.aureum.config.EngineConfig;
import com.aureum.config.HardwareDetector;

public final class VisualRecommendationRules {
    private VisualRecommendationRules() {
    }

    public static OptionRecommendation evaluateDynamicLightMode(
            EngineConfig.DynamicLightMode mode,
            HardwareDetector.HardwareReport hw
    ) {
        if (hw == null) {
            return OptionRecommendation.NONE;
        }
        EngineConfig.DynamicLightMode current = mode != null ? mode : EngineConfig.DynamicLightMode.OFF;
        if (!hw.supportsComputeShader() && current != EngineConfig.DynamicLightMode.OFF) {
            return OptionRecommendation.tip(
                    "OFF",
                    "Compute shaders are unavailable; dynamic lights run in analytical fallback mode.");
        }
        if (hw.isLikelyIntegratedGpu() || hw.logicalCores() <= 4) {
            if (current == EngineConfig.DynamicLightMode.REALTIME) {
                return OptionRecommendation.warn(
                        "OFF / FAST",
                        "REALTIME 3D light propagation every frame can reduce FPS on " + hw.gpuClass().label() + ".");
            }
            if (current == EngineConfig.DynamicLightMode.FAST) {
                return OptionRecommendation.tip(
                        "OFF",
                        "FAST mode is lightweight (10Hz), but OFF gives maximum FPS on integrated GPUs.");
            }
            return OptionRecommendation.optimal("Best performance on " + hw.gpuClass().label() + ".");
        }
        if (hw.isHighEndDiscreteGpu()) {
            return OptionRecommendation.optimal("Your discrete GPU handles dynamic light propagation comfortably.");
        }
        if (current == EngineConfig.DynamicLightMode.REALTIME) {
            return OptionRecommendation.tip(
                    "FAST",
                    "FAST (10Hz) looks smooth while saving GPU compute time compared to REALTIME.");
        }
        return OptionRecommendation.optimal("Well balanced for your GPU.");
    }

    public static OptionRecommendation evaluateMaxDynamicLights(
            int maxLights,
            EngineConfig.DynamicLightMode mode,
            HardwareDetector.HardwareReport hw
    ) {
        if (hw == null || mode == EngineConfig.DynamicLightMode.OFF) {
            return OptionRecommendation.NONE;
        }
        if (hw.isLikelyIntegratedGpu() && maxLights > 24) {
            return OptionRecommendation.warn(
                    "<= 16",
                    "High dynamic light counts increase vertex/volume shader cost on integrated GPUs.");
        }
        if (!hw.isHighEndDiscreteGpu() && maxLights > 48) {
            return OptionRecommendation.tip(
                    "<= 32",
                    "32 active lights is usually sufficient with lower GPU overhead.");
        }
        return OptionRecommendation.NONE;
    }

    public static OptionRecommendation evaluateFancyGraphics(
            boolean fancy,
            HardwareDetector.HardwareReport hw
    ) {
        if (hw == null) {
            return OptionRecommendation.NONE;
        }
        if (fancy && hw.isLikelyIntegratedGpu()) {
            return OptionRecommendation.tip(
                    "OFF (Fast)",
                    "Fast leaves reduce alpha-cutout overdraw in forests on integrated GPUs.");
        }
        return OptionRecommendation.NONE;
    }

    public static OptionRecommendation evaluateSmoothLighting(
            int aoLevel,
            HardwareDetector.HardwareReport hw
    ) {
        if (hw == null) {
            return OptionRecommendation.NONE;
        }
        if (aoLevel >= 2 && hw.tier() == com.aureum.config.hardware.HardwareTier.LOW_END) {
            return OptionRecommendation.tip(
                    "Minimum / OFF",
                    "Reducing Smooth Lighting lowers chunk meshing time on low-end CPUs.");
        }
        return OptionRecommendation.NONE;
    }

    public static OptionRecommendation evaluateMipmapLevels(
            int mipmapLevels,
            HardwareDetector.HardwareReport hw
    ) {
        if (hw == null) {
            return OptionRecommendation.NONE;
        }
        if (mipmapLevels >= 3 && hw.tier() == com.aureum.config.hardware.HardwareTier.LOW_END) {
            return OptionRecommendation.tip(
                    "0 - 2",
                    "Lower mipmap levels reduce texture memory usage on low-end systems.");
        }
        return OptionRecommendation.NONE;
    }

    public static OptionRecommendation evaluateHeavyQualityFeature(
            String featureName,
            boolean enabled,
            HardwareDetector.HardwareReport hw
    ) {
        if (hw == null || !enabled) {
            return OptionRecommendation.NONE;
        }
        if (hw.isLikelyIntegratedGpu() || hw.logicalCores() <= 4) {
            return OptionRecommendation.tip(
                    "OFF",
                    featureName + " adds extra meshing work; disable if chunk updates feel slow.");
        }
        return OptionRecommendation.NONE;
    }
}
