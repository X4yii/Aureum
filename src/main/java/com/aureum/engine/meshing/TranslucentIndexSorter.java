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
        scratch.trimIfOversized(quadCount);
        return needed;
    }

    private static final class SortScratch {
        private static final int MAX_RETAINED_QUADS = 8192;
        int[] order = new int[256];
        float[] distSq = new float[256];

        void ensureCapacity(int quads) {
            if (order.length < quads) {
                int next = Math.max(quads, order.length * 2);
                order = new int[next];
                distSq = new float[next];
            }
        }

        void trimIfOversized(int lastQuads) {
            if (order.length > MAX_RETAINED_QUADS && lastQuads < MAX_RETAINED_QUADS / 2) {
                order = new int[1024];
                distSq = new float[1024];
            }
        }
    }

    private static void quickSortDescending(int[] order, float[] distSq, int low, int high) {
        while (high - low > 15) {
            int mid = (low + high) >>> 1;
            float a = distSq[order[low]];
            float b = distSq[order[mid]];
            float c = distSq[order[high]];
            float pivot;
            if (a >= b) {
                pivot = (b >= c) ? b : Math.min(a, c);
            } else {
                pivot = (a >= c) ? a : Math.min(b, c);
            }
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
            if (j - low < high - i) {
                if (low < j) {
                    quickSortDescending(order, distSq, low, j);
                }
                low = i;
            } else {
                if (i < high) {
                    quickSortDescending(order, distSq, i, high);
                }
                high = j;
            }
        }
        for (int i = low + 1; i <= high; i++) {
            int key = order[i];
            float keyDist = distSq[key];
            int j = i - 1;
            while (j >= low && distSq[order[j]] < keyDist) {
                order[j + 1] = order[j];
                j--;
            }
            order[j + 1] = key;
        }
    }
}
