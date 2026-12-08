package com.aureum.engine.backend.gl45.gpudriven;

import com.aureum.engine.backend.gl45.SharedIndexBuffer;
import com.aureum.engine.meshing.FacingBucket;

public final class GpuCullMath {
    public static final int SECTION_RECORD_STRIDE_BYTES = 64;
    public static final int WORK_ITEM_STRIDE_BYTES = 16;
    public static final int DISPATCH_INDIRECT_STRIDE_BYTES = 16;
    public static final int WORKGROUP_SIZE = 64;
    public static final float TELEPORT_INVALIDATE_DIST_SQ = 256.0f;
    public static final float LOCAL_AABB_MIN_BOUND = -8.0f;
    public static final float LOCAL_AABB_MAX_BOUND = 24.0f;
    public static final float LOCAL_AABB_RANGE = LOCAL_AABB_MAX_BOUND - LOCAL_AABB_MIN_BOUND;
    public static final int DEFAULT_AABB_MIN_PACKED = packLocalBoundsMin(0.0f, 0.0f, 0.0f);
    public static final int DEFAULT_AABB_MAX_PACKED = packLocalBoundsMax(16.0f, 16.0f, 16.0f);

    private GpuCullMath() {
    }

    public static void extractFrustumPlanes(float[] m, float[] out24) {
        if (m == null || m.length < 16 || out24 == null || out24.length < 24) {
            throw new IllegalArgumentException("Expected 16-element matrix and 24-element plane buffer");
        }
        writePlane(out24, 0, m[3] + m[0], m[7] + m[4], m[11] + m[8], m[15] + m[12]);
        writePlane(out24, 1, m[3] - m[0], m[7] - m[4], m[11] - m[8], m[15] - m[12]);
        writePlane(out24, 2, m[3] + m[1], m[7] + m[5], m[11] + m[9], m[15] + m[13]);
        writePlane(out24, 3, m[3] - m[1], m[7] - m[5], m[11] - m[9], m[15] - m[13]);
        writePlane(out24, 4, m[3] + m[2], m[7] + m[6], m[11] + m[10], m[15] + m[14]);
        writePlane(out24, 5, m[3] - m[2], m[7] - m[6], m[11] - m[10], m[15] - m[14]);
    }

    private static void writePlane(float[] out, int idx, float a, float b, float c, float d) {
        double lenSq = (double) a * a + (double) b * b + (double) c * c;
        int off = idx * 4;
        if (lenSq < 1e-12 || !Double.isFinite(lenSq) || !Float.isFinite(d)) {
            out[off] = 0.0f;
            out[off + 1] = 0.0f;
            out[off + 2] = 0.0f;
            out[off + 3] = 1.0f;
            return;
        }
        float inv = (float) (1.0 / Math.sqrt(lenSq));
        float na = a * inv;
        float nb = b * inv;
        float nc = c * inv;
        float nd = d * inv;
        if (!Float.isFinite(na) || !Float.isFinite(nb) || !Float.isFinite(nc) || !Float.isFinite(nd)) {
            out[off] = 0.0f;
            out[off + 1] = 0.0f;
            out[off + 2] = 0.0f;
            out[off + 3] = 1.0f;
            return;
        }
        out[off] = na;
        out[off + 1] = nb;
        out[off + 2] = nc;
        out[off + 3] = nd;
    }

    private static int quantizeLocalMin(float value) {
        if (!Float.isFinite(value)) {
            return 0;
        }
        float clamped = Math.max(LOCAL_AABB_MIN_BOUND, Math.min(LOCAL_AABB_MAX_BOUND, value));
        double scaled = (((double) clamped - LOCAL_AABB_MIN_BOUND) / LOCAL_AABB_RANGE) * 255.0;
        int q = Math.max(0, Math.min(255, (int) Math.floor(scaled)));
        float step = LOCAL_AABB_RANGE / 255.0f;
        while (q > 0 && (LOCAL_AABB_MIN_BOUND + (q * step)) > clamped) {
            q--;
        }
        return q;
    }

    private static int quantizeLocalMax(float value) {
        if (!Float.isFinite(value)) {
            return 255;
        }
        float clamped = Math.max(LOCAL_AABB_MIN_BOUND, Math.min(LOCAL_AABB_MAX_BOUND, value));
        double scaled = (((double) clamped - LOCAL_AABB_MIN_BOUND) / LOCAL_AABB_RANGE) * 255.0;
        int q = Math.max(0, Math.min(255, (int) Math.ceil(scaled)));
        float step = LOCAL_AABB_RANGE / 255.0f;
        while (q < 255 && (LOCAL_AABB_MIN_BOUND + (q * step)) < clamped) {
            q++;
        }
        return q;
    }

    public static int packLocalBoundsMin(float minX, float minY, float minZ) {
        return quantizeLocalMin(minX)
                | (quantizeLocalMin(minY) << 8)
                | (quantizeLocalMin(minZ) << 16);
    }

