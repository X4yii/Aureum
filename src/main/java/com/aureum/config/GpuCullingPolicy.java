package com.aureum.config;

public final class GpuCullingPolicy {
    public enum EffectiveMode {
        CPU,
        GPU_COMPUTE,
        GPU_HIZ
    }

    public enum AdvisoryLevel {
        NONE,
        WARN,
        FALLBACK
    }

    public record Resolution(
            EngineConfig.TerrainCullingMode requestedMode,
            EffectiveMode effectiveMode,
            AdvisoryLevel advisoryLevel,
            String advisoryMessage
    ) {
        public boolean usesGpuCompute() {
            return effectiveMode == EffectiveMode.GPU_COMPUTE || effectiveMode == EffectiveMode.GPU_HIZ;
        }

        public boolean usesHiZ() {
            return effectiveMode == EffectiveMode.GPU_HIZ;
        }

        public boolean hasAdvisory() {
            return advisoryLevel != AdvisoryLevel.NONE && advisoryMessage != null && !advisoryMessage.isEmpty();
        }
    }

    private GpuCullingPolicy() {
    }

    public static Resolution resolve(
            EngineConfig.TerrainCullingMode requested,
            HardwareDetector.HardwareReport hw,
            EngineConfig.VramPreset vramPreset
    ) {
        EngineConfig.TerrainCullingMode mode = requested != null ? requested : EngineConfig.TerrainCullingMode.AUTO;
        boolean computeCapable = hw != null && hw.supportsComputeShader() && hw.supportsShaderStorageBuffer();
        boolean integrated = hw != null && hw.isLikelyIntegratedGpu();
        EngineConfig.VramPreset effectiveVram = (vramPreset == null || vramPreset == EngineConfig.VramPreset.AUTO)
                ? HardwareAutoConfigurator.computeRecommendedVramPreset(hw)
                : vramPreset;
        boolean conservative = effectiveVram == EngineConfig.VramPreset.CONSERVATIVE;

        return switch (mode) {
            case CPU -> new Resolution(mode, EffectiveMode.CPU, AdvisoryLevel.NONE, "");
            case AUTO -> {
                if (!computeCapable || integrated) {
                    yield new Resolution(mode, EffectiveMode.CPU, AdvisoryLevel.NONE, "");
                }
                if (conservative) {
                    yield new Resolution(mode, EffectiveMode.GPU_COMPUTE, AdvisoryLevel.NONE, "");
                }
                yield new Resolution(mode, EffectiveMode.GPU_HIZ, AdvisoryLevel.NONE, "");
            }
            case GPU_COMPUTE -> {
                if (!computeCapable) {
                    yield new Resolution(
                            mode,
                            EffectiveMode.CPU,
                            AdvisoryLevel.FALLBACK,
                            com.aureum.gui.GuiI18n.tr(
                                    "aureum.culling.fallback.no_compute",
                                    "GPU terrain culling requires OpenGL 4.3+ Compute Shaders & SSBO; falling back to CPU MDI."
                            )
                    );
                }
                yield new Resolution(mode, EffectiveMode.GPU_COMPUTE, AdvisoryLevel.NONE, "");
            }
            case GPU_HIZ -> {
                if (!computeCapable) {
                    yield new Resolution(
                            mode,
                            EffectiveMode.CPU,
                            AdvisoryLevel.FALLBACK,
                            com.aureum.gui.GuiI18n.tr(
                                    "aureum.culling.fallback.no_compute",
                                    "GPU terrain culling requires OpenGL 4.3+ Compute Shaders & SSBO; falling back to CPU MDI."
                            )
                    );
                }
                if (integrated) {
                    yield new Resolution(
                            mode,
                            EffectiveMode.GPU_HIZ,
                            AdvisoryLevel.WARN,
                            com.aureum.gui.GuiI18n.tr(
                                    "aureum.culling.warn.igpu_hiz",
                                    "Hi-Z Occlusion on integrated GPUs may add depth-pyramid overhead and reduce FPS. Switch to CPU MDI or AUTO if performance drops."
                            )
                    );
                }
                yield new Resolution(mode, EffectiveMode.GPU_HIZ, AdvisoryLevel.NONE, "");
            }
        };
    }

    public static String formatEffectiveModeLabel(EffectiveMode mode) {
        if (mode == null) {
            return com.aureum.gui.GuiI18n.tr("aureum.culling.mode.cpu", "CPU MDI");
        }
        return switch (mode) {
            case CPU -> com.aureum.gui.GuiI18n.tr("aureum.culling.mode.cpu", "CPU MDI");
            case GPU_COMPUTE -> com.aureum.gui.GuiI18n.tr("aureum.culling.mode.gpu_compute", "GPU Compute");
            case GPU_HIZ -> com.aureum.gui.GuiI18n.tr("aureum.culling.mode.gpu_hiz", "GPU Hi-Z");
        };
    }

    public static String formatModeLabel(EngineConfig.TerrainCullingMode mode) {
        if (mode == null) {
            return com.aureum.gui.GuiI18n.tr("aureum.culling.mode.auto", "Auto");
        }
        return switch (mode) {
            case AUTO -> com.aureum.gui.GuiI18n.tr("aureum.culling.mode.auto", "Auto");
            case CPU -> com.aureum.gui.GuiI18n.tr("aureum.culling.mode.cpu", "CPU MDI");
            case GPU_COMPUTE -> com.aureum.gui.GuiI18n.tr("aureum.culling.mode.gpu_compute", "GPU Compute");
            case GPU_HIZ -> com.aureum.gui.GuiI18n.tr("aureum.culling.mode.gpu_hiz", "GPU Hi-Z");
        };
    }
}
