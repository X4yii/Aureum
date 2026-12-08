package com.aureum.engine.backend.gl45;

import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

public final class GlMatrixCapture {
    private static final FloatBuffer PROJ_BUF = ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private static final FloatBuffer MV_BUF = ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private static final FloatBuffer LIVE_PROJ_BUF = ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private static final FloatBuffer LIVE_MV_BUF = ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private static final float[] LAST_MVP = new float[16];

    private GlMatrixCapture() {
    }

    public static void captureMvp(float[] outMvp16) {
        captureMvp(outMvp16, null);
    }

    public static void copyLastMvp(float[] outMvp16) {
        System.arraycopy(LAST_MVP, 0, outMvp16, 0, 16);
    }

    public static void captureCurrentMvp(float[] outMvp16) {
        LIVE_PROJ_BUF.clear();
        LIVE_MV_BUF.clear();
        GL11.glGetFloatv(GL11.GL_PROJECTION_MATRIX, LIVE_PROJ_BUF);
        GL11.glGetFloatv(GL11.GL_MODELVIEW_MATRIX, LIVE_MV_BUF);
        multiplyColumnMajor(LIVE_PROJ_BUF, LIVE_MV_BUF, outMvp16, false);
    }

    public static void captureMvp(float[] outMvp16, float[] outCameraOffset3) {
        PROJ_BUF.clear();
        MV_BUF.clear();
        GL11.glGetFloatv(GL11.GL_PROJECTION_MATRIX, PROJ_BUF);
        GL11.glGetFloatv(GL11.GL_MODELVIEW_MATRIX, MV_BUF);
        multiplyColumnMajor(PROJ_BUF, MV_BUF, outMvp16, true);
        if (outCameraOffset3 != null) {
            extractCameraOffsetFromModelView(MV_BUF, outCameraOffset3);
        }
    }

    private static void multiplyColumnMajor(FloatBuffer proj, FloatBuffer mv, float[] outMvp16, boolean storeLast) {
        for (int col = 0; col < 4; col++) {
            for (int row = 0; row < 4; row++) {
                float sum = 0.0f;
                for (int k = 0; k < 4; k++) {
                    sum += proj.get(k * 4 + row) * mv.get(col * 4 + k);
                }
                int idx = col * 4 + row;
                outMvp16[idx] = sum;
                if (storeLast) {
                    LAST_MVP[idx] = sum;
                }
            }
        }
    }

    public static float getLastProj0() {
        return PROJ_BUF.get(0);
    }

    public static float getLastProj5() {
        return PROJ_BUF.get(5);
    }

    public static void extractCameraOffsetFromModelView(FloatBuffer mv, float[] outOffset3) {
        float m00 = mv.get(0), m10 = mv.get(1), m20 = mv.get(2);
        float m01 = mv.get(4), m11 = mv.get(5), m21 = mv.get(6);
        float m02 = mv.get(8), m12 = mv.get(9), m22 = mv.get(10);
        float tx = mv.get(12);
        float ty = mv.get(13);
        float tz = mv.get(14);

        float c00 = m11 * m22 - m12 * m21;
        float c01 = -(m10 * m22 - m12 * m20);
        float c02 = m10 * m21 - m11 * m20;
        float det = m00 * c00 + m01 * c01 + m02 * c02;
        if (Math.abs(det) < 1e-6f) {
            outOffset3[0] = -(m00 * tx + m10 * ty + m20 * tz);
            outOffset3[1] = -(m01 * tx + m11 * ty + m21 * tz);
            outOffset3[2] = -(m02 * tx + m12 * ty + m22 * tz);
            return;
        }
        float invDet = 1.0f / det;
        float c10 = -(m01 * m22 - m02 * m21);
        float c11 = m00 * m22 - m02 * m20;
        float c12 = -(m00 * m21 - m01 * m20);
        float c20 = m01 * m12 - m02 * m11;
        float c21 = -(m00 * m12 - m02 * m10);
        float c22 = m00 * m11 - m01 * m10;

        outOffset3[0] = -((c00 * tx + c10 * ty + c20 * tz) * invDet);
        outOffset3[1] = -((c01 * tx + c11 * ty + c21 * tz) * invDet);
        outOffset3[2] = -((c02 * tx + c12 * ty + c22 * tz) * invDet);
    }
}
