package com.aureum.engine.backend.gl45;

import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * Shared OpenGL Projection * ModelView matrix capture utility.
 */
public final class GlMatrixCapture {
    private static final FloatBuffer PROJ_BUF = ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private static final FloatBuffer MV_BUF = ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();

    private GlMatrixCapture() {
    }

    public static void captureMvp(float[] outMvp16) {
        captureMvp(outMvp16, null);
    }

    public static void captureMvp(float[] outMvp16, float[] outCameraOffset3) {
        PROJ_BUF.clear();
        MV_BUF.clear();
        GL11.glGetFloatv(GL11.GL_PROJECTION_MATRIX, PROJ_BUF);
        GL11.glGetFloatv(GL11.GL_MODELVIEW_MATRIX, MV_BUF);

        for (int col = 0; col < 4; col++) {
            for (int row = 0; row < 4; row++) {
                float sum = 0.0f;
                for (int k = 0; k < 4; k++) {
                    sum += PROJ_BUF.get(k * 4 + row) * MV_BUF.get(col * 4 + k);
                }
                outMvp16[col * 4 + row] = sum;
            }
        }
        if (outCameraOffset3 != null) {
            extractCameraOffsetFromModelView(MV_BUF, outCameraOffset3);
        }
    }

    public static float getLastProj0() {
        return PROJ_BUF.get(0);
    }

    public static float getLastProj5() {
        return PROJ_BUF.get(5);
    }

    public static void extractCameraOffsetFromModelView(FloatBuffer mv, float[] outOffset3) {
        float tx = mv.get(12);
        float ty = mv.get(13);
        float tz = mv.get(14);
        outOffset3[0] = -(mv.get(0) * tx + mv.get(1) * ty + mv.get(2) * tz);
        outOffset3[1] = -(mv.get(4) * tx + mv.get(5) * ty + mv.get(6) * tz);
        outOffset3[2] = -(mv.get(8) * tx + mv.get(9) * ty + mv.get(10) * tz);
    }
}
