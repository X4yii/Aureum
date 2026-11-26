package com.aureum.engine.pipeline;

import org.lwjgl.opengl.GL11;

import java.nio.FloatBuffer;

public final class FogStateMirror {
    private static boolean enabled = false;
    private static int glMode = GL11.GL_EXP;
    private static float start = 0.0f;
    private static float end = 1.0f;
    private static float density = 1.0f;
    private static float colorR = 0.0f;
    private static float colorG = 0.0f;
    private static float colorB = 0.0f;

    private FogStateMirror() {
    }

    public static void onEnableFog() {
        enabled = true;
    }

    public static void onDisableFog() {
        enabled = false;
    }

    public static void onSetFog(int mode) {
        glMode = mode;
    }

    public static void onSetFogStart(float value) {
        start = value;
    }

    public static void onSetFogEnd(float value) {
        end = value;
    }

    public static void onSetFogDensity(float value) {
        density = value;
    }

    public static void onFogBuffer(int pname, FloatBuffer param) {
        if (pname == GL11.GL_FOG_COLOR && param != null && param.remaining() >= 3) {
            int pos = param.position();
            colorR = param.get(pos);
            colorG = param.get(pos + 1);
            colorB = param.get(pos + 2);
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
    }
}
