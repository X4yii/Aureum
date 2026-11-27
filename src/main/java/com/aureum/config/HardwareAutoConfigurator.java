package com.aureum.config;

public final class HardwareAutoConfigurator {
    public static final int VRAM_CONSERVATIVE_MB = 768;
    public static final int VRAM_BALANCED_MB = 1536;
    public static final int VRAM_GENEROUS_MB = 3072;

    public record RuntimeSettings(
            int meshingThreads,
            int vramBudgetMb,
            int maxDynamicLights,
            boolean modernBackendActive
    ) {
    }

    private HardwareAutoConfigurator() {
    }

    public static void applyRecommended(AureumConfig config, HardwareDetector.HardwareReport hw) {
        if (config == null || hw == null) {
            return;
        }
        config.enableChunkRenderer = hw.supportsModernMdiBackend();
        config.meshingThreads = computeRecommendedThreads(hw);
        config.vramPreset = computeRecommendedVramPreset(hw);
        config.enableCaveCulling = true;
        config.enableCircularRenderDistance = true;
        config.enableFogCulling = true;
        config.enableSmartAnimations = true;
        config.enableFastTesrBatching = true;
        config.enableFastParticles = true;
        config.enableFastClouds = true;
        config.enableFastWeather = true;

        if (hw.isLikelyIntegratedGpu() || hw.logicalCores() <= 4) {
            config.dynamicLightMode = AureumConfig.DynamicLightMode.OFF;
            config.maxDynamicLights = 16;
        } else if (hw.isHighEndDiscreteGpu()) {
            config.dynamicLightMode = AureumConfig.DynamicLightMode.REALTIME;
            config.maxDynamicLights = 64;
        } else {
            config.dynamicLightMode = AureumConfig.DynamicLightMode.FAST;
            config.maxDynamicLights = 32;
        }

        config.hardwareInitialized = true;
        config.sanitize();
    }

    public static RuntimeSettings resolveRuntime(AureumConfig config, HardwareDetector.HardwareReport hw) {
        int threads = config.meshingThreads > 0
                ? Math.max(1, Math.min(AureumConfig.MAX_MESHING_THREADS, config.meshingThreads))
                : computeRecommendedThreads(hw);
        int vramBudgetMb = resolveVramBudgetMb(config.vramPreset, hw);
        int dynamicLights = Math.max(AureumConfig.MIN_DYNAMIC_LIGHTS, Math.min(AureumConfig.MAX_DYNAMIC_LIGHTS, config.maxDynamicLights));
        boolean modernActive = config.enableChunkRenderer && hw != null && hw.supportsModernMdiBackend();
        return new RuntimeSettings(threads, vramBudgetMb, dynamicLights, modernActive);
    }

    public static int computeRecommendedThreads(HardwareDetector.HardwareReport hw) {
        int cores = hw != null ? Math.max(2, hw.logicalCores()) : Math.max(2, Runtime.getRuntime().availableProcessors());
        if (cores <= 4) {
            return 2;
        }
        if (cores <= 6) {
            return 3;
        }
        return Math.min(12, Math.max(4, cores - 2));
    }

    public static AureumConfig.VramPreset computeRecommendedVramPreset(HardwareDetector.HardwareReport hw) {
        if (hw == null) {
            return AureumConfig.VramPreset.BALANCED;
        }
        if (hw.isLikelyIntegratedGpu()
                || (hw.detectedVramMb() > 0L && hw.detectedVramMb() < 3072L)
                || hw.systemRamMb() <= 8192L) {
            return AureumConfig.VramPreset.CONSERVATIVE;
        }
        if (hw.isHighEndDiscreteGpu()) {
            return AureumConfig.VramPreset.GENEROUS;
        }
        return AureumConfig.VramPreset.BALANCED;
    }

    public static int resolveVramBudgetMb(AureumConfig.VramPreset preset, HardwareDetector.HardwareReport hw) {
        AureumConfig.VramPreset effective = (preset == null || preset == AureumConfig.VramPreset.AUTO)
                ? computeRecommendedVramPreset(hw)
                : preset;
        return switch (effective) {
            case CONSERVATIVE -> VRAM_CONSERVATIVE_MB;
            case GENEROUS -> VRAM_GENEROUS_MB;
            default -> VRAM_BALANCED_MB;
        };
    }
}
