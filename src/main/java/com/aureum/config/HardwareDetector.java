package com.aureum.config;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GLCapabilities;

public final class HardwareDetector {
    public record HardwareReport(
            int logicalCores,
            long maxHeapMb,
            String gpuVendor,
            String gpuRenderer,
            int glMajor,
            int glMinor,
            boolean supportsBufferStorage,
            boolean supportsMultiDrawIndirect,
            boolean supportsShaderDrawParameters,
            boolean supportsDirectStateAccess
    ) {
        public boolean supportsModernGL45Backend() {
            return (glMajor > 4 || (glMajor == 4 && glMinor >= 5)
                    || (glMajor == 4 && glMinor >= 3 && supportsBufferStorage && supportsMultiDrawIndirect))
                    && supportsShaderDrawParameters;
        }

        public boolean isLikelyIntegratedGpu() {
            String lower = gpuRenderer.toLowerCase();
            return lower.contains("intel")
                    || lower.contains("vega")
                    || lower.contains("radeon graphics")
                    || lower.contains("llvmpipe");
        }
    }

    private HardwareDetector() {
    }

    public static HardwareReport detect() {
        int cores = Runtime.getRuntime().availableProcessors();
        long maxHeapMb = Runtime.getRuntime().maxMemory() / (1024L * 1024L);

        GLCapabilities caps = GL.getCapabilities();
        String vendor = safeGlString(GL11.GL_VENDOR);
        String renderer = safeGlString(GL11.GL_RENDERER);
        int major = GL11.glGetInteger(GL30.GL_MAJOR_VERSION);
        int minor = GL11.glGetInteger(GL30.GL_MINOR_VERSION);

        boolean bufferStorage = caps.OpenGL44 || caps.GL_ARB_buffer_storage;
        boolean mdi = caps.OpenGL43 || caps.GL_ARB_multi_draw_indirect;
        boolean drawParams = caps.OpenGL46 || caps.GL_ARB_shader_draw_parameters;
        boolean dsa = caps.OpenGL45 || caps.GL_ARB_direct_state_access;

        return new HardwareReport(
                cores,
                maxHeapMb,
                vendor,
                renderer,
                major,
                minor,
                bufferStorage,
                mdi,
                drawParams,
                dsa
        );
    }

    private static String safeGlString(int pname) {
        String s = GL11.glGetString(pname);
        return s != null ? s : "Unknown";
    }
}
