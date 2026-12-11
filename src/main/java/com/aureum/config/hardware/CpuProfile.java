package com.aureum.config.hardware;

import java.util.Locale;

public record CpuProfile(
        String model,
        String architecture,
        int physicalCores,
        int logicalThreads,
        float baseClockGhz,
        float maxClockGhz
) {
    public CpuProfile {
        model = (model == null || model.isBlank()) ? "Unknown CPU" : model.trim();
        architecture = (architecture == null || architecture.isBlank()) ? "unknown" : architecture.trim();
        logicalThreads = Math.max(1, logicalThreads);
        physicalCores = physicalCores > 0 ? Math.min(physicalCores, logicalThreads) : Math.max(1, logicalThreads);
        baseClockGhz = (Float.isFinite(baseClockGhz) && baseClockGhz > 0.0f) ? baseClockGhz : 0.0f;
        maxClockGhz = (Float.isFinite(maxClockGhz) && maxClockGhz > 0.0f) ? maxClockGhz : 0.0f;
        if (maxClockGhz > 0.0f && baseClockGhz > maxClockGhz) {
            baseClockGhz = maxClockGhz;
        }
    }

    public static CpuProfile unknown(int logicalThreads) {
        int threads = Math.max(1, logicalThreads);
        String arch = System.getProperty("os.arch", "unknown");
        return new CpuProfile("Unknown CPU", arch, Math.max(1, threads / 2), threads, 0.0f, 0.0f);
    }

    public String formatCoreSummary() {
        return physicalCores + "C / " + logicalThreads + "T (" + architecture + ")";
    }

    public String formatClockSummary() {
        if (maxClockGhz > 0.0f && baseClockGhz > 0.0f && Math.abs(maxClockGhz - baseClockGhz) >= 0.05f) {
            return String.format(Locale.ROOT, "%.2f GHz base / %.2f GHz max", baseClockGhz, maxClockGhz);
        }
        if (maxClockGhz > 0.0f) {
            return String.format(Locale.ROOT, "%.2f GHz", maxClockGhz);
        }
        if (baseClockGhz > 0.0f) {
            return String.format(Locale.ROOT, "%.2f GHz", baseClockGhz);
        }
        return "Unknown";
    }
}
