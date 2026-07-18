package com.aureum.config;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GLCapabilities;

import java.util.Locale;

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
            boolean supportsDirectStateAccess,
            boolean hasArbDrawParametersExtension,
            boolean supportsComputeShader,
            boolean compatibilityProfile
    ) {
        public HardwareReport(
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
            this(
                    logicalCores, maxHeapMb, gpuVendor, gpuRenderer, glMajor, glMinor,
                    supportsBufferStorage, supportsMultiDrawIndirect, supportsShaderDrawParameters,
                    supportsDirectStateAccess, supportsShaderDrawParameters,
                    glMajor > 4 || (glMajor == 4 && glMinor >= 3),
                    true
            );
        }

        public boolean supportsModernMdiBackend() {
            return (glMajor > 4 || (glMajor == 4 && glMinor >= 3))
                    && compatibilityProfile
                    && supportsBufferStorage
                    && supportsMultiDrawIndirect
                    && supportsShaderDrawParameters
                    && supportsComputeShader;
        }

        public boolean isLikelyIntegratedGpu() {
            String lower = gpuRenderer.toLowerCase(Locale.ROOT);
            if (lower.contains("arc") || lower.contains("rx vega") || lower.contains("vega 56")
                    || lower.contains("vega 64") || lower.contains("radeon vii")) {
                return false;
            }
            return lower.contains("intel")
                    || lower.contains("iris")
                    || lower.contains("uhd")
                    || lower.contains("hd graphics")
                    || lower.contains("vega")
                    || lower.contains("radeon graphics")
                    || lower.contains("llvmpipe")
                    || lower.contains("virgl")
                    || lower.contains("apple");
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

        int major = 0;
        int minor = 0;
        if (caps.OpenGL30) {
            major = GL11.glGetInteger(GL30.GL_MAJOR_VERSION);
            minor = GL11.glGetInteger(GL30.GL_MINOR_VERSION);
        } else {
            String ver = safeGlString(GL11.GL_VERSION);
            int[] parsed = parseGlVersion(ver);
            major = parsed[0];
            minor = parsed[1];
        }
        while (GL11.glGetError() != GL11.GL_NO_ERROR) {
        }

        boolean compatibilityProfile = true;
        if (caps.OpenGL32) {
            int mask = GL11.glGetInteger(GL32.GL_CONTEXT_PROFILE_MASK);
            while (GL11.glGetError() != GL11.GL_NO_ERROR) {
            }
            if (mask != 0) {
                compatibilityProfile = (mask & GL32.GL_CONTEXT_COMPATIBILITY_PROFILE_BIT) != 0;
            }
        }

        boolean bufferStorage = caps.OpenGL44 || caps.GL_ARB_buffer_storage;
        boolean mdi = caps.OpenGL43 || caps.GL_ARB_multi_draw_indirect;
        boolean arbDrawParams = caps.GL_ARB_shader_draw_parameters;
        boolean drawParams = caps.OpenGL46 || arbDrawParams;
        boolean dsa = caps.OpenGL45 || caps.GL_ARB_direct_state_access;
        boolean compute = caps.OpenGL43 || caps.GL_ARB_compute_shader;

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
                dsa,
                arbDrawParams,
                compute,
                compatibilityProfile
        );
    }

    private static int[] parseGlVersion(String version) {
        int[] out = {0, 0};
        if (version == null || version.isEmpty()) {
            return out;
        }
        String token = version.split("\\s+")[0];
        String[] parts = token.split("\\.");
        try {
            if (parts.length >= 1) {
                out[0] = Integer.parseInt(parts[0]);
            }
            if (parts.length >= 2) {
                out[1] = Integer.parseInt(parts[1]);
            }
        } catch (NumberFormatException ignored) {
        }
        return out;
    }

    private static String safeGlString(int pname) {
        String s = GL11.glGetString(pname);
        return s != null ? s : "Unknown";
    }
}
