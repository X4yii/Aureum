package com.aureum.engine.culling;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class SectionVisibilityTest {
    @Test
    void fullyOpaqueSectionBlocksAllFaces() {
        boolean[] opaque = new boolean[4096];
        Arrays.fill(opaque, true);
        long vis = SectionVisibility.compute(opaque, new int[4096], new boolean[4096]);
        assertEquals(SectionVisibility.NONE_VISIBLE, vis);
    }

    @Test
    void emptySectionConnectsAllFaces() {
        boolean[] opaque = new boolean[4096];
        long vis = SectionVisibility.compute(opaque, new int[4096], new boolean[4096]);
        assertEquals(SectionVisibility.ALL_VISIBLE, vis);
    }

    @Test
    void verticalWallDividesWestAndEast() {
        boolean[] opaque = new boolean[4096];
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                opaque[(y << 8) | (z << 4) | 8] = true;
            }
        }
        long vis = SectionVisibility.compute(opaque, new int[4096], new boolean[4096]);
        assertFalse(SectionVisibility.isVisible(vis, SectionVisibility.WEST, SectionVisibility.EAST));
        assertFalse(SectionVisibility.isVisible(vis, SectionVisibility.EAST, SectionVisibility.WEST));
        assertTrue(SectionVisibility.isVisible(vis, SectionVisibility.NORTH, SectionVisibility.SOUTH));
        assertTrue(SectionVisibility.isVisible(vis, SectionVisibility.UP, SectionVisibility.DOWN));
    }
}
