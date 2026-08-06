package com.aureum.engine.culling;

public final class SectionPosKey {
    @FunctionalInterface
    public interface VisibilityLookup {
        long getVisibilityMask(int chunkX, int sectionY, int chunkZ);
    }

    @FunctionalInterface
    public interface SectionConsumer {
        void accept(int chunkX, int sectionY, int chunkZ, int facingMask);
    }

    private SectionPosKey() {
    }

    public static long packKey(int chunkX, int sectionY, int chunkZ) {
        return (((long) chunkX & 0x3FFFFFFL) << 38)
                | (((long) chunkZ & 0x3FFFFFFL) << 12)
                | ((long) sectionY & 0xFFFL);
    }

    public static int unpackChunkX(long key) {
        return (int) (key >> 38);
    }

    public static int unpackChunkZ(long key) {
        return (int) ((key << 26) >> 38);
    }

    public static int unpackSectionY(long key) {
        return (int) ((key << 52) >> 52);
    }
}
