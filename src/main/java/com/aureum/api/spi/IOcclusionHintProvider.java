package com.aureum.api.spi;

/**
 * Optional provider for precomputed section occlusion/emptiness hints
 * (e.g., from a future companion server mod or world-analysis addon).
 */
public interface IOcclusionHintProvider {
    IOcclusionHintProvider NO_OP = (chunkX, sectionY, chunkZ) -> false;

    boolean isSectionKnownOccludedOrEmpty(int chunkX, int sectionY, int chunkZ);
}
