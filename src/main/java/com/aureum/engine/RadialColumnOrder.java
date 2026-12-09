package com.aureum.engine;

import java.util.Arrays;

public final class RadialColumnOrder {
    private static final int MAX_RADIUS = EngineConstants.MAX_RENDER_DISTANCE;
    private static final RadialColumnOrder[] CIRCULAR_CACHE = new RadialColumnOrder[MAX_RADIUS + 1];
    private static final RadialColumnOrder[] SQUARE_CACHE = new RadialColumnOrder[MAX_RADIUS + 1];

    private final int radius;
    private final boolean circular;
    private final int[] dx;
    private final int[] dz;
    private final int[] distSq;

    private RadialColumnOrder(int radius, boolean circular, int[] dx, int[] dz, int[] distSq) {
        this.radius = radius;
        this.circular = circular;
        this.dx = dx;
        this.dz = dz;
        this.distSq = distSq;
    }

    public static RadialColumnOrder forRadius(int radius, boolean circular) {
        int clamped = Math.max(0, Math.min(MAX_RADIUS, radius));
        RadialColumnOrder[] cache = circular ? CIRCULAR_CACHE : SQUARE_CACHE;
        RadialColumnOrder cached = cache[clamped];
        if (cached != null) {
            return cached;
        }
        RadialColumnOrder built = build(clamped, circular);
        cache[clamped] = built;
        return built;
    }

    public static boolean isWithinRadius(int dx, int dz, int radius, boolean circular) {
        int clamped = Math.max(0, radius);
        long adx = Math.abs((long) dx);
        long adz = Math.abs((long) dz);
        if (adx > clamped || adz > clamped) {
            return false;
        }
        if (circular) {
            long limit = (long) clamped * (long) clamped + (long) clamped;
            long d2 = adx * adx + adz * adz;
            return d2 <= limit;
        }
        return true;
    }

    private static RadialColumnOrder build(int radius, boolean circular) {
        int span = radius * 2 + 1;
        int maxCount = span * span;
        long[] packed = new long[maxCount];
        int count = 0;
        long circularLimit = (long) radius * (long) radius + (long) radius;

        for (int ox = -radius; ox <= radius; ox++) {
            for (int oz = -radius; oz <= radius; oz++) {
                long d2 = (long) ox * (long) ox + (long) oz * (long) oz;
                if (circular && d2 > circularLimit) {
                    continue;
                }
                int ux = ox + radius;
                int uz = oz + radius;
                packed[count++] = (d2 << 24) | ((long) ux << 12) | (long) uz;
            }
        }

        Arrays.sort(packed, 0, count);

        int[] dxArr = new int[count];
        int[] dzArr = new int[count];
        int[] distSqArr = new int[count];
        for (int i = 0; i < count; i++) {
            long p = packed[i];
            int ux = (int) ((p >>> 12) & 0xFFFL);
            int uz = (int) (p & 0xFFFL);
            int ox = ux - radius;
            int oz = uz - radius;
            dxArr[i] = ox;
            dzArr[i] = oz;
            distSqArr[i] = ox * ox + oz * oz;
        }
        return new RadialColumnOrder(radius, circular, dxArr, dzArr, distSqArr);
    }

    public int radius() {
        return radius;
    }

    public boolean circular() {
        return circular;
    }

    public int size() {
        return dx.length;
    }

    public int dx(int index) {
        return dx[index];
    }

    public int dz(int index) {
        return dz[index];
    }

    public int distSq(int index) {
        return distSq[index];
    }

    public int findFirstIndexAtOrBeyondDistSq(int targetDistSq) {
        int low = 0;
        int high = distSq.length;
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (distSq[mid] < targetDistSq) {
                low = mid + 1;
            } else {
                high = mid;
            }
        }
        return low;
    }
}
