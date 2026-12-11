package com.aureum.gui.recommendation;

import com.aureum.config.EngineConfig;
import com.aureum.config.GpuCullingPolicy;
import com.aureum.config.HardwareDetector;

public final class CullingRecommendationRules {
    private CullingRecommendationRules() {
    }

    public static OptionRecommendation evaluateTerrainCulling(
            EngineConfig.TerrainCullingMode current,
            EngineConfig.VramPreset vramPreset,
            HardwareDetector.HardwareReport hw
    ) {
        if (hw == null) {
            return OptionRecommendation.NONE;
        }
        EngineConfig.TerrainCullingMode mode = current != null ? current : EngineConfig.TerrainCullingMode.AUTO;
        GpuCullingPolicy.Resolution res = GpuCullingPolicy.resolve(mode, hw, vramPreset);

        if (res.advisoryLevel() == GpuCullingPolicy.AdvisoryLevel.FALLBACK) {
            return OptionRecommendation.fallback("CPU MDI", res.advisoryMessage());
        }
        if (res.advisoryLevel() == GpuCullingPolicy.AdvisoryLevel.WARN) {
            return OptionRecommendation.warn("CPU MDI / Auto", res.advisoryMessage());
        }

        if (hw.isLikelyIntegratedGpu()) {
            if (mode == EngineConfig.TerrainCullingMode.AUTO || mode == EngineConfig.TerrainCullingMode.CPU) {
                return OptionRecommendation.optimal(
                        "Best for integrated GPU (" + hw.gpuRenderer() + "): keeps GPU execution units free for rasterization.");
            }
            if (mode == EngineConfig.TerrainCullingMode.GPU_COMPUTE) {
                return OptionRecommendation.tip(
                        "CPU MDI / Auto",
                        "On integrated GPUs, CPU MDI usually yields higher FPS in light setups; GPU Compute may help in heavy modpacks or high render distances.");
            }
        } else if (hw.supportsComputeShader() && hw.supportsShaderStorageBuffer()) {
            GpuCullingPolicy.Resolution autoRes = GpuCullingPolicy.resolve(EngineConfig.TerrainCullingMode.AUTO, hw, vramPreset);
            if (mode == EngineConfig.TerrainCullingMode.CPU) {
                String suggested = GpuCullingPolicy.formatEffectiveModeLabel(autoRes.effectiveMode()) + " / Auto";
                return OptionRecommendation.tip(
                        suggested,
                        "Your discrete GPU supports compute culling and can offload terrain culling from the CPU.");
            }
            if (mode == EngineConfig.TerrainCullingMode.AUTO || mode == EngineConfig.TerrainCullingMode.GPU_HIZ
                    || mode == EngineConfig.TerrainCullingMode.GPU_COMPUTE) {
                return OptionRecommendation.optimal(
                        "Well suited for discrete GPU (" + hw.gpuRenderer() + ").");
            }
        }
        return OptionRecommendation.NONE;
    }

    public static OptionRecommendation evaluateCullingToggle(
            String featureName,
            boolean enabled,
            HardwareDetector.HardwareReport hw
    ) {
        if (hw == null) {
            return OptionRecommendation.NONE;
        }
        if (!enabled) {
            if (hw.isLikelyIntegratedGpu() || hw.logicalCores() <= 4) {
                return OptionRecommendation.warn(
                        "ON",
                        "Enabling " + featureName + " significantly reduces hidden geometry workload on your hardware.");
            }
            return OptionRecommendation.tip(
                    "ON",
                    featureName + " avoids rendering unseen terrain sections with minimal CPU cost.");
        }
        return OptionRecommendation.optimal("Active culling improves frame pacing on your hardware.");
    }
}
