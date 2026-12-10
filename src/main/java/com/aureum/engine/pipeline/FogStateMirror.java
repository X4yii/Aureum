package com.aureum.engine.pipeline;

import org.lwjgl.opengl.GL11;

import java.nio.FloatBuffer;

public final class FogStateMirror {
    private static final int MAX_STACK_DEPTH = 16;

    private static boolean enabled = false;
    private static int glMode = GL11.GL_EXP;
    private static float start = 0.0f;
    private static float end = 1.0f;
    private static float density = 1.0f;
    private static float colorR = 0.0f;
    private static float colorG = 0.0f;
    private static float colorB = 0.0f;
    private static int internalApplyDepth = 0;

    private static final boolean[] stackEnabled = new boolean[MAX_STACK_DEPTH];
    private static final int[] stackGlMode = new int[MAX_STACK_DEPTH];
    private static final float[] stackStart = new float[MAX_STACK_DEPTH];
    private static final float[] stackEnd = new float[MAX_STACK_DEPTH];
    private static final float[] stackDensity = new float[MAX_STACK_DEPTH];
    private static final float[] stackColorR = new float[MAX_STACK_DEPTH];
    private static final float[] stackColorG = new float[MAX_STACK_DEPTH];
    private static final float[] stackColorB = new float[MAX_STACK_DEPTH];
    private static final boolean[] stackSavedEnable = new boolean[MAX_STACK_DEPTH];
    private static final boolean[] stackSavedFog = new boolean[MAX_STACK_DEPTH];
    private static int stackDepth = 0;
    private static int overflowDepth = 0;

    private FogStateMirror() {
    }

    public static void beginInternalApply() {
        internalApplyDepth++;
    }

    public static void endInternalApply() {
        if (internalApplyDepth > 0) {
            internalApplyDepth--;
        }
    }

    public static void onEnableFog() {
        if (internalApplyDepth == 0) {
            enabled = true;
        }
    }

    public static void onDisableFog() {
        if (internalApplyDepth == 0) {
            enabled = false;
        }
    }

    public static void onSetFog(int mode) {
        if (internalApplyDepth == 0) {
            glMode = mode;
        }
    }

    public static void onSetFogStart(float value) {
        if (internalApplyDepth == 0) {
            start = value;
        }
    }

    public static void onSetFogEnd(float value) {
        if (internalApplyDepth == 0) {
            end = value;
        }
    }

    public static void onSetFogDensity(float value) {
        if (internalApplyDepth == 0) {
            density = value;
        }
    }

    public static void onFogi(int pname, int param) {
        if (internalApplyDepth == 0 && pname == GL11.GL_FOG_MODE) {
            glMode = param;
        }
    }

    public static void onFogBuffer(int pname, FloatBuffer param) {
        if (internalApplyDepth == 0 && pname == GL11.GL_FOG_COLOR && param != null && param.remaining() >= 3) {
            int pos = param.position();
            colorR = param.get(pos);
            colorG = param.get(pos + 1);
            colorB = param.get(pos + 2);
        }
    }

    public static void onPushAttrib(int mask) {
        if (stackDepth >= MAX_STACK_DEPTH) {
            overflowDepth++;
            return;
        }
        int idx = stackDepth++;
        stackSavedEnable[idx] = (mask & GL11.GL_ENABLE_BIT) != 0;
        stackSavedFog[idx] = (mask & GL11.GL_FOG_BIT) != 0;
        stackEnabled[idx] = enabled;
        stackGlMode[idx] = glMode;
        stackStart[idx] = start;
        stackEnd[idx] = end;
        stackDensity[idx] = density;
        stackColorR[idx] = colorR;
        stackColorG[idx] = colorG;
        stackColorB[idx] = colorB;
    }

    public static void onPopAttrib() {
        if (overflowDepth > 0) {
            overflowDepth--;
            return;
        }
        if (stackDepth <= 0) {
            return;
        }
        int idx = --stackDepth;
        if (stackSavedEnable[idx]) {
            enabled = stackEnabled[idx];
        }
        if (stackSavedFog[idx]) {
            enabled = stackEnabled[idx];
            glMode = stackGlMode[idx];
            start = stackStart[idx];
            end = stackEnd[idx];
            density = stackDensity[idx];
            colorR = stackColorR[idx];
            colorG = stackColorG[idx];
            colorB = stackColorB[idx];
        }
    }

    public static boolean isEnabled() {
        return enabled;
    }

    public static int getGlMode() {
        return glMode;
    }

    public static float getStart() {
        return start;
    }

    public static float getEnd() {
        return end;
    }

    public static float getDensity() {
        return density;
    }

    public static float getColorR() {
        return colorR;
    }

    public static float getColorG() {
        return colorG;
    }

    public static float getColorB() {
        return colorB;
    }

    public static void reset() {
        enabled = false;
        glMode = GL11.GL_EXP;
        start = 0.0f;
        end = 1.0f;
        density = 1.0f;
        colorR = 0.0f;
        colorG = 0.0f;
        colorB = 0.0f;
        internalApplyDepth = 0;
        stackDepth = 0;
        overflowDepth = 0;
    }
}
