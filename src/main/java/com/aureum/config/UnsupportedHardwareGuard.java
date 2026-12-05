package com.aureum.config;

import com.aureum.AureumMod;
import net.minecraft.crash.CrashReport;
import net.minecraft.crash.CrashReportCategory;
import net.minecraft.util.ReportedException;

import java.util.ArrayList;
import java.util.List;

public final class UnsupportedHardwareGuard {
    private UnsupportedHardwareGuard() {
    }

    public static List<String> findMissingRequirements(HardwareDetector.HardwareReport hw) {
        List<String> missing = new ArrayList<>(4);
        if (hw == null) {
            missing.add("OpenGL hardware report unavailable");
            return missing;
        }
        if (hw.glMajor() < 4 || (hw.glMajor() == 4 && hw.glMinor() < 3)) {
            missing.add("OpenGL 4.3+ required (detected OpenGL " + hw.glMajor() + "." + hw.glMinor() + ")");
        }
        if (!hw.compatibilityProfile()) {
            missing.add("OpenGL Compatibility Profile required (Core Profile is not supported)");
        }
        if (!hw.supportsMultiDrawIndirect()) {
            missing.add("GL_ARB_multi_draw_indirect (OpenGL 4.3 Multi-Draw Indirect) required");
        }
        if (!hw.supportsShaderStorageBuffer()) {
            missing.add("GL_ARB_shader_storage_buffer_object (OpenGL 4.3 SSBO) required");
        }
        return missing;
    }

    public static String buildDiagnosticMessage(HardwareDetector.HardwareReport hw, List<String> missing) {
        String gpu = hw != null && hw.gpuRenderer() != null ? hw.gpuRenderer() : "unknown";
        String vendor = hw != null && hw.gpuVendor() != null ? hw.gpuVendor() : "unknown";
        String glVer = hw != null ? (hw.glMajor() + "." + hw.glMinor()) : "unknown";
        String profile = hw != null ? (hw.compatibilityProfile() ? "Compatibility" : "Core") : "unknown";
        return "Minimum graphics requirements not met. GPU=" + gpu
                + " (Vendor=" + vendor + ", OpenGL " + glVer + " " + profile + "). Missing: "
                + String.join("; ", missing)
                + ". Update your GPU drivers or remove this mod on hardware without OpenGL 4.3+ Compatibility Profile, Multi-Draw Indirect, and SSBO support.";
    }

    public static void enforceOrCrash(HardwareDetector.HardwareReport hw) {
        List<String> missing = findMissingRequirements(hw);
        if (missing.isEmpty()) {
            return;
        }
        String message = buildDiagnosticMessage(hw, missing);
        AureumMod.LOGGER.fatal(message);
        CrashReport report = CrashReport.makeCrashReport(
                new UnsupportedOperationException(message),
                "Minimum graphics requirements not met (OpenGL 4.3+ Compatibility + Multi-Draw Indirect + SSBO required)"
        );
        populateHardwareCategory(report, hw, missing);
        throw new ReportedException(report);
    }

    public static ReportedException buildBackendInitCrash(HardwareDetector.HardwareReport hw, Throwable cause) {
        List<String> missing = findMissingRequirements(hw);
        String summary = "Failed to initialize OpenGL 4.3+ MDI chunk renderer";
        AureumMod.LOGGER.fatal("{}: {}", summary, cause != null ? cause.getMessage() : "unknown", cause);
        CrashReport report = CrashReport.makeCrashReport(
                cause != null ? cause : new IllegalStateException(summary),
                summary
        );
        populateHardwareCategory(report, hw, missing);
        return new ReportedException(report);
    }

    private static void populateHardwareCategory(
            CrashReport report,
            HardwareDetector.HardwareReport hw,
            List<String> missing
    ) {
        CrashReportCategory category = report.makeCategory("Graphics Hardware Requirements");
        category.addCrashSection("Minimum Required", "OpenGL 4.3+ Compatibility Profile with Multi-Draw Indirect and SSBO");
        if (hw != null) {
            category.addCrashSection("GPU Vendor", hw.gpuVendor());
            category.addCrashSection("GPU Renderer", hw.gpuRenderer());
            category.addCrashSection("Detected OpenGL", hw.glMajor() + "." + hw.glMinor());
            category.addCrashSection("Compatibility Profile", hw.compatibilityProfile());
            category.addCrashSection("Multi-Draw Indirect", hw.supportsMultiDrawIndirect());
            category.addCrashSection("Shader Storage Buffer", hw.supportsShaderStorageBuffer());
            category.addCrashSection("Buffer Storage", hw.supportsBufferStorage());
            category.addCrashSection("Compute Shader", hw.supportsComputeShader());
            category.addCrashSection("Direct State Access", hw.supportsDirectStateAccess());
        } else {
            category.addCrashSection("Hardware Report", "null");
        }
        if (!missing.isEmpty()) {
            category.addCrashSection("Missing Requirements", String.join("; ", missing));
        }
    }
}
