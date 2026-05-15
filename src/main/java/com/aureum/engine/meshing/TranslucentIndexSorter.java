package com.aureum.engine.meshing;

public final class TranslucentIndexSorter {
    private static final ThreadLocal<SortScratch> SCRATCH = ThreadLocal.withInitial(SortScratch::new);

    private TranslucentIndexSorter() {
    }

    public static int[] sortQuadIndices(
            float[] centroids,
            float camLocalX, float camLocalY, float camLocalZ,
            int baseVertex
    ) {
        if (centroids == null || centroids.length < 3) {
            return new int[0];
        }
        int quadCount = centroids.length / 3;
        int[] indices = new int[quadCount * 6];
        sortQuadIndicesInto(centroids, camLocalX, camLocalY, camLocalZ, baseVertex, indices);
        return indices;
    }

    /**
     * Sorts quads back-to-front into {@code outIndices} (must have length {@code >= (centroids.length / 3) * 6})
     * using thread-local scratch buffers to avoid per-frame allocations.
     */
    public static int sortQuadIndicesInto(
            float[] centroids,
            float camLocalX, float camLocalY, float camLocalZ,
            int baseVertex,
            int[] outIndices
    ) {
        if (centroids == null || centroids.length < 3) {
            return 0;
        }
        int quadCount = centroids.length / 3;
        int needed = quadCount * 6;
        if (outIndices == null || outIndices.length < needed) {
            throw new IllegalArgumentException("outIndices too small: need " + needed);
        }
        if (quadCount == 1) {
            outIndices[0] = baseVertex;
            outIndices[1] = baseVertex + 1;
            outIndices[2] = baseVertex + 2;
            outIndices[3] = baseVertex + 2;
            outIndices[4] = baseVertex + 3;
            outIndices[5] = baseVertex;
            return 6;
        }

        SortScratch scratch = SCRATCH.get();
        scratch.ensureCapacity(quadCount);
        int[] order = scratch.order;
        float[] distSq = scratch.distSq;

        for (int i = 0; i < quadCount; i++) {
            order[i] = i;
            float dx = centroids[i * 3] - camLocalX;
            float dy = centroids[i * 3 + 1] - camLocalY;
            float dz = centroids[i * 3 + 2] - camLocalZ;
            distSq[i] = dx * dx + dy * dy + dz * dz;
        }

        quickSortDescending(order, distSq, 0, quadCount - 1);

        for (int i = 0; i < quadCount; i++) {
            int v0 = baseVertex + (order[i] * 4);
            int out = i * 6;
            outIndices[out] = v0;
            outIndices[out + 1] = v0 + 1;
            outIndices[out + 2] = v0 + 2;
            outIndices[out + 3] = v0 + 2;
            outIndices[out + 4] = v0 + 3;
            outIndices[out + 5] = v0;
        }
        return needed;
    }

    private static final class SortScratch {
        int[] order = new int[256];
        float[] distSq = new float[256];

        void ensureCapacity(int quads) {
            if (order.length < quads) {
                int next = Math.max(quads, order.length * 2);
                order = new int[next];
                distSq = new float[next];
            }
        }
    }

    private static void quickSortDescending(int[] order, float[] distSq, int low, int high) {
        if (low >= high) {
            return;
        }
        float pivot = distSq[order[(low + high) >>> 1]];
        int i = low;
        int j = high;
        while (i <= j) {
            while (distSq[order[i]] > pivot) i++;
            while (distSq[order[j]] < pivot) j--;
            if (i <= j) {
                int tmp = order[i];
                order[i] = order[j];
                order[j] = tmp;
                i++;
                j--;
            }
        }
        if (low < j) quickSortDescending(order, distSq, low, j);
        if (i < high) quickSortDescending(order, distSq, i, high);
    }
}
