package com.aureum.config.hardware;

import com.aureum.config.HardwareDetector;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class HardwareRequirementsEvaluator {
    public static final int MIN_GL_MAJOR = 4;
    public static final int MIN_GL_MINOR = 3;
    public static final long RECOMMENDED_RAM_MB = 4096L;
    public static final long RECOMMENDED_HEAP_MB = 2048L;
    public static final int RECOMMENDED_MAX_TEXTURE_SIZE = 4096;

    public enum RequirementStatus {
        PASS,
        WARN,
        FAIL
    }

    public record RequirementCheck(String name, RequirementStatus status, String detail) {
    }

    private HardwareRequirementsEvaluator() {
    }

    public static List<RequirementCheck> evaluate(HardwareDetector.HardwareReport hw) {
        List<RequirementCheck> checks = new ArrayList<>(10);
        if (hw == null) {
            checks.add(new RequirementCheck("OpenGL Report", RequirementStatus.FAIL, "OpenGL hardware report unavailable"));
            return Collections.unmodifiableList(checks);
        }

        boolean glOk = hw.glMajor() > MIN_GL_MAJOR || (hw.glMajor() == MIN_GL_MAJOR && hw.glMinor() >= MIN_GL_MINOR);
        checks.add(new RequirementCheck(
                "OpenGL 4.3+",
                glOk ? RequirementStatus.PASS : RequirementStatus.FAIL,
                glOk
                        ? ("Detected OpenGL " + hw.glMajor() + "." + hw.glMinor())
                        : ("OpenGL 4.3+ required (detected OpenGL " + hw.glMajor() + "." + hw.glMinor() + ")")
        ));

        checks.add(new RequirementCheck(
                "Compatibility Profile",
                hw.compatibilityProfile() ? RequirementStatus.PASS : RequirementStatus.FAIL,
                hw.compatibilityProfile()
                        ? "Active"
                        : "OpenGL Compatibility Profile required (Core Profile is not supported)"
        ));

        checks.add(new RequirementCheck(
                "Multi-Draw Indirect",
                hw.supportsMultiDrawIndirect() ? RequirementStatus.PASS : RequirementStatus.FAIL,
                hw.supportsMultiDrawIndirect()
                        ? "Supported"
                        : "GL_ARB_multi_draw_indirect (OpenGL 4.3 Multi-Draw Indirect) required"
        ));

        checks.add(new RequirementCheck(
                "Shader Storage Buffer (SSBO)",
                hw.supportsShaderStorageBuffer() ? RequirementStatus.PASS : RequirementStatus.FAIL,
                hw.supportsShaderStorageBuffer()
                        ? "Supported"
                        : "GL_ARB_shader_storage_buffer_object (OpenGL 4.3 SSBO) required"
        ));

        checks.add(new RequirementCheck(
                "Compute Shaders",
                hw.supportsComputeShader() ? RequirementStatus.PASS : RequirementStatus.WARN,
                hw.supportsComputeShader()
                        ? "Supported (GPU Culling & Light Volume available)"
                        : "Not supported (CPU MDI & analytical lights fallback)"
        ));

        checks.add(new RequirementCheck(
                "Persistent Buffer Storage",
                hw.supportsBufferStorage() ? RequirementStatus.PASS : RequirementStatus.WARN,
                hw.supportsBufferStorage()
                        ? "Supported (zero-copy ring buffers)"
                        : "Fallback to glBufferSubData staging"
        ));

        checks.add(new RequirementCheck(
                "Hardware Acceleration",
                hw.gpuClass() != HardwareTier.GpuClass.SOFTWARE ? RequirementStatus.PASS : RequirementStatus.WARN,
                hw.gpuClass() != HardwareTier.GpuClass.SOFTWARE
                        ? hw.gpuClass().label()
                        : "Software OpenGL renderer detected; performance will be severely limited"
        ));

        long sysRam = hw.memory().systemTotalMb();
        checks.add(new RequirementCheck(
                "System RAM (>= 4 GB)",
                sysRam >= RECOMMENDED_RAM_MB ? RequirementStatus.PASS : RequirementStatus.WARN,
                MemoryProfile.formatMb(sysRam)
        ));

        long maxHeap = hw.memory().jvmMaxHeapMb();
        checks.add(new RequirementCheck(
                "JVM Heap (>= 2 GB)",
                maxHeap >= RECOMMENDED_HEAP_MB ? RequirementStatus.PASS : RequirementStatus.WARN,
                MemoryProfile.formatMb(maxHeap)
        ));

        int maxTex = hw.gpuLimits().maxTextureSize();
        if (maxTex > 0) {
            checks.add(new RequirementCheck(
                    "Max Texture Size (>= 4096)",
                    maxTex >= RECOMMENDED_MAX_TEXTURE_SIZE ? RequirementStatus.PASS : RequirementStatus.WARN,
                    maxTex + "x" + maxTex
            ));
        }

        return Collections.unmodifiableList(checks);
    }

    public static List<String> findFailedRequirements(HardwareDetector.HardwareReport hw) {
        List<RequirementCheck> checks = evaluate(hw);
        List<String> failed = new ArrayList<>(4);
        for (int i = 0, n = checks.size(); i < n; i++) {
            RequirementCheck check = checks.get(i);
            if (check.status() == RequirementStatus.FAIL) {
                failed.add(check.detail());
            }
        }
        return failed;
    }
}
