package com.aureum.engine.meshing;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MeshingContractsTest {
    @Test
    void worldSliceIndexCoversFull18x18x18VolumeWithoutCollisions() {
        boolean[] seen = new boolean[WorldSlice.VOLUME];
        for (int y = -1; y <= 16; y++) {
            for (int z = -1; z <= 16; z++) {
                for (int x = -1; x <= 16; x++) {
                    int idx = WorldSlice.index(x, y, z);
                    assertTrue(idx >= 0 && idx < WorldSlice.VOLUME);
                    assertFalse(seen[idx], "Duplicate index at " + x + "," + y + "," + z);
                    seen[idx] = true;
                }
            }
        }
    }

    @Test
    void facingBucketCullsBackfacesWhenCameraIsOutsideSection() {
        int mask = FacingBucket.computeVisibleMask(32.0, 32.0, 32.0, 0, 0, 0);

        assertTrue((mask & (1 << FacingBucket.SOUTH.index)) != 0);
        assertTrue((mask & (1 << FacingBucket.EAST.index)) != 0);
        assertTrue((mask & (1 << FacingBucket.UP.index)) != 0);
        assertTrue((mask & (1 << FacingBucket.UNASSIGNED.index)) != 0);

        assertEquals(0, mask & (1 << FacingBucket.NORTH.index));
        assertEquals(0, mask & (1 << FacingBucket.WEST.index));
        assertEquals(0, mask & (1 << FacingBucket.DOWN.index));
    }

    @Test
    void facingBucketShowsAllFacesWhenCameraInsideSection() {
        int mask = FacingBucket.computeVisibleMask(8.0, 8.0, 8.0, 0, 0, 0);
        assertEquals((1 << FacingBucket.COUNT) - 1, mask);
    }
}
