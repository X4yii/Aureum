package com.aureum.config.hardware;

import java.util.Locale;

public record MemoryProfile(
        long systemTotalMb,
        long systemAvailableMb,
        long jvmMaxHeapMb,
        long jvmAllocatedMb
) {
    public enum MemoryTier {
        LOW,
        MODERATE,
        HIGH
    }

    public MemoryProfile {
        systemTotalMb = Math.max(0L, systemTotalMb);
        systemAvailableMb = Math.max(0L, Math.min(systemAvailableMb, systemTotalMb > 0L ? systemTotalMb : systemAvailableMb));
        jvmMaxHeapMb = Math.max(0L, jvmMaxHeapMb);
        jvmAllocatedMb = Math.max(0L, Math.min(jvmAllocatedMb, jvmMaxHeapMb > 0L ? jvmMaxHeapMb : jvmAllocatedMb));
    }

    public MemoryTier tier() {
        if (systemTotalMb <= 6144L || jvmMaxHeapMb < 2048L) {
            return MemoryTier.LOW;
        }
        if (systemTotalMb >= 15360L && jvmMaxHeapMb >= 4096L) {
            return MemoryTier.HIGH;
        }
        return MemoryTier.MODERATE;
    }

    public static String formatMb(long mb) {
        if (mb <= 0L) {
            return "Unknown";
        }
        if (mb >= 1024L) {
            return String.format(Locale.ROOT, "%.1f GB", mb / 1024.0);
        }
        return mb + " MB";
    }
}
