package com.aureum.gui.recommendation;

import com.aureum.config.EngineConfig;
import com.aureum.config.HardwareAutoConfigurator;
import com.aureum.config.HardwareDetector;
import com.aureum.config.hardware.MemoryProfile;

public final class ResourceRecommendationRules {
    private ResourceRecommendationRules() {
    }

    public static OptionRecommendation evaluateVramPreset(
            EngineConfig.VramPreset current,
            HardwareDetector.HardwareReport hw
    ) {
        if (hw == null) {
            return OptionRecommendation.NONE;
        }
        EngineConfig.VramPreset mode = current != null ? current : EngineConfig.VramPreset.AUTO;
        EngineConfig.VramPreset recommended = HardwareAutoConfigurator.computeRecommendedVramPreset(hw);
        if (mode == EngineConfig.VramPreset.AUTO || mode == recommended) {
            return OptionRecommendation.optimal(
                    "Matches detected hardware (" + recommended.name() + " for " + hw.gpuClass().label() + ").");
        }
        if (mode == EngineConfig.VramPreset.GENEROUS && recommended == EngineConfig.VramPreset.CONSERVATIVE) {
            return OptionRecommendation.warn(
                    "CONSERVATIVE / AUTO",
                    "Generous VRAM budget may cause memory pressure on " + hw.gpuClass().label()
                            + " (" + MemoryProfile.formatMb(hw.systemRamMb()) + " RAM).");
        }
        if (mode == EngineConfig.VramPreset.CONSERVATIVE && recommended == EngineConfig.VramPreset.GENEROUS) {
            return OptionRecommendation.tip(
                    "GENEROUS / AUTO",
                    "Your GPU can handle a larger VRAM budget to reduce chunk re-uploads.");
        }
        return OptionRecommendation.tip(
                recommended.name(),
                "Recommended preset for your memory and GPU profile.");
    }

    public static OptionRecommendation evaluateMeshingThreads(
            int configuredThreads,
            HardwareDetector.HardwareReport hw
    ) {
        if (hw == null) {
            return OptionRecommendation.NONE;
        }
        int rec = HardwareAutoConfigurator.computeRecommendedThreads(hw);
        int logical = hw.logicalCores();
        int physical = hw.cpu().physicalCores();
        if (configuredThreads == 0 || configuredThreads == rec) {
            return OptionRecommendation.optimal(
                    "Optimal for " + physical + "C/" + logical + "T CPU (" + rec + " worker threads).");
        }
        if (configuredThreads >= logical) {
            return OptionRecommendation.warn(
                    rec + "t / Auto",
                    "Using all " + logical + " threads can starve the main render thread and cause micro-stutters.");
        }
        if (configuredThreads == 1 && rec >= 2) {
            return OptionRecommendation.tip(
                    rec + "t / Auto",
                    "More worker threads will speed up chunk loading on your " + physical + "C/" + logical + "T CPU.");
        }
        return OptionRecommendation.tip(
                rec + "t / Auto",
                "Recommended balance between chunk meshing speed and frame stability.");
    }

    public static OptionRecommendation evaluateRenderDistance(
            int chunks,
            HardwareDetector.HardwareReport hw
    ) {
        if (hw == null) {
            return OptionRecommendation.NONE;
        }
        int softCap;
        int hardCap;
        switch (hw.tier()) {
            case LOW_END -> {
                softCap = 8;
                hardCap = 12;
            }
            case MAINSTREAM_IGPU -> {
                softCap = 12;
                hardCap = 16;
            }
            case ENTRY_DISCRETE -> {
                softCap = 16;
                hardCap = 20;
            }
            case MID_DISCRETE -> {
                softCap = 20;
                hardCap = 26;
            }
            case HIGH_END -> {
                softCap = 28;
                hardCap = 32;
            }
            default -> {
                softCap = 12;
                hardCap = 16;
            }
        }
        if (hw.memory().tier() == MemoryProfile.MemoryTier.LOW) {
            softCap = Math.min(softCap, 10);
            hardCap = Math.min(hardCap, 14);
        }
        if (chunks > hardCap) {
            return OptionRecommendation.warn(
                    "<= " + softCap + " ch",
                    "High render distance for " + hw.tier().label() + " (" + MemoryProfile.formatMb(hw.systemRamMb()) + " RAM) may reduce FPS or increase stutter.");
        }
        if (chunks > softCap) {
            return OptionRecommendation.tip(
                    "<= " + softCap + " ch",
                    "Lowering render distance improves 1% lows on " + hw.tier().label() + ".");
        }
        return OptionRecommendation.optimal("Comfortable range for " + hw.tier().label() + ".");
    }

    public static OptionRecommendation evaluateFastPipelineToggle(
            String featureName,
            boolean enabled,
            HardwareDetector.HardwareReport hw
    ) {
        if (hw == null) {
            return OptionRecommendation.NONE;
        }
        if (!enabled) {
            return OptionRecommendation.tip(
                    "ON",
                    "Enabling " + featureName + " reduces CPU draw-call overhead on your " + hw.tier().label() + " system.");
        }
        return OptionRecommendation.optimal("Active fast pipeline improves throughput.");
    }
}
