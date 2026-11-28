package com.aureum.engine;

import com.aureum.engine.culling.SectionPosKey;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import java.util.Arrays;

public final class ChunkLoadScheduler {
    public static final int MAX_RADIAL_RADIUS = EngineConstants.MAX_RENDER_DISTANCE;
    private static final double FOV_BIAS_STRENGTH = 0.25;
    private static final int INITIAL_CAPACITY = 4096;

    private static final int[] RADIAL_DX;
    private static final int[] RADIAL_DZ;
    private static final int[] RADIAL_DIST_SQ;

    static {
        int diameter = MAX_RADIAL_RADIUS * 2 + 1;
        int total = diameter * diameter;
        Integer[] indices = new Integer[total];
        int[] dxTmp = new int[total];
        int[] dzTmp = new int[total];
        int[] d2Tmp = new int[total];
        int idx = 0;
        for (int dz = -MAX_RADIAL_RADIUS; dz <= MAX_RADIAL_RADIUS; dz++) {
            for (int dx = -MAX_RADIAL_RADIUS; dx <= MAX_RADIAL_RADIUS; dx++) {
                indices[idx] = idx;
                dxTmp[idx] = dx;
                dzTmp[idx] = dz;
                d2Tmp[idx] = dx * dx + dz * dz;
                idx++;
            }
        }
        Arrays.sort(indices, (a, b) -> Integer.compare(d2Tmp[a], d2Tmp[b]));
        RADIAL_DX = new int[total];
        RADIAL_DZ = new int[total];
        RADIAL_DIST_SQ = new int[total];
        for (int i = 0; i < total; i++) {
            int src = indices[i];
            RADIAL_DX[i] = dxTmp[src];
            RADIAL_DZ[i] = dzTmp[src];
            RADIAL_DIST_SQ[i] = d2Tmp[src];
        }
    }

    @FunctionalInterface
    public interface RadialChunkConsumer {
        void accept(int chunkX, int chunkZ);
    }

    @FunctionalInterface
    public interface RadialChunkPredicate {
        boolean test(int chunkX, int chunkZ);
    }

    public static void forEachRadialChunk(int centerCx, int centerCz, int radius, RadialChunkConsumer consumer) {
        forEachRadialChunkWhile(centerCx, centerCz, radius, (cx, cz) -> {
            consumer.accept(cx, cz);
            return true;
        });
    }

    public static boolean forEachRadialChunkWhile(int centerCx, int centerCz, int radius, RadialChunkPredicate predicate) {
        int r = Math.max(1, Math.min(MAX_RADIAL_RADIUS, radius));
        int maxDistSq = 2 * r * r;
        for (int i = 0; i < RADIAL_DX.length; i++) {
            if (RADIAL_DIST_SQ[i] > maxDistSq) {
                break;
            }
            int dx = RADIAL_DX[i];
            int dz = RADIAL_DZ[i];
            if (Math.abs(dx) <= r && Math.abs(dz) <= r) {
                if (!predicate.test(centerCx + dx, centerCz + dz)) {
                    return false;
                }
            }
        }
        return true;
    }

