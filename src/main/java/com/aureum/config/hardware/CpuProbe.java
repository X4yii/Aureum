package com.aureum.config.hardware;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

public final class CpuProbe {
    private static final long COMMAND_TIMEOUT_MS = 800L;
    private static final float MAX_PLAUSIBLE_GHZ = 20.0f;

    private CpuProbe() {
    }

    public static CpuProfile detect() {
        int logical = Math.max(1, Runtime.getRuntime().availableProcessors());
        String arch = System.getProperty("os.arch", "unknown");
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("linux")) {
            return detectLinux(logical, arch);
        }
        if (os.contains("win")) {
            return detectWindows(logical, arch);
        }
        return CpuProfile.unknown(logical);
    }

    private static CpuProfile detectLinux(int logical, String arch) {
        String cpuInfo = readFileSafe(Paths.get("/proc/cpuinfo"));
        float maxFreq = parseLinuxKhzToGhz(readFileSafe(Paths.get("/sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq")));
        float baseFreq = parseLinuxKhzToGhz(readFileSafe(Paths.get("/sys/devices/system/cpu/cpu0/cpufreq/base_frequency")));
        return parseLinuxCpuInfo(cpuInfo, arch, logical, baseFreq, maxFreq);
    }

    private static CpuProfile detectWindows(int logical, String arch) {
        Charset winCharset = Charset.defaultCharset();
        String regOut = runBoundedCommand(winCharset, "reg", "query",
                "HKLM\\HARDWARE\\DESCRIPTION\\System\\CentralProcessor\\0");
        String coreOut = runBoundedCommand(winCharset, "wmic", "cpu", "get", "NumberOfCores", "/value");
        int physicalCores = parseWindowsPhysicalCores(coreOut);
        if (physicalCores <= 0) {
            String psOut = runBoundedCommand(winCharset, "powershell", "-NoProfile", "-NonInteractive", "-Command",
                    "(Get-CimInstance Win32_Processor | Measure-Object -Property NumberOfCores -Sum).Sum");
            physicalCores = parseWindowsPhysicalCores(psOut);
        }
        String envId = System.getenv("PROCESSOR_IDENTIFIER");
        return parseWindowsProbe(regOut, envId, physicalCores, arch, logical);
    }

    public static CpuProfile parseLinuxCpuInfo(
            String content,
            String arch,
            int fallbackLogical,
            float sysBaseGhz,
            float sysMaxGhz
    ) {
        int jvmLogical = Math.max(1, fallbackLogical);
        float validSysBase = sanitizeGhz(sysBaseGhz);
        float validSysMax = sanitizeGhz(sysMaxGhz);
        if (content == null || content.isBlank()) {
            return new CpuProfile("Unknown CPU", arch, Math.max(1, jvmLogical / 2), jvmLogical, validSysBase, validSysMax);
        }
        String model = null;
        int reportedCpuCores = 0;
        int processorEntries = 0;
        float maxMhzSeen = 0.0f;
        Set<String> uniqueCorePairs = new HashSet<>();
        String currentPhysicalId = "0";
        String currentCoreId = null;

        String[] lines = content.split("\\R");
        for (String rawLine : lines) {
            int colon = rawLine.indexOf(':');
            if (colon < 0) {
                if (currentCoreId != null) {
                    uniqueCorePairs.add(currentPhysicalId + ":" + currentCoreId);
                    currentCoreId = null;
                }
                continue;
            }
            String key = rawLine.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String val = rawLine.substring(colon + 1).trim();
            switch (key) {
                case "processor" -> processorEntries++;
                case "model name", "hardware", "cpu model" -> {
                    if (model == null && !val.isEmpty()) {
                        model = val;
                    }
                }
                case "cpu cores" -> {
                    int parsed = parsePositiveInt(val);
                    if (parsed > reportedCpuCores) {
                        reportedCpuCores = parsed;
                    }
                }
                case "physical id" -> currentPhysicalId = val.isEmpty() ? "0" : val;
                case "core id" -> {
                    if (!val.isEmpty()) {
                        currentCoreId = val;
                    }
                }
                case "cpu mhz" -> {
                    float mhz = parsePositiveFloat(val);
                    if (mhz > maxMhzSeen) {
                        maxMhzSeen = mhz;
                    }
                }
                default -> {
                }
            }
        }
        if (currentCoreId != null) {
            uniqueCorePairs.add(currentPhysicalId + ":" + currentCoreId);
        }

        int finalLogical = processorEntries > 0 ? Math.min(processorEntries, jvmLogical) : jvmLogical;
        int rawPhysical = !uniqueCorePairs.isEmpty()
                ? uniqueCorePairs.size()
                : (reportedCpuCores > 0 ? reportedCpuCores : Math.max(1, finalLogical / 2));
        int physical = Math.max(1, Math.min(rawPhysical, finalLogical));

        float parsedBase = validSysBase > 0.0f ? validSysBase : extractClockFromModelGhz(model);
        float maxSeenGhz = sanitizeGhz(maxMhzSeen > 0.0f ? maxMhzSeen / 1000.0f : 0.0f);
        float parsedMax = validSysMax > 0.0f ? validSysMax : Math.max(parsedBase, maxSeenGhz);
        return new CpuProfile(model, arch, physical, finalLogical, parsedBase, parsedMax);
    }

    public static float parseLinuxKhzToGhz(String rawKhz) {
        if (rawKhz == null || rawKhz.isBlank()) {
            return 0.0f;
        }
        float khz = parsePositiveFloat(rawKhz.trim());
        if (khz <= 0.0f) {
            return 0.0f;
        }
        return sanitizeGhz(khz / 1_000_000.0f);
    }

    public static int parseWindowsPhysicalCores(String rawOutput) {
        if (rawOutput == null || rawOutput.isBlank()) {
            return 0;
        }
        long sum = 0L;
        String[] lines = rawOutput.split("\\R");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            int eq = trimmed.indexOf('=');
            String candidate;
            if (eq >= 0) {
                String key = trimmed.substring(0, eq).trim();
                if (!"NumberOfCores".equalsIgnoreCase(key)) {
                    continue;
                }
                candidate = trimmed.substring(eq + 1).trim();
            } else {
                candidate = trimmed;
            }
            int val = parsePositiveInt(candidate);
            if (val > 0) {
                sum = Math.min(Integer.MAX_VALUE, sum + val);
            }
        }
        return (int) sum;
    }

    public static CpuProfile parseWindowsProbe(
            String regOutput,
            String envIdentifier,
            int detectedPhysicalCores,
            String arch,
            int logicalThreads
    ) {
        String model = null;
        float mhz = 0.0f;
        if (regOutput != null && !regOutput.isBlank()) {
            String[] lines = regOutput.split("\\R");
            for (String line : lines) {
                String trimmed = line.trim();
                if (trimmed.contains("ProcessorNameString")) {
                    int idx = trimmed.indexOf("REG_SZ");
                    if (idx >= 0) {
                        String candidate = trimmed.substring(idx + "REG_SZ".length()).trim();
                        if (!candidate.isEmpty()) {
                            model = candidate;
                        }
                    }
                } else if (trimmed.contains("~MHz")) {
                    int idx = trimmed.indexOf("REG_DWORD");
                    if (idx >= 0) {
                        String token = trimmed.substring(idx + "REG_DWORD".length()).trim();
                        int val = parseHexOrDecInt(token);
                        if (val > 0) {
                            mhz = val;
                        }
                    }
                }
            }
        }
        if ((model == null || model.isBlank()) && envIdentifier != null && !envIdentifier.isBlank()) {
            model = envIdentifier.trim();
        }
        float regGhz = sanitizeGhz(mhz > 0.0f ? mhz / 1000.0f : 0.0f);
        float ghz = regGhz > 0.0f ? regGhz : extractClockFromModelGhz(model);
        int threads = Math.max(1, logicalThreads);
        int physical = detectedPhysicalCores > 0
                ? Math.min(detectedPhysicalCores, threads)
                : Math.max(1, threads >= 2 ? threads / 2 : threads);
        return new CpuProfile(model, arch, physical, threads, ghz, ghz);
    }

    public static float extractClockFromModelGhz(String model) {
        if (model == null || model.isBlank()) {
            return 0.0f;
        }
        String lower = model.toLowerCase(Locale.ROOT);
        int ghzIdx = lower.indexOf("ghz");
        if (ghzIdx <= 0) {
            return 0.0f;
        }
        int end = ghzIdx;
        while (end > 0 && Character.isWhitespace(lower.charAt(end - 1))) {
            end--;
        }
        int start = end;
        while (start > 0) {
            char c = lower.charAt(start - 1);
            if ((c >= '0' && c <= '9') || c == '.') {
                start--;
            } else {
                break;
            }
        }
        if (start >= end) {
            return 0.0f;
        }
        return sanitizeGhz(parsePositiveFloat(lower.substring(start, end)));
    }

    private static float sanitizeGhz(float ghz) {
        return (Float.isFinite(ghz) && ghz > 0.0f && ghz <= MAX_PLAUSIBLE_GHZ) ? ghz : 0.0f;
    }

    private static int parsePositiveInt(String raw) {
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        try {
            int v = Integer.parseInt(raw.trim());
            return Math.max(0, v);
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static int parseHexOrDecInt(String raw) {
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        String token = raw.trim().split("\\s+")[0];
        try {
            if (token.startsWith("0x") || token.startsWith("0X")) {
                return Math.max(0, Integer.parseInt(token.substring(2), 16));
            }
            return Math.max(0, Integer.parseInt(token));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static float parsePositiveFloat(String raw) {
        if (raw == null || raw.isBlank()) {
            return 0.0f;
        }
        try {
            float v = Float.parseFloat(raw.trim());
            return (Float.isFinite(v) && v > 0.0f) ? v : 0.0f;
        } catch (NumberFormatException ignored) {
            return 0.0f;
        }
    }

    private static String readFileSafe(Path path) {
        try {
            if (Files.isReadable(path)) {
                return Files.readString(path, StandardCharsets.UTF_8);
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static String runBoundedCommand(Charset charset, String... cmd) {
        Process process = null;
        try {
            process = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            Process started = process;
            String[] output = new String[1];
            Thread reader = new Thread(() -> {
                StringBuilder sb = new StringBuilder(256);
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(started.getInputStream(), charset))) {
                    String line;
                    while ((line = br.readLine()) != null && sb.length() < 65536) {
                        sb.append(line).append('\n');
                    }
                } catch (Throwable ignored) {
                }
                output[0] = sb.toString();
            }, "Aureum-CpuProbe");
            reader.setDaemon(true);
            reader.start();
            if (!process.waitFor(COMMAND_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                reader.interrupt();
                reader.join(50L);
                return "";
            }
            reader.join(150L);
            if (reader.isAlive()) {
                reader.interrupt();
                return "";
            }
            return output[0] != null ? output[0] : "";
        } catch (Throwable ignored) {
            if (process != null) {
                process.destroyForcibly();
            }
            return "";
        }
    }
}
