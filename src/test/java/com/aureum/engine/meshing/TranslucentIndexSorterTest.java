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
}
