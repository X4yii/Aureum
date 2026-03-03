package com.aureum.engine.meshing;

public final class TranslucentIndexSorter {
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
        int[] order = new int[quadCount];
        float[] distSq = new float[quadCount];

        for (int i = 0; i < quadCount; i++) {
            order[i] = i;
            float dx = centroids[i * 3] - camLocalX;
            float dy = centroids[i * 3 + 1] - camLocalY;
            float dz = centroids[i * 3 + 2] - camLocalZ;
            distSq[i] = dx * dx + dy * dy + dz * dz;
        }

        quickSortDescending(order, distSq, 0, quadCount - 1);

        int[] indices = new int[quadCount * 6];
        for (int i = 0; i < quadCount; i++) {
            int v0 = baseVertex + (order[i] * 4);
            int out = i * 6;
            indices[out] = v0;
            indices[out + 1] = v0 + 1;
            indices[out + 2] = v0 + 2;
            indices[out + 3] = v0 + 2;
            indices[out + 4] = v0 + 3;
            indices[out + 5] = v0;
        }
        return indices;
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
