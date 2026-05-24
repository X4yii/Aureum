package com.aureum.features.dynamiclights;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OpacityVolumeGridTest {
    @Test
    void occlusionDetectsSolidWallBetweenLightAndTarget() {
        OpacityVolumeGrid grid = new OpacityVolumeGrid();
        grid.setValidBoundsForTest(0, 0, 0);

        for (int y = 5; y <= 10; y++) {
            for (int z = 5; z <= 10; z++) {
                grid.setVoxelOpacityLocal(10, y, z, OpacityVolumeGrid.SOLID_OPACITY);
            }
        }

        assertFalse(grid.isOccluded(7.5, 7.5, 7.5, 9.5, 7.5, 7.5));
        assertTrue(grid.isOccluded(7.5, 7.5, 7.5, 12.5, 7.5, 7.5));
        assertFalse(grid.isOccluded(7.5, 7.5, 7.5, 12.5, 14.5, 7.5));
    }

    @Test
    void dynamicLightManagerRespectsOcclusionAndSmoothLightQuantization() {
        DynamicLightManager manager = new DynamicLightManager();
        manager.addLight(7.5, 7.5, 7.5, 14, 0.0, 8);

        OpacityVolumeGrid grid = new OpacityVolumeGrid();
        grid.setValidBoundsForTest(0, 0, 0);
        grid.setVoxelOpacityLocal(10, 7, 7, OpacityVolumeGrid.SOLID_OPACITY);

        assertEquals(0, manager.getDynamicLightLightmapCoordAt(12.5, 7.5, 7.5, grid, true));

        int smooth = manager.getDynamicLightLightmapCoordAt(8.8, 7.5, 7.5, grid, true);
        int flat = manager.getDynamicLightLightmapCoordAt(8.8, 7.5, 7.5, grid, false);
        assertTrue(smooth > 0);
        assertEquals(0, flat & 0xF);
    }

    @Test
    void shiftOverlapPreservesWorldCoordinatesAcross3DAxes() {
        OpacityVolumeGrid grid = new OpacityVolumeGrid();
        grid.setValidBoundsForTest(10, 20, 30);
        grid.setVoxelOpacityLocal(15, 12, 18, OpacityVolumeGrid.SOLID_OPACITY);

        grid.shiftOverlap(2, 1, 3);
        grid.setValidBoundsForTest(12, 21, 33);

        assertEquals(OpacityVolumeGrid.SOLID_OPACITY, grid.getVoxelOpacityWorld(25, 32, 48));
        assertEquals(0, grid.getVoxelOpacityWorld(27, 33, 51));
    }

    @Test
    void supercoverDdaBlocksDiagonalCornerOfOneBlockThickLWall() {
        OpacityVolumeGrid grid = new OpacityVolumeGrid();
        grid.setValidBoundsForTest(0, 0, 0);

        grid.setVoxelOpacityLocal(10, 5, 10, OpacityVolumeGrid.SOLID_OPACITY);
        grid.setVoxelOpacityLocal(11, 5, 10, OpacityVolumeGrid.SOLID_OPACITY);
        grid.setVoxelOpacityLocal(10, 5, 11, OpacityVolumeGrid.SOLID_OPACITY);

        assertTrue(grid.isOccluded(11.5, 5.5, 11.5, 9.5, 5.5, 9.5));

        DynamicLightManager manager = new DynamicLightManager();
        manager.addLight(11.5, 5.5, 11.5, 14, 0.0, 8);
        assertEquals(0, manager.getDynamicLightLightmapCoordAt(9.5, 5.5, 9.5, grid, true));
    }

    @Test
    void semiTransparentBlocksAccumulateOpacityAttenuation() {
        OpacityVolumeGrid grid = new OpacityVolumeGrid();
        grid.setValidBoundsForTest(0, 0, 0);
        grid.setVoxelOpacityLocal(10, 5, 5, 3);
        grid.setVoxelOpacityLocal(11, 5, 5, 3);

        assertEquals(6, grid.computeRayOpacityAttenuation(8.5, 5.5, 5.5, 12.5, 5.5, 5.5));
        assertFalse(grid.isOccluded(8.5, 5.5, 5.5, 12.5, 5.5, 5.5));
    }
}
