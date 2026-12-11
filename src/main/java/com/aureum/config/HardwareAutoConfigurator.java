package com.aureum.config;

public final class HardwareAutoConfigurator {
    public static final int VRAM_CONSERVATIVE_MB = 768;
    public static final int VRAM_BALANCED_MB = 1536;
    public static final int VRAM_GENEROUS_MB = 3072;

    public static final long UPLOAD_BUDGET_CONSERVATIVE_NS = 1_200_000L;
    public static final long UPLOAD_BUDGET_BALANCED_NS = 1_700_000L;
    public static final long UPLOAD_BUDGET_GENEROUS_NS = 2_200_000L;

    public static final long CAPTURE_BUDGET_CONSERVATIVE_NS = 900_000L;
    public static final long CAPTURE_BUDGET_BALANCED_NS = 1_300_000L;
    public static final long CAPTURE_BUDGET_GENEROUS_NS = 1_800_000L;

    public record RuntimeSettings(
            int meshingThreads,
            int vramBudgetMb,
            int maxDynamicLights,
            long uploadBudgetNs,
            long captureBudgetNs
    ) {
    }

    private HardwareAutoConfigurator() {
    }

    public static void applyRecommended(EngineConfig config, HardwareDetector.HardwareReport hw) {
        if (config == null || hw == null) {
            return;
        }
        config.meshingThreads = computeRecommendedThreads(hw);
        config.vramPreset = computeRecommendedVramPreset(hw);
        config.terrainCullingMode = EngineConfig.TerrainCullingMode.AUTO;
        config.enableCaveCulling = true;
        config.enableCircularRenderDistance = true;
        config.enableFogCulling = true;
        config.enableSmartAnimations = true;
        config.enableFastTesrBatching = true;
        config.enableFastParticles = true;
        config.enableFastClouds = true;
        config.enableFastWeather = true;

        if (!hw.supportsComputeShader() || hw.isLikelyIntegratedGpu() || hw.logicalCores() <= 4) {
            config.dynamicLightMode = EngineConfig.DynamicLightMode.OFF;
            config.maxDynamicLights = 16;
        } else if (hw.isHighEndDiscreteGpu()) {
            config.dynamicLightMode = EngineConfig.DynamicLightMode.REALTIME;
            config.maxDynamicLights = 64;
        } else {
            config.dynamicLightMode = EngineConfig.DynamicLightMode.FAST;
            config.maxDynamicLights = 32;
        }

        config.hardwareInitialized = true;
        config.sanitize();
    }

    public static RuntimeSettings resolveRuntime(EngineConfig config, HardwareDetector.HardwareReport hw) {
        int threads = config.meshingThreads > 0
                ? Math.max(1, Math.min(EngineConfig.MAX_MESHING_THREADS, config.meshingThreads))
                : computeRecommendedThreads(hw);
        EngineConfig.VramPreset effectivePreset = (config.vramPreset == null || config.vramPreset == EngineConfig.VramPreset.AUTO)
                ? computeRecommendedVramPreset(hw)
                : config.vramPreset;
        int vramBudgetMb = resolveVramBudgetMb(effectivePreset, hw);
        int dynamicLights = Math.max(EngineConfig.MIN_DYNAMIC_LIGHTS, Math.min(EngineConfig.MAX_DYNAMIC_LIGHTS, config.maxDynamicLights));
        long uploadBudgetNs = config.uploadBudgetMs > 0.0f
                ? Math.round(config.uploadBudgetMs * 1_000_000.0)
                : resolveUploadBudgetNs(effectivePreset);
        long captureBudgetNs = config.captureBudgetMs > 0.0f
                ? Math.round(config.captureBudgetMs * 1_000_000.0)
                : resolveCaptureBudgetNs(effectivePreset);
        return new RuntimeSettings(threads, vramBudgetMb, dynamicLights, uploadBudgetNs, captureBudgetNs);
    }

    public static long resolveOffHeapRetainedBytes(int vramBudgetMb) {
        if (vramBudgetMb <= VRAM_CONSERVATIVE_MB) {
            return com.aureum.core.memory.OffHeapArenaManager.CONSERVATIVE_MAX_RETAINED_BYTES;
        }
        if (vramBudgetMb <= VRAM_BALANCED_MB) {
            return com.aureum.core.memory.OffHeapArenaManager.BALANCED_MAX_RETAINED_BYTES;
        }
        return com.aureum.core.memory.OffHeapArenaManager.GENEROUS_MAX_RETAINED_BYTES;
    }

    public static long resolveUploadBudgetNs(EngineConfig.VramPreset preset) {
        if (preset == null) {
            return UPLOAD_BUDGET_BALANCED_NS;
        }
        return switch (preset) {
            case CONSERVATIVE -> UPLOAD_BUDGET_CONSERVATIVE_NS;
            case GENEROUS -> UPLOAD_BUDGET_GENEROUS_NS;
            default -> UPLOAD_BUDGET_BALANCED_NS;
        };
    }

    public static long resolveCaptureBudgetNs(EngineConfig.VramPreset preset) {
        if (preset == null) {
            return CAPTURE_BUDGET_BALANCED_NS;
        }
        return switch (preset) {
            case CONSERVATIVE -> CAPTURE_BUDGET_CONSERVATIVE_NS;
            case GENEROUS -> CAPTURE_BUDGET_GENEROUS_NS;
            default -> CAPTURE_BUDGET_BALANCED_NS;
        };
    }

    public static int computeRecommendedThreads(HardwareDetector.HardwareReport hw) {
        int logical = hw != null ? Math.max(2, hw.logicalCores()) : Math.max(2, Runtime.getRuntime().availableProcessors());
        int physical = hw != null && hw.cpu() != null ? Math.max(1, hw.cpu().physicalCores()) : Math.max(1, logical / 2);
        if (logical <= 4 || physical <= 2) {
            return 2;
        }
        if (logical <= 8 || physical <= 4) {
            return 3;
        }
        return Math.min(6, Math.max(4, Math.min(physical, logical / 2)));
    }

    public static EngineConfig.VramPreset computeRecommendedVramPreset(HardwareDetector.HardwareReport hw) {
        if (hw == null) {
            return EngineConfig.VramPreset.BALANCED;
        }
        if (hw.isLikelyIntegratedGpu()
                || (hw.detectedVramMb() > 0L && hw.detectedVramMb() < 3072L)
                || hw.systemRamMb() <= 8192L) {
            return EngineConfig.VramPreset.CONSERVATIVE;
        }
        if (hw.isHighEndDiscreteGpu()) {
            return EngineConfig.VramPreset.GENEROUS;
        }
        return EngineConfig.VramPreset.BALANCED;
    }

    public static int resolveVramBudgetMb(EngineConfig.VramPreset preset, HardwareDetector.HardwareReport hw) {
        EngineConfig.VramPreset effective = (preset == null || preset == EngineConfig.VramPreset.AUTO)
                ? computeRecommendedVramPreset(hw)
                : preset;
        return switch (effective) {
            case CONSERVATIVE -> VRAM_CONSERVATIVE_MB;
            case GENEROUS -> VRAM_GENEROUS_MB;
            default -> VRAM_BALANCED_MB;
        };
    }
}