    public static int chunkRing(int cx, int cz, int camCx, int camCz) {
        return Math.max(Math.abs(cx - camCx), Math.abs(cz - camCz));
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

    public static double computeRingPriorityScore(
            int ring,
            double camX, double camY, double camZ,
            double lookX, double lookY, double lookZ,
            int chunkX, int sectionY, int chunkZ
    ) {
        double withinRing = computePriorityScore(camX, camY, camZ, lookX, lookY, lookZ, chunkX, sectionY, chunkZ);
        return ring * 1_000_000.0 + Math.min(999_999.0, withinRing);
    }

    public static int scanRadialWindow(
            int centerCx, int centerCz, int radius,
            int startCursor, int maxSteps,
            RadialChunkPredicate predicate
    ) {
        int r = Math.max(1, Math.min(MAX_RADIAL_RADIUS, radius));
        int maxDistSq = 2 * r * r;
        int len = RADIAL_DX.length;
        int idx = (startCursor >= 0 && startCursor < len) ? startCursor : 0;
        int visited = 0;
        while (visited < maxSteps) {
            if (idx >= len || RADIAL_DIST_SQ[idx] > maxDistSq) {
                idx = 0;
                if (visited > 0) {
                    break;
                }
            }
            int dx = RADIAL_DX[idx];
            int dz = RADIAL_DZ[idx];
            idx++;
            if (Math.abs(dx) <= r && Math.abs(dz) <= r) {
                visited++;
                if (!predicate.test(centerCx + dx, centerCz + dz)) {
                    break;
                }
            }
        }
        return idx;
    }

    private long[] keys = new long[INITIAL_CAPACITY];
    private double[] scores = new double[INITIAL_CAPACITY];
    private int[] order = new int[INITIAL_CAPACITY];
    private int count = 0;

    public void clear() {
        count = 0;
    }

    public void addCandidate(long key, double score) {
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

    public double getSortedScore(int sortedIndex) {
        return scores[order[sortedIndex]];
    }

    public static double computePriorityScore(
            double camX, double camY, double camZ,
            double lookX, double lookY, double lookZ,
            int chunkX, int sectionY, int chunkZ
    ) {
        double dx = ((chunkX << 4) + 8.0) - camX;
        double dy = ((sectionY << 4) + 8.0) - camY;
        double dz = ((chunkZ << 4) + 8.0) - camZ;
        double realDistSq = dx * dx + dy * dy + dz * dz;
        if (realDistSq < 1e-4) {
            return 0.0;
        }
        double weightedDy = dy * 0.25;
        double columnDistSq = dx * dx + dz * dz + weightedDy * weightedDy;
        double invLen = 1.0 / Math.sqrt(realDistSq);
        double dot = (dx * lookX + dy * lookY + dz * lookZ) * invLen;
        double clampedDot = Math.max(0.0, Math.min(1.0, dot));
        double fovFactor = 1.0 - FOV_BIAS_STRENGTH * clampedDot;
        return columnDistSq * fovFactor;
    }

    public static double[] lookVectorFromAngles(float yawDeg, float pitchDeg) {
        double yawRad = Math.toRadians(yawDeg);
        double pitchRad = Math.toRadians(pitchDeg);
        double cosPitch = Math.cos(pitchRad);
        return new double[]{
                -Math.sin(yawRad) * cosPitch,
                -Math.sin(pitchRad),
                Math.cos(yawRad) * cosPitch
        };
    }

    public void collectDirtyCandidates(LongOpenHashSet dirtySections, double camX, double camY, double camZ) {
        collectDirtyCandidates(dirtySections, camX, camY, camZ, Integer.MAX_VALUE);
    }

    public void collectDirtyCandidates(LongOpenHashSet dirtySections, double camX, double camY, double camZ, int maxInspect) {
        clear();
        int limit = maxInspect > 0 ? maxInspect : Integer.MAX_VALUE;
        int seen = 0;
        var it = dirtySections.iterator();
        while (it.hasNext() && seen < limit) {
            long key = it.nextLong();
            int cx = SectionPosKey.unpackChunkX(key);
            int sy = SectionPosKey.unpackSectionY(key);
            int cz = SectionPosKey.unpackChunkZ(key);
            double dx = ((cx << 4) + 8.0) - camX;
            double dy = ((sy << 4) + 8.0) - camY;
            double dz = ((cz << 4) + 8.0) - camZ;
            addCandidate(key, dx * dx + dy * dy + dz * dz);
            seen++;
        }
        sortByScoreAscending();
    }

    private void quickSort(int low, int high) {
        while (high - low > 15) {
            int mid = (low + high) >>> 1;
            double a = scores[order[low]];
            double b = scores[order[mid]];
            double c = scores[order[high]];
            double pivot;
            if (a <= b) {
                pivot = (b <= c) ? b : Math.max(a, c);
            } else {
                pivot = (a <= c) ? a : Math.max(b, c);
            }
            int i = low;
            int j = high;
            while (i <= j) {
                while (scores[order[i]] < pivot) {
                    i++;
                }
                while (scores[order[j]] > pivot) {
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
            double keyScore = scores[key];
            int j = i - 1;
            while (j >= low && scores[order[j]] > keyScore) {
                order[j + 1] = order[j];
                j--;
            }
            order[j + 1] = key;
        }
    }
}
