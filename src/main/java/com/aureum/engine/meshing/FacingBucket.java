package com.aureum.engine.meshing;

public enum FacingBucket {
    NORTH(0),
    SOUTH(1),
    WEST(2),
    EAST(3),
    DOWN(4),
    UP(5),
    UNASSIGNED(6);

    public static final int COUNT = 7;

    public final int index;

    FacingBucket(int index) {
        this.index = index;
    }

    public static int computeVisibleMask(double camX, double camY, double camZ, int chunkX, int sectionY, int chunkZ) {
        double minX = chunkX << 4;
        double minY = sectionY << 4;
        double minZ = chunkZ << 4;
        double maxX = minX + 16.0;
        double maxY = minY + 16.0;
        double maxZ = minZ + 16.0;

        double margin = 0.5;
        int mask = 1 << UNASSIGNED.index;
        if (camZ <= maxZ + margin) mask |= (1 << NORTH.index);
        if (camZ >= minZ - margin) mask |= (1 << SOUTH.index);
        if (camX <= maxX + margin) mask |= (1 << WEST.index);
        if (camX >= minX - margin) mask |= (1 << EAST.index);
        if (camY <= maxY + margin) mask |= (1 << DOWN.index);
        if (camY >= minY - margin) mask |= (1 << UP.index);
        return mask;
    }
}
