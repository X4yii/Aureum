package com.aureum.engine.meshing;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TranslucentIndexSorterTest {
    @Test
    void sortsQuadsFarthestToNearestBackToFront() {
        float[] centroids = {
                0f, 0f, 2f,
                0f, 0f, 10f,
                0f, 0f, 5f
        };
        int[] indices = TranslucentIndexSorter.sortQuadIndices(centroids, 0f, 0f, 0f, 100);
        assertEquals(18, indices.length);

        assertEquals(104, indices[0]);
        assertEquals(108, indices[6]);
        assertEquals(100, indices[12]);
    }

    @Test
    void handlesEmptySingleQuadAndTooSmallOutputBuffer() {
        assertEquals(0, TranslucentIndexSorter.sortQuadIndices(null, 0f, 0f, 0f, 0).length);
        assertEquals(0, TranslucentIndexSorter.sortQuadIndices(new float[0], 0f, 0f, 0f, 0).length);
        assertEquals(0, TranslucentIndexSorter.sortQuadIndices(new float[]{1f, 2f}, 0f, 0f, 0f, 0).length);

        int[] single = TranslucentIndexSorter.sortQuadIndices(new float[]{1f, 2f, 3f}, 1f, 2f, 3f, 40);
        assertArrayEquals(new int[]{40, 41, 42, 42, 43, 40}, single);

        assertThrows(IllegalArgumentException.class, () ->
                TranslucentIndexSorter.sortQuadIndicesInto(new float[]{0f, 0f, 0f, 1f, 1f, 1f}, 0f, 0f, 0f, 0, new int[6]));
    }

    @Test
    void growsScratchBeyondInitialCapacityAndSortsNegativeCoordsWithZeroDist() {
        int quadCount = 1025;
        float[] centroids = new float[quadCount * 3];
        float camX = -10000f;
        float camY = -64f;
        float camZ = -10000f;
        for (int i = 0; i < quadCount; i++) {
            centroids[i * 3] = camX + (i % 37);
            centroids[i * 3 + 1] = camY;
            centroids[i * 3 + 2] = camZ + ((i * 7) % 53);
        }
        // Force exact zero-distance centroid at index 500
        centroids[500 * 3] = camX;
        centroids[500 * 3 + 1] = camY;
        centroids[500 * 3 + 2] = camZ;

        int[] out = new int[quadCount * 6];
        int written = TranslucentIndexSorter.sortQuadIndicesInto(centroids, camX, camY, camZ, 1000, out);
        assertEquals(quadCount * 6, written);

        float prevDistSq = Float.POSITIVE_INFINITY;
        for (int i = 0; i < quadCount; i++) {
            int quadIdx = (out[i * 6] - 1000) / 4;
            float dx = centroids[quadIdx * 3] - camX;
            float dy = centroids[quadIdx * 3 + 1] - camY;
            float dz = centroids[quadIdx * 3 + 2] - camZ;
            float d2 = dx * dx + dy * dy + dz * dz;
            assertTrue(d2 <= prevDistSq + 1e-4f, "Expected non-increasing distance at sorted pos " + i);
            prevDistSq = d2;
        }
        assertEquals(0.0f, prevDistSq, 1e-6f);
    }
}
