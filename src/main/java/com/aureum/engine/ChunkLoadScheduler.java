package com.aureum.engine;

import com.aureum.config.EngineConfig;

import java.util.Arrays;

public final class ChunkLoadScheduler {
    public static final int MAX_RADIAL_RADIUS = EngineConstants.MAX_RENDER_DISTANCE;
    public static final float NEIGHBOR_SCORE_PENALTY = 1024.0f;
    public static final float DEFAULT_FOV_BIAS_STRENGTH = EngineConfig.DEFAULT_CHUNK_FOV_BIAS;
    public static final float DEFAULT_VERTICAL_WEIGHT = EngineConfig.DEFAULT_CHUNK_VERTICAL_WEIGHT;
    private static final int INITIAL_CAPACITY = 4096;
    private static final long MAX_SAFE_CHUNK_DELTA = 46340L;
    private static final ThreadLocal<ChunkPriorityContext> SCRATCH_CONTEXT = ThreadLocal.withInitial(ChunkPriorityContext::new);

    @FunctionalInterface
    public interface RadialChunkPredicate {
        boolean test(int chunkX, int chunkZ);
    }

    public static int chunkRing(int cx, int cz, int camCx, int camCz) {
        long adx = Math.abs((long) cx - (long) camCx);
        long adz = Math.abs((long) cz - (long) camCz);
        long ring = Math.max(adx, adz);
        return ring >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) ring;
    }

    public static int chunkDistSq(int cx, int cz, int camCx, int camCz) {
        long adx = Math.abs((long) cx - (long) camCx);
        long adz = Math.abs((long) cz - (long) camCz);
        if (adx > MAX_SAFE_CHUNK_DELTA || adz > MAX_SAFE_CHUNK_DELTA) {
            return Integer.MAX_VALUE;
        }
        long d2 = adx * adx + adz * adz;
        return d2 >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) d2;
    }

    public static boolean forEachRingChunk(int centerCx, int centerCz, int ring, RadialChunkPredicate predicate) {
        if (ring <= 0) {
            return predicate.test(centerCx, centerCz);
        }
        for (int dx = -ring; dx <= ring; dx++) {
            if (!predicate.test(centerCx + dx, centerCz - ring)) {
                return false;
            }
        }
        for (int dz = -ring + 1; dz <= ring; dz++) {
            if (!predicate.test(centerCx + ring, centerCz + dz)) {
                return false;
            }
        }
        for (int dx = ring - 1; dx >= -ring; dx--) {
            if (!predicate.test(centerCx + dx, centerCz + ring)) {
                return false;
            }
        }
        for (int dz = ring - 1; dz >= -ring + 1; dz--) {
            if (!predicate.test(centerCx - ring, centerCz + dz)) {
                return false;
            }
        }
        return true;
    }

    public static float computePriorityScore(
            double camX, double camY, double camZ,
            double lookX, double lookY, double lookZ,
            int chunkX, int sectionY, int chunkZ
    ) {
        return computePriorityScore(
                camX, camY, camZ,
                lookX, lookY, lookZ,
                chunkX, sectionY, chunkZ,
                DEFAULT_FOV_BIAS_STRENGTH,
                DEFAULT_VERTICAL_WEIGHT
        );
    }

    public static float computePriorityScore(
            double camX, double camY, double camZ,
            double lookX, double lookY, double lookZ,
            int chunkX, int sectionY, int chunkZ,
            double fovBiasStrength,
            double verticalWeight
    ) {
        ChunkPriorityContext ctx = SCRATCH_CONTEXT.get();
        ctx.configure(camX, camY, camZ, lookX, lookY, lookZ, fovBiasStrength, verticalWeight);
        return ctx.scoreSection(chunkX, sectionY, chunkZ);
    }

    public static float computeDistanceScore(
            double camX, double camY, double camZ,
            int chunkX, int sectionY, int chunkZ,
            double verticalWeight
    ) {
        ChunkPriorityContext ctx = SCRATCH_CONTEXT.get();
        ctx.configure(camX, camY, camZ, 0.0, 0.0, 0.0, 0.0, verticalWeight);
        return ctx.scoreDistanceOnly(chunkX, sectionY, chunkZ);
    }

    public static void writeLookVectorFromAngles(float yawDeg, float pitchDeg, double[] out) {
        double yawRad = Math.toRadians(yawDeg);
        double pitchRad = Math.toRadians(pitchDeg);
        double cosPitch = Math.cos(pitchRad);
        out[0] = -Math.sin(yawRad) * cosPitch;
        out[1] = -Math.sin(pitchRad);
        out[2] = Math.cos(yawRad) * cosPitch;
    }

    public static double[] lookVectorFromAngles(float yawDeg, float pitchDeg) {
        double[] out = new double[3];
        writeLookVectorFromAngles(yawDeg, pitchDeg, out);
        return out;
    }

    private long[] keys = new long[INITIAL_CAPACITY];
    private float[] scores = new float[INITIAL_CAPACITY];
    private int[] order = new int[INITIAL_CAPACITY];
    private int count = 0;

    public void clear() {
        count = 0;
    }

    public void addCandidate(long key, float score) {
        if (count == keys.length) {
            int next = keys.length * 2;
            keys = Arrays.copyOf(keys, next);
            scores = Arrays.copyOf(scores, next);
            order = Arrays.copyOf(order, next);
        }
        order[count] = count;
        keys[count] = key;
        scores[count] = score;
        count++;
    }

    public int size() {
        return count;
    }

    public void sortByScoreAscending() {
        if (count <= 1) {
            return;
        }
        quickSort(0, count - 1);
    }

    public long getSortedKey(int sortedIndex) {
        return keys[order[sortedIndex]];
    }

    public float getSortedScore(int sortedIndex) {
        return scores[order[sortedIndex]];
    }

    private void quickSort(int low, int high) {
        while (high - low > 15) {
            int mid = (low + high) >>> 1;
            float a = scores[order[low]];
            float b = scores[order[mid]];
            float c = scores[order[high]];
            float pivot = medianOfThree(a, b, c);
            int i = low;
            int j = high;
            while (i <= j) {
                while (Float.compare(scores[order[i]], pivot) < 0) {
                    i++;
                }
                while (Float.compare(scores[order[j]], pivot) > 0) {
                    j--;
                }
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
                    quickSort(low, j);
                }
                low = i;
            } else {
                if (i < high) {
                    quickSort(i, high);
                }
                high = j;
            }
        }
        for (int i = low + 1; i <= high; i++) {
            int key = order[i];
            float keyScore = scores[key];
            int j = i - 1;
            while (j >= low && Float.compare(scores[order[j]], keyScore) > 0) {
                order[j + 1] = order[j];
                j--;
            }
            order[j + 1] = key;
        }
    }

    private static float medianOfThree(float a, float b, float c) {
        if (Float.compare(a, b) <= 0) {
            if (Float.compare(b, c) <= 0) {
                return b;
            }
            return Float.compare(a, c) >= 0 ? a : c;
        }
        if (Float.compare(a, c) <= 0) {
            return a;
        }
        return Float.compare(b, c) >= 0 ? b : c;
    }
}
