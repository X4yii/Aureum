package com.aureum.config.hardware;

public record GpuLimits(
        String glVersionString,
        String glslVersionString,
        int maxTextureSize,
        int max3DTextureSize,
        int maxSsboBindings,
        int maxUboBindings,
        int maxTextureImageUnits,
        int maxComputeWorkGroupInvocations,
        int maxComputeWorkGroupSizeX,
        int maxComputeSharedMemoryBytes,
        float maxAnisotropy
) {
    public static final GpuLimits UNKNOWN = new GpuLimits(
            "Unknown", "Unknown",
            0, 0, 0, 0, 0, 0, 0, 0, 1.0f
    );

    public GpuLimits {
        glVersionString = (glVersionString == null || glVersionString.isBlank()) ? "Unknown" : glVersionString.trim();
        glslVersionString = (glslVersionString == null || glslVersionString.isBlank()) ? "Unknown" : glslVersionString.trim();
        maxTextureSize = Math.max(0, maxTextureSize);
        max3DTextureSize = Math.max(0, max3DTextureSize);
        maxSsboBindings = Math.max(0, maxSsboBindings);
        maxUboBindings = Math.max(0, maxUboBindings);
        maxTextureImageUnits = Math.max(0, maxTextureImageUnits);
        maxComputeWorkGroupInvocations = Math.max(0, maxComputeWorkGroupInvocations);
        maxComputeWorkGroupSizeX = Math.max(0, maxComputeWorkGroupSizeX);
        maxComputeSharedMemoryBytes = Math.max(0, maxComputeSharedMemoryBytes);
        maxAnisotropy = (Float.isFinite(maxAnisotropy) && maxAnisotropy >= 1.0f) ? maxAnisotropy : 1.0f;
    }
}
