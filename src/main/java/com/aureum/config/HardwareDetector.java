package com.aureum.config;

import com.aureum.config.hardware.CpuProbe;
import com.aureum.config.hardware.CpuProfile;
import com.aureum.config.hardware.GpuLimits;
import com.aureum.config.hardware.HardwareTier;
import com.aureum.config.hardware.MemoryProfile;
import org.lwjgl.opengl.EXTTextureFilterAnisotropic;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL46;
import org.lwjgl.opengl.GLCapabilities;

import java.lang.management.ManagementFactory;

public final class HardwareDetector {
    public static final int GL_GPU_MEMORY_INFO_DEDICATED_VIDMEM_NVX = 0x9047;
    public static final int GL_VBO_FREE_MEMORY_ATI = 0x87FB;
    private static final int MAX_GL_ERROR_DRAIN = 16;

    public enum VramSource {
        NONE,
        DEDICATED,
        FREE_POOL
    }

    private record VramReading(long vramMb, VramSource source) {
    }

    public record HardwareReport(
            CpuProfile cpu,
            MemoryProfile memory,
            long detectedVramMb,
            VramSource vramSource,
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
            boolean supportsShaderStorageBuffer,
            boolean compatibilityProfile,
            boolean supportsIndirectParameters,
            GpuLimits gpuLimits,
            HardwareTier.GpuClass gpuClass,
            HardwareTier tier
    ) {
        public HardwareReport {
            cpu = cpu != null ? cpu : CpuProfile.unknown(1);
            memory = memory != null ? memory : new MemoryProfile(0L, 0L, 0L, 0L);
            detectedVramMb = Math.max(0L, detectedVramMb);
            vramSource = detectedVramMb > 0L
                    ? (vramSource != null && vramSource != VramSource.NONE ? vramSource : VramSource.DEDICATED)
                    : VramSource.NONE;
            gpuVendor = (gpuVendor == null || gpuVendor.isBlank()) ? "Unknown" : gpuVendor;
            gpuRenderer = (gpuRenderer == null || gpuRenderer.isBlank()) ? "Unknown" : gpuRenderer;
            gpuLimits = gpuLimits != null ? gpuLimits : GpuLimits.UNKNOWN;
            gpuClass = gpuClass != null ? gpuClass : HardwareTier.classifyGpu(gpuRenderer, detectedVramMb, cpu, memory);
            tier = tier != null ? tier : HardwareTier.classifyTier(gpuClass, cpu, memory);
        }

        public static HardwareReport create(
                CpuProfile cpu,
                MemoryProfile memory,
                long detectedVramMb,
                VramSource vramSource,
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
                boolean supportsShaderStorageBuffer,
                boolean compatibilityProfile,
                boolean supportsIndirectParameters,
                GpuLimits gpuLimits
        ) {
            HardwareTier.GpuClass cls = HardwareTier.classifyGpu(gpuRenderer, detectedVramMb, cpu, memory);
            HardwareTier resolvedTier = HardwareTier.classifyTier(cls, cpu, memory);
            return new HardwareReport(
                    cpu, memory, detectedVramMb, vramSource, gpuVendor, gpuRenderer,
                    glMajor, glMinor,
                    supportsBufferStorage, supportsMultiDrawIndirect, supportsShaderDrawParameters,
                    supportsDirectStateAccess, hasArbDrawParametersExtension,
                    supportsComputeShader, supportsShaderStorageBuffer,
                    compatibilityProfile, supportsIndirectParameters,
                    gpuLimits, cls, resolvedTier
            );
        }

        public int logicalCores() {
            return cpu.logicalThreads();
        }

        public long maxHeapMb() {
            return memory.jvmMaxHeapMb();
        }

        public long systemRamMb() {
            return memory.systemTotalMb();
        }

        public boolean supportsModernMdiBackend() {
            return (glMajor > 4 || (glMajor == 4 && glMinor >= 3))
                    && compatibilityProfile
                    && supportsMultiDrawIndirect
                    && supportsShaderStorageBuffer;
        }

        public boolean isLikelyIntegratedGpu() {
            return gpuClass.isIntegratedOrSoftware();
        }

        public boolean isHighEndDiscreteGpu() {
            return gpuClass == HardwareTier.GpuClass.DISCRETE_HIGH;
        }
    }

    private HardwareDetector() {
    }

