package com.aureum.engine.meshing;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;

public final class VertexFormat20B {
    public static final int STRIDE = 20;

    public static final int OFFSET_POS = 0;
    public static final int OFFSET_LIGHT = 6;
    public static final int OFFSET_COLOR = 8;
    public static final int OFFSET_UV = 12;
    public static final int OFFSET_NORMAL_FLAGS = 16;

    public static final float POS_MIN = -8.0f;
    public static final float POS_RANGE = 32.0f;
    public static final float POS_SCALE = 2048.0f;
    public static final float POS_INV_SCALE = 1.0f / 2048.0f;
    public static final float POS_MAX = POS_MIN + 65535.0f * POS_INV_SCALE;

    private static final double UV_INSET_MARGIN = 0.25;
    private static final ValueLayout.OfShort SHORT_LE = ValueLayout.JAVA_SHORT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
    private static final ValueLayout.OfInt INT_LE = ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);

    private VertexFormat20B() {
    }

    public static float sanitizePos(float coord) {
        if (Float.isNaN(coord) || coord <= POS_MIN) {
            return POS_MIN;
        }
        return coord >= POS_MAX ? POS_MAX : coord;
    }

    public static int quantizePos(float coord) {
        float clamped = sanitizePos(coord);
        int q = Math.round((clamped - POS_MIN) * POS_SCALE);
        return Math.max(0, Math.min(65535, q));
    }

    public static float decodePos(int quantized) {
        return POS_MIN + (quantized & 0xFFFF) * POS_INV_SCALE;
    }

    public static int quantizeUv(float uv) {
        float clamped = clamp01(uv);
        return Math.round(clamped * 65535.0f) & 0xFFFF;
    }

    public static int quantizeUvMinBound(float minUv, float maxUv) {
        float a = clamp01(minUv);
        float b = clamp01(maxUv);
        float lo = Math.min(a, b);
        float hi = Math.max(a, b);
        if (lo == hi) {
            return quantizeUv(lo);
        }
        double loScaled = lo * 65535.0;
        double hiScaled = hi * 65535.0;
        int qLo = (int) Math.ceil(loScaled);
        int qHi = (int) Math.floor(hiScaled);
        if (qHi < qLo) {
            return quantizeUv((lo + hi) * 0.5f);
        }
        if (qHi - qLo >= 2 && (qLo - loScaled) < UV_INSET_MARGIN) {
            qLo++;
        }
        return Math.max(0, Math.min(65535, qLo));
    }

    public static int quantizeUvMaxBound(float minUv, float maxUv) {
        float a = clamp01(minUv);
        float b = clamp01(maxUv);
        float lo = Math.min(a, b);
        float hi = Math.max(a, b);
        if (lo == hi) {
            return quantizeUv(hi);
        }
        double loScaled = lo * 65535.0;
        double hiScaled = hi * 65535.0;
        int qLo = (int) Math.ceil(loScaled);
        int qHi = (int) Math.floor(hiScaled);
        if (qHi < qLo) {
            return quantizeUv((lo + hi) * 0.5f);
        }
        if (qHi - qLo >= 2 && (hiScaled - qHi) < UV_INSET_MARGIN) {
            qHi--;
        }
        return Math.max(0, Math.min(65535, qHi));
    }

    public static int quantizeUvBounded(float uv, int qMin, int qMax) {
        int lo = Math.max(0, Math.min(65535, Math.min(qMin, qMax)));
        int hi = Math.max(0, Math.min(65535, Math.max(qMin, qMax)));
        int q = quantizeUv(uv);
        if (q < lo) {
            return lo;
        }
        if (q > hi) {
            return hi;
        }
        return q;
    }

    public static int quantizeUvBounded(float uv, float minUv, float maxUv) {
        return quantizeUvBounded(uv, quantizeUvMinBound(minUv, maxUv), quantizeUvMaxBound(minUv, maxUv));
    }

    public static int packNormalAndFlags(float nx, float ny, float nz, boolean applyDiffuse) {
        return packNormalAndFlags(nx, ny, nz, applyDiffuse, false);
    }

    public static int packNormalAndFlags(float nx, float ny, float nz, boolean applyDiffuse, boolean emissive) {
        float sx = Float.isFinite(nx) ? nx : 0.0f;
        float sy = Float.isFinite(ny) ? ny : 1.0f;
        float sz = Float.isFinite(nz) ? nz : 0.0f;
        int bx = Math.max(-127, Math.min(127, Math.round(sx * 127.0f))) & 0xFF;
        int by = Math.max(-127, Math.min(127, Math.round(sy * 127.0f))) & 0xFF;
        int bz = Math.max(-127, Math.min(127, Math.round(sz * 127.0f))) & 0xFF;
        int bf = emissive ? ((-127) & 0xFF) : (applyDiffuse ? 127 : 0);
        return bx | (by << 8) | (bz << 16) | (bf << 24);
    }

    public static void writeVertex(
            MemorySegment segment,
            long byteOffset,
            float x, float y, float z,
            int blockLight255, int skyLight255,
            int rgbaColor,
            float u, float v,
            int packedNormalFlags
    ) {
        writeVertexQuantizedUv(
                segment, byteOffset,
                x, y, z,
                blockLight255, skyLight255,
                rgbaColor,
                quantizeUv(u), quantizeUv(v),
                packedNormalFlags
        );
    }

    public static void writeVertexQuantizedUv(
            MemorySegment segment,
            long byteOffset,
            float x, float y, float z,
            int blockLight255, int skyLight255,
            int rgbaColor,
            int qU, int qV,
            int packedNormalFlags
    ) {
        int clampedBl = Math.max(0, Math.min(255, blockLight255));
        int clampedSl = Math.max(0, Math.min(255, skyLight255));

        segment.set(SHORT_LE, byteOffset + OFFSET_POS, (short) quantizePos(x));
        segment.set(SHORT_LE, byteOffset + OFFSET_POS + 2, (short) quantizePos(y));
        segment.set(SHORT_LE, byteOffset + OFFSET_POS + 4, (short) quantizePos(z));

        segment.set(ValueLayout.JAVA_BYTE, byteOffset + OFFSET_LIGHT, (byte) clampedBl);
        segment.set(ValueLayout.JAVA_BYTE, byteOffset + OFFSET_LIGHT + 1, (byte) clampedSl);

        segment.set(INT_LE, byteOffset + OFFSET_COLOR, rgbaColor);

        segment.set(SHORT_LE, byteOffset + OFFSET_UV, (short) (qU & 0xFFFF));
        segment.set(SHORT_LE, byteOffset + OFFSET_UV + 2, (short) (qV & 0xFFFF));

        segment.set(INT_LE, byteOffset + OFFSET_NORMAL_FLAGS, packedNormalFlags);
    }

    private static float clamp01(float v) {
        if (!(v > 0.0f)) {
            return 0.0f;
        }
        return v >= 1.0f ? 1.0f : v;
    }
}