    public static int packLocalBoundsMax(float maxX, float maxY, float maxZ) {
        return quantizeLocalMax(maxX)
                | (quantizeLocalMax(maxY) << 8)
                | (quantizeLocalMax(maxZ) << 16);
    }

    public static float unpackLocalCoord(int packed, int axis) {
        int shift = (axis & 0x3) * 8;
        int q = (packed >>> shift) & 0xFF;
        return LOCAL_AABB_MIN_BOUND + (q * (LOCAL_AABB_RANGE / 255.0f));
    }

    public static int computeMaxSectionCommands(int[] bucketCounts) {
        if (bucketCounts == null) {
            return 0;
        }
        int limit = Math.min(bucketCounts.length, FacingBucket.COUNT);
        int maxCommands = 0;
        for (int b = 0; b < limit; b++) {
            int verts = bucketCounts[b];
            if (verts > 0) {
                maxCommands += ((verts - 1) / SharedIndexBuffer.MAX_VERTICES) + 1;
            }
        }
        return maxCommands;
    }

    public static int computeWorkgroupCount(int itemCount, int groupSize) {
        if (itemCount <= 0 || groupSize <= 0) {
            return 0;
        }
        return ((itemCount - 1) / groupSize) + 1;
    }

    public static int computeHiZMipLevels(int width, int height) {
        int maxDim = Math.max(1, Math.max(width, height));
        return 32 - Integer.numberOfLeadingZeros(maxDim);
    }

    public static int mipExtent(int baseExtent, int mipLevel) {
        int level = Math.max(0, mipLevel);
        if (level >= 31) {
            return 1;
        }
        return Math.max(1, baseExtent >> level);
    }

    public static int selectHiZMipLevel(
            float minU, float minV, float maxU, float maxV,
            int hiZWidth, int hiZHeight, int maxMip
    ) {
        if (hiZWidth <= 0 || hiZHeight <= 0 || maxMip <= 0) {
            return 0;
        }
        float cMinU = Math.max(0.0f, Math.min(1.0f, Float.isFinite(minU) ? minU : 0.0f));
        float cMinV = Math.max(0.0f, Math.min(1.0f, Float.isFinite(minV) ? minV : 0.0f));
        float cMaxU = Math.max(cMinU, Math.min(1.0f, Float.isFinite(maxU) ? maxU : 1.0f));
        float cMaxV = Math.max(cMinV, Math.min(1.0f, Float.isFinite(maxV) ? maxV : 1.0f));
        float rectPxX = (cMaxU - cMinU) * hiZWidth;
        float rectPxY = (cMaxV - cMinV) * hiZHeight;
        float maxDim = Math.max(rectPxX, rectPxY);
        int mip = maxDim <= 1.0f ? 0 : (int) Math.ceil(Math.log(maxDim) / Math.log(2.0));
        mip = Math.max(0, Math.min(maxMip, mip));
        int mipW = mipExtent(hiZWidth, mip);
        int mipH = mipExtent(hiZHeight, mip);
        int minX = Math.max(0, Math.min(mipW - 1, ((int) Math.floor(cMinU * hiZWidth)) >> mip));
        int minY = Math.max(0, Math.min(mipH - 1, ((int) Math.floor(cMinV * hiZHeight)) >> mip));
        int maxX = Math.max(0, Math.min(mipW - 1, ((int) Math.floor(cMaxU * hiZWidth)) >> mip));
        int maxY = Math.max(0, Math.min(mipH - 1, ((int) Math.floor(cMaxV * hiZHeight)) >> mip));
        if ((maxX - minX > 1 || maxY - minY > 1) && mip < maxMip) {
            mip++;
        }
        return mip;
    }

    public static int computeHiZBatchMipCount(int baseWidth, int baseHeight, int startMip, int totalMips) {
        if (baseWidth <= 0 || baseHeight <= 0 || startMip < 0 || startMip >= totalMips) {
            return 0;
        }
        int count = 1;
        int curW = mipExtent(baseWidth, startMip);
        int curH = mipExtent(baseHeight, startMip);
        while (count < 4 && startMip + count < totalMips) {
            if (curW < 2 || curH < 2 || (curW & 1) != 0 || (curH & 1) != 0) {
                break;
            }
            curW >>= 1;
            curH >>= 1;
            count++;
        }
        return count;
    }

    public static boolean shouldInvalidateHiZOnCameraJump(
            double prevX, double prevY, double prevZ,
            double currX, double currY, double currZ
    ) {
        double dx = currX - prevX;
        double dy = currY - prevY;
        double dz = currZ - prevZ;
        double distSq = dx * dx + dy * dy + dz * dz;
        return !Double.isFinite(distSq) || distSq > TELEPORT_INVALIDATE_DIST_SQ;
    }
}
