package com.aureum.engine.pipeline;

import com.aureum.engine.culling.FrustumCuller;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class FastCloudRendererTest {
    @Test
    void emptyTextureProducesZeroVertices() {
        boolean[] empty = new boolean[FastCloudRenderer.GRID_SIZE * FastCloudRenderer.GRID_SIZE];
        FastCloudRenderer.CloudMeshData fast = FastCloudRenderer.buildCloudMesh(empty, false);
        FastCloudRenderer.CloudMeshData fancy = FastCloudRenderer.buildCloudMesh(empty, true);
        assertEquals(0, fast.totalVertices());
        assertEquals(0, fancy.totalVertices());
    }

    @Test
    void fullTextureCollapsesViaGreedyMeshingAndModularWrapCullsAllInternalSides() {
        boolean[] full = new boolean[FastCloudRenderer.GRID_SIZE * FastCloudRenderer.GRID_SIZE];
        Arrays.fill(full, true);

        FastCloudRenderer.CloudMeshData fast = FastCloudRenderer.buildCloudMesh(full, false);
        assertEquals(4, fast.bottomCount(), "Full 256x256 fast cloud tile must collapse to 1 quad (4 vertices)");
        assertEquals(0, fast.topCount());

        FastCloudRenderer.CloudMeshData fancy = FastCloudRenderer.buildCloudMesh(full, true);
        assertEquals(4, fancy.topCount());
        assertEquals(4, fancy.bottomCount());
        assertEquals(0, fancy.xSideCount(), "Modular wrap-around must cull all X side faces on a full tile");
        assertEquals(0, fancy.zSideCount(), "Modular wrap-around must cull all Z side faces on a full tile");
    }

    @Test
    void wrapEdgeCellHasNoSeamWhenOppositeEdgeIsSolid() {
        boolean[] grid = new boolean[FastCloudRenderer.GRID_SIZE * FastCloudRenderer.GRID_SIZE];
        // Solid at x=0, z=0 and x=255, z=0 -> wraps across X seam, so those two X faces must be culled
        grid[0] = true;
        grid[255] = true;

        FastCloudRenderer.CloudMeshData fancy = FastCloudRenderer.buildCloudMesh(grid, true);
        // Only 2 exposed X faces (west of x=255 and east of x=0) instead of 4
        assertEquals(8, fancy.xSideCount());
        // 1 merged 2x1 quad at bottom/top -> actually x=0 and x=255 aren't adjacent in [0..255] array, so 2 quads each
        assertEquals(8, fancy.topCount());
        assertEquals(8, fancy.bottomCount());
    }

    @Test
    void weatherCacheRefreshAndFrustumCullingBehaveAtBoundaries() {
        assertFalse(FastWeatherRenderer.shouldRefreshCache(10, 20, 10, 103, 10, 20, 10, 100));
        assertTrue(FastWeatherRenderer.shouldRefreshCache(10, 20, 10, 104, 10, 20, 10, 100));
        assertTrue(FastWeatherRenderer.shouldRefreshCache(11, 20, 10, 101, 10, 20, 10, 100));
        assertTrue(FastWeatherRenderer.shouldRefreshCache(10, 20, 5, 101, 10, 20, 10, 100));

        FrustumCuller frustum = new FrustumCuller();
        float[] identity = {
                1, 0, 0, 0,
                0, 1, 0, 0,
                0, 0, 1, 0,
                0, 0, 0, 1
        };
        frustum.setFromMatrix(identity);

        assertTrue(FastWeatherRenderer.isColumnVisible(frustum, 100, 64, 80, 200, 100.5, 70.0, 200.5));
        assertFalse(FastWeatherRenderer.isColumnVisible(frustum, 150, 64, 80, 200, 100.5, 70.0, 200.5));
    }
}
