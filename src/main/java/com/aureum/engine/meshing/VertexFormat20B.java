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

    private static final ValueLayout.OfShort SHORT_LE = ValueLayout.JAVA_SHORT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
    private static final ValueLayout.OfInt INT_LE = ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);

    private VertexFormat20B() {
    }

    public static int quantizePos(float coord) {
        float clamped = Math.max(POS_MIN, Math.min(POS_MAX, coord));
        int q = Math.round((clamped - POS_MIN) * POS_SCALE);
        return Math.max(0, Math.min(65535, q));
    }

    public static float decodePos(int quantized) {
        return POS_MIN + (quantized & 0xFFFF) * POS_INV_SCALE;
    }

    public static int quantizeUv(float uv) {
        float clamped = Math.max(0.0f, Math.min(1.0f, uv));
        return Math.round(clamped * 65535.0f) & 0xFFFF;
    }

    public static int packNormalAndFlags(float nx, float ny, float nz, boolean applyDiffuse) {
        return packNormalAndFlags(nx, ny, nz, applyDiffuse, false);
    }

    public static int packNormalAndFlags(float nx, float ny, float nz, boolean applyDiffuse, boolean emissive) {
        int bx = Math.max(-127, Math.min(127, Math.round(nx * 127.0f))) & 0xFF;
        int by = Math.max(-127, Math.min(127, Math.round(ny * 127.0f))) & 0xFF;
        int bz = Math.max(-127, Math.min(127, Math.round(nz * 127.0f))) & 0xFF;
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
        int clampedBl = Math.max(0, Math.min(255, blockLight255));
        int clampedSl = Math.max(0, Math.min(255, skyLight255));

        segment.set(SHORT_LE, byteOffset + OFFSET_POS, (short) quantizePos(x));
        segment.set(SHORT_LE, byteOffset + OFFSET_POS + 2, (short) quantizePos(y));
        segment.set(SHORT_LE, byteOffset + OFFSET_POS + 4, (short) quantizePos(z));

        segment.set(ValueLayout.JAVA_BYTE, byteOffset + OFFSET_LIGHT, (byte) clampedBl);
        segment.set(ValueLayout.JAVA_BYTE, byteOffset + OFFSET_LIGHT + 1, (byte) clampedSl);

        segment.set(INT_LE, byteOffset + OFFSET_COLOR, rgbaColor);

        segment.set(SHORT_LE, byteOffset + OFFSET_UV, (short) quantizeUv(u));
        segment.set(SHORT_LE, byteOffset + OFFSET_UV + 2, (short) quantizeUv(v));

        segment.set(INT_LE, byteOffset + OFFSET_NORMAL_FLAGS, packedNormalFlags);
    }
}
