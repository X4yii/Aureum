package com.aureum.config.hardware;

import java.util.Locale;

public enum HardwareTier {
    LOW_END("Low-End"),
    MAINSTREAM_IGPU("Integrated GPU"),
    ENTRY_DISCRETE("Entry Discrete"),
    MID_DISCRETE("Mid-Range Discrete"),
    HIGH_END("High-End Discrete");

    private static final String[] INTEGRATED_APU_MODELS = {
            "610m", "660m", "680m",
            "740m", "760m", "780m",
            "840m", "860m", "880m", "890m"
    };

    public enum GpuClass {
        SOFTWARE("Software Renderer"),
        INTEGRATED("Integrated GPU"),
        DISCRETE_ENTRY("Entry Discrete GPU"),
        DISCRETE_MID("Mid-Range Discrete GPU"),
        DISCRETE_HIGH("High-End Discrete GPU");

        private final String label;

        GpuClass(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public boolean isIntegratedOrSoftware() {
            return this == INTEGRATED || this == SOFTWARE;
        }
    }

    private final String label;

    HardwareTier(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static GpuClass classifyGpu(String gpuRenderer, long detectedVramMb, CpuProfile cpu, MemoryProfile memory) {
        String lower = gpuRenderer != null ? gpuRenderer.toLowerCase(Locale.ROOT) : "";
        if (lower.contains("llvmpipe") || lower.contains("softpipe") || lower.contains("swrast") || lower.contains("swiftshader")) {
            return GpuClass.SOFTWARE;
        }
        boolean isAmdRenderer = lower.contains("amd") || lower.contains("radeon") || lower.contains("ati");
        boolean discreteOverride = isDiscreteIntelArc(lower) || isDiscreteRadeonVega(lower);
        boolean integrated = !discreteOverride && (lower.contains("intel")
                || lower.contains("iris")
                || lower.contains("uhd")
                || lower.contains("hd graphics")
                || lower.contains("vega")
                || lower.contains("radeon graphics")
                || lower.contains("radeon(tm) graphics")
                || (isAmdRenderer && containsApuModel(lower))
                || lower.contains("virgl"));
        if (integrated) {
            return GpuClass.INTEGRATED;
        }
        if (detectedVramMb >= 6144L) {
            return GpuClass.DISCRETE_HIGH;
        }
        if (detectedVramMb >= 3072L) {
            return GpuClass.DISCRETE_MID;
        }
        if (detectedVramMb > 0L) {
            return GpuClass.DISCRETE_ENTRY;
        }
        int threads = cpu != null ? cpu.logicalThreads() : 4;
        long sysRam = memory != null ? memory.systemTotalMb() : 4096L;
        if (threads >= 8 && sysRam >= 12288L) {
            return GpuClass.DISCRETE_HIGH;
        }
        if (threads >= 6 && sysRam >= 8192L) {
            return GpuClass.DISCRETE_MID;
        }
        return GpuClass.DISCRETE_ENTRY;
    }

    public static HardwareTier classifyTier(GpuClass gpuClass, CpuProfile cpu, MemoryProfile memory) {
        if (gpuClass == null || gpuClass == GpuClass.SOFTWARE) {
            return LOW_END;
        }
        int threads = cpu != null ? cpu.logicalThreads() : 4;
        long sysRam = memory != null ? memory.systemTotalMb() : 4096L;
        return switch (gpuClass) {
            case INTEGRATED -> (threads <= 4 && sysRam <= 6144L) ? LOW_END : MAINSTREAM_IGPU;
            case DISCRETE_ENTRY -> (threads <= 4 && sysRam <= 4096L) ? LOW_END : ENTRY_DISCRETE;
            case DISCRETE_MID -> MID_DISCRETE;
            case DISCRETE_HIGH -> HIGH_END;
            case SOFTWARE -> LOW_END;
        };
    }

    private static boolean isDiscreteRadeonVega(String lower) {
        if (lower.contains("vega 56") || lower.contains("vega 64")
                || lower.contains("vega frontier") || lower.contains("vega fe")
                || lower.contains("radeon vii")) {
            return true;
        }
        if (!lower.contains("rx vega")) {
            return false;
        }
        if (lower.contains("vega 3") || lower.contains("vega 6") || lower.contains("vega 7")
                || lower.contains("vega 8") || lower.contains("vega 9")
                || lower.contains("vega 10") || lower.contains("vega 11")) {
            return false;
        }
        return !lower.contains("graphics");
    }

    private static boolean isDiscreteIntelArc(String lower) {
        int idx = lower.indexOf("arc");
        if (idx < 0) {
            return false;
        }
        if (lower.contains("arc pro") || lower.contains("arc(tm) pro")) {
            return true;
        }
        int len = lower.length();
        int i = idx + 3;
        while (i < len) {
            char c = lower.charAt(i);
            if ((c == 'a' || c == 'b') && i + 3 < len
                    && isDigit(lower.charAt(i + 1))
                    && isDigit(lower.charAt(i + 2))
                    && isDigit(lower.charAt(i + 3))) {
                boolean prevBoundary = !isAlphaNum(lower.charAt(i - 1));
                boolean nextBoundary = (i + 4 >= len) || !isDigit(lower.charAt(i + 4));
                if (prevBoundary && nextBoundary) {
                    return true;
                }
            }
            i++;
        }
        return false;
    }

    private static boolean containsApuModel(String lower) {
        for (int i = 0; i < INTEGRATED_APU_MODELS.length; i++) {
            if (containsBoundedToken(lower, INTEGRATED_APU_MODELS[i])) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsBoundedToken(String text, String token) {
        int start = 0;
        int tokenLen = token.length();
        int textLen = text.length();
        while (start <= textLen - tokenLen) {
            int found = text.indexOf(token, start);
            if (found < 0) {
                return false;
            }
            boolean leftOk = found == 0 || !isAlphaNum(text.charAt(found - 1));
            int end = found + tokenLen;
            boolean rightOk = end == textLen || !isAlphaNum(text.charAt(end));
            if (leftOk && rightOk) {
                return true;
            }
            start = found + 1;
        }
        return false;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isAlphaNum(char c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'z');
    }
}