    public static HardwareReport detect() {
        CpuProfile cpu = CpuProbe.detect();
        MemoryProfile memory = detectMemory();

        GLCapabilities caps = GL.getCapabilities();
        drainGlErrors();
        String vendor = safeGlString(GL11.GL_VENDOR);
        String renderer = safeGlString(GL11.GL_RENDERER);
        String glVersionStr = safeGlString(GL11.GL_VERSION);
        String glslVersionStr = caps.OpenGL20 ? safeGlString(GL20.GL_SHADING_LANGUAGE_VERSION) : "Unknown";
        VramReading vram = detectVram(caps);

        int major = 0;
        int minor = 0;
        if (caps.OpenGL30) {
            major = safeGlInt(GL30.GL_MAJOR_VERSION, 0);
            minor = safeGlInt(GL30.GL_MINOR_VERSION, 0);
        }
        if (major == 0) {
            int[] parsed = parseGlVersion(glVersionStr);
            major = parsed[0];
            minor = parsed[1];
        }

        boolean compatibilityProfile = true;
        if (caps.OpenGL32) {
            int mask = safeGlInt(GL32.GL_CONTEXT_PROFILE_MASK, 0);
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
        boolean ssbo = caps.OpenGL43 || caps.GL_ARB_shader_storage_buffer_object;
        boolean indirectParams = caps.OpenGL46 || caps.GL_ARB_indirect_parameters;

        GpuLimits limits = detectGpuLimits(caps, glVersionStr, glslVersionStr, compute, ssbo);

        return HardwareReport.create(
                cpu,
                memory,
                vram.vramMb(),
                vram.source(),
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
                ssbo,
                compatibilityProfile,
                indirectParams,
                limits
        );
    }

    private static MemoryProfile detectMemory() {
        Runtime rt = Runtime.getRuntime();
        long maxHeapMb = rt.maxMemory() / (1024L * 1024L);
        long allocMb = rt.totalMemory() / (1024L * 1024L);
        long totalRamMb = Math.max(maxHeapMb, 2048L);
        long availRamMb = 0L;
        try {
            var bean = ManagementFactory.getOperatingSystemMXBean();
            if (bean instanceof com.sun.management.OperatingSystemMXBean sunBean) {
                long totalBytes = sunBean.getTotalMemorySize();
                if (totalBytes > 0L) {
                    totalRamMb = totalBytes / (1024L * 1024L);
                }
                long freeBytes = sunBean.getFreeMemorySize();
                if (freeBytes > 0L) {
                    availRamMb = freeBytes / (1024L * 1024L);
                }
            }
        } catch (Throwable ignored) {
        }
        return new MemoryProfile(totalRamMb, availRamMb, maxHeapMb, allocMb);
    }

    private static GpuLimits detectGpuLimits(
            GLCapabilities caps,
            String glVersionStr,
            String glslVersionStr,
            boolean compute,
            boolean ssbo
    ) {
        int maxTex = safeGlInt(GL11.GL_MAX_TEXTURE_SIZE, 0);
        int max3D = caps.OpenGL12 ? safeGlInt(GL12.GL_MAX_3D_TEXTURE_SIZE, 0) : 0;
        int maxSsbo = ssbo ? safeGlInt(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS, 0) : 0;
        int maxUbo = caps.OpenGL31 ? safeGlInt(GL31.GL_MAX_UNIFORM_BUFFER_BINDINGS, 0) : 0;
        int maxTexUnits = caps.OpenGL20 ? safeGlInt(GL20.GL_MAX_TEXTURE_IMAGE_UNITS, 0) : 0;
        int maxWgInvoc = compute ? safeGlInt(GL43.GL_MAX_COMPUTE_WORK_GROUP_INVOCATIONS, 0) : 0;
        int maxWgSizeX = compute ? safeGlIntIndexed(GL43.GL_MAX_COMPUTE_WORK_GROUP_SIZE, 0, 0) : 0;
        int maxSharedMem = compute ? safeGlInt(GL43.GL_MAX_COMPUTE_SHARED_MEMORY_SIZE, 0) : 0;
        float maxAniso = 1.0f;
        if (caps.OpenGL46) {
            maxAniso = safeGlFloat(GL46.GL_MAX_TEXTURE_MAX_ANISOTROPY, 1.0f);
        } else if (caps.GL_EXT_texture_filter_anisotropic) {
            maxAniso = safeGlFloat(EXTTextureFilterAnisotropic.GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT, 1.0f);
        }
        return new GpuLimits(
                glVersionStr,
                glslVersionStr,
                maxTex,
                max3D,
                maxSsbo,
                maxUbo,
                maxTexUnits,
                maxWgInvoc,
                maxWgSizeX,
                maxSharedMem,
                maxAniso
        );
    }

    private static int safeGlInt(int pname, int fallback) {
        try {
            drainGlErrors();
            int val = GL11.glGetInteger(pname);
            int err = GL11.glGetError();
            drainGlErrors();
            return err == GL11.GL_NO_ERROR ? val : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static int safeGlIntIndexed(int pname, int index, int fallback) {
        try {
            drainGlErrors();
            int val = GL30.glGetIntegeri(pname, index);
            int err = GL11.glGetError();
            drainGlErrors();
            return err == GL11.GL_NO_ERROR ? val : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static float safeGlFloat(int pname, float fallback) {
        try {
            drainGlErrors();
            float val = GL11.glGetFloat(pname);
            int err = GL11.glGetError();
            drainGlErrors();
            return err == GL11.GL_NO_ERROR && Float.isFinite(val) ? val : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static void drainGlErrors() {
        for (int i = 0; i < MAX_GL_ERROR_DRAIN && GL11.glGetError() != GL11.GL_NO_ERROR; i++) {
        }
    }

    private static VramReading detectVram(GLCapabilities caps) {
        try {
            if (caps.GL_NVX_gpu_memory_info) {
                drainGlErrors();
                int kb = GL11.glGetInteger(GL_GPU_MEMORY_INFO_DEDICATED_VIDMEM_NVX);
                int err = GL11.glGetError();
                drainGlErrors();
                if (err == GL11.GL_NO_ERROR && kb > 0) {
                    return new VramReading(kb / 1024L, VramSource.DEDICATED);
                }
            }
            if (caps.GL_ATI_meminfo) {
                drainGlErrors();
                int[] info = new int[4];
                GL11.glGetIntegerv(GL_VBO_FREE_MEMORY_ATI, info);
                int err = GL11.glGetError();
                drainGlErrors();
                if (err == GL11.GL_NO_ERROR && info[0] > 0) {
                    return new VramReading(info[0] / 1024L, VramSource.FREE_POOL);
                }
            }
        } catch (Throwable ignored) {
        }
        return new VramReading(0L, VramSource.NONE);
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
