package com.aureum.api.spi;

public interface IOcclusionHintProvider {
    IOcclusionHintProvider NO_OP = (chunkX, sectionY, chunkZ) -> false;

    boolean isSectionKnownOccludedOrEmpty(int chunkX, int sectionY, int chunkZ);
}
