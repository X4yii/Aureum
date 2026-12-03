package com.aureum.engine.culling;

public final class FrustumCuller {
    public static final int OUTSIDE = 0;
    public static final int INTERSECT = 1;
    public static final int INSIDE = 2;

    private final float[] planes = new float[24];

    public void setFromMatrix(float[] m) {
        if (m == null || m.length < 16) {
            throw new IllegalArgumentException("Expected 16-element column-major matrix");
        }
        setPlane(0, m[3] + m[0], m[7] + m[4], m[11] + m[8], m[15] + m[12]);
        setPlane(1, m[3] - m[0], m[7] - m[4], m[11] - m[8], m[15] - m[12]);
        setPlane(2, m[3] + m[1], m[7] + m[5], m[11] + m[9], m[15] + m[13]);
        setPlane(3, m[3] - m[1], m[7] - m[5], m[11] - m[9], m[15] - m[13]);
        setPlane(4, m[3] + m[2], m[7] + m[6], m[11] + m[10], m[15] + m[14]);
        setPlane(5, m[3] - m[2], m[7] - m[6], m[11] - m[10], m[15] - m[14]);
    }

    private void setPlane(int idx, float a, float b, float c, float d) {
        double lenSq = (double) a * a + (double) b * b + (double) c * c;
        int off = idx * 4;
        if (lenSq < 1e-12 || !Double.isFinite(lenSq) || !Float.isFinite(d)) {
            planes[off] = 0.0f;
            planes[off + 1] = 0.0f;
            planes[off + 2] = 0.0f;
            planes[off + 3] = 1.0f;
            return;
        }
        float invLen = (float) (1.0 / Math.sqrt(lenSq));
        planes[off] = a * invLen;
        planes[off + 1] = b * invLen;
        planes[off + 2] = c * invLen;
        planes[off + 3] = d * invLen;
    }

    public boolean isBoxVisible(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        for (int i = 0; i < 6; i++) {
            int off = i * 4;
            float a = planes[off];
            float b = planes[off + 1];
            float c = planes[off + 2];
            float d = planes[off + 3];

            float px = a >= 0.0f ? maxX : minX;
            float py = b >= 0.0f ? maxY : minY;
            float pz = c >= 0.0f ? maxZ : minZ;

            if (!(a * px + b * py + c * pz + d >= 0.0f)) {
                return false;
            }
        }
        return true;
    }

    public int classifyBox(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        int result = INSIDE;
        for (int i = 0; i < 6; i++) {
            int off = i * 4;
            float a = planes[off];
            float b = planes[off + 1];
            float c = planes[off + 2];
            float d = planes[off + 3];

            float px = a >= 0.0f ? maxX : minX;
            float py = b >= 0.0f ? maxY : minY;
            float pz = c >= 0.0f ? maxZ : minZ;
            if (!(a * px + b * py + c * pz + d >= 0.0f)) {
                return OUTSIDE;
            }

            float nx = a >= 0.0f ? minX : maxX;
            float ny = b >= 0.0f ? minY : maxY;
            float nz = c >= 0.0f ? minZ : maxZ;
            if (!(a * nx + b * ny + c * nz + d >= 0.0f)) {
                result = INTERSECT;
            }
        }
        return result;
    }
}
