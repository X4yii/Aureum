package com.aureum.config;

public final class ProfileManager {
    public enum ActiveProfile {
        ULTRA_LITE,
        BALANCED,
        HIGH_THROUGHPUT
    }

    public record ResolvedProfile(
            ActiveProfile profile,
            int meshingThreads,
            int vramBudgetMb,
            int maxDynamicLights,
            boolean modernBackendActive
    ) {
    }

    private ProfileManager() {
    }

    public static ResolvedProfile resolve(AureumConfig config, HardwareDetector.HardwareReport hw) {
        ActiveProfile selected = switch (config.profile) {
            case ULTRA_LITE -> ActiveProfile.ULTRA_LITE;
            case BALANCED -> ActiveProfile.BALANCED;
            case HIGH_THROUGHPUT -> ActiveProfile.HIGH_THROUGHPUT;
            case AUTO -> autoSelect(hw);
        };

        int cores = Math.max(2, hw.logicalCores());
        int defaultThreads = switch (selected) {
            case ULTRA_LITE -> hw.supportsModernGL45Backend() ? Math.max(2, Math.min(4, cores / 2)) : Math.min(2, Math.max(1, cores / 2));
            case BALANCED -> Math.max(2, cores - 2);
            case HIGH_THROUGHPUT -> Math.max(2, cores - 1);
        };
        int threads = config.meshingThreadsOverride > 0 ? config.meshingThreadsOverride : defaultThreads;

        int vramBudgetMb = switch (selected) {
            case ULTRA_LITE -> 512;
            case BALANCED -> 1536;
            case HIGH_THROUGHPUT -> 3072;
        };

        int dynamicLights = Math.min(config.maxDynamicLights, switch (selected) {
            case ULTRA_LITE -> 16;
            case BALANCED -> 32;
            case HIGH_THROUGHPUT -> 64;
        });

        return new ResolvedProfile(
                selected,
                threads,
                vramBudgetMb,
                dynamicLights,
                hw.supportsModernGL45Backend()
        );
    }

    private static ActiveProfile autoSelect(HardwareDetector.HardwareReport hw) {
        if (!hw.supportsModernGL45Backend() || hw.logicalCores() <= 4 || hw.maxHeapMb() <= 3072) {
            return hw.isLikelyIntegratedGpu() ? ActiveProfile.ULTRA_LITE : ActiveProfile.BALANCED;
        }
        if (hw.logicalCores() >= 8 && !hw.isLikelyIntegratedGpu()) {
            return ActiveProfile.HIGH_THROUGHPUT;
        }
        return ActiveProfile.BALANCED;
    }
}
