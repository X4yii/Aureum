package com.aureum.engine.backend;

import net.minecraft.client.renderer.GlStateManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

public final class GlStateAccess {
    private GlStateAccess() {
    }

    public static boolean isBlendEnabled() {
        return GlStateManager.blendState.blend.currentState;
    }

    public static int getBlendSrcRgb() {
        return GlStateManager.blendState.srcFactor;
    }

    public static int getBlendDstRgb() {
        return GlStateManager.blendState.dstFactor;
    }

    public static int getBlendSrcAlpha() {
        return GlStateManager.blendState.srcFactorAlpha;
    }

    public static int getBlendDstAlpha() {
        return GlStateManager.blendState.dstFactorAlpha;
    }

    public static boolean isLightingEnabled() {
        return GlStateManager.lightingState.currentState;
    }

    public static boolean isAlphaEnabled() {
        return GlStateManager.alphaState.alphaTest.currentState;
    }

    public static boolean isDepthMask() {
        return GlStateManager.depthState.maskEnabled;
    }

    public static int getDepthFunc() {
        int func = GlStateManager.depthState.depthFunc;
        return func != 0 ? func : GL11.GL_LEQUAL;
    }

    public static boolean isPolygonOffsetFillEnabled() {
        return GlStateManager.polygonOffsetState.polygonOffsetFill.currentState;
    }

    public static float getPolygonOffsetFactor() {
        return GlStateManager.polygonOffsetState.factor;
    }

    public static float getPolygonOffsetUnits() {
        return GlStateManager.polygonOffsetState.units;
    }

    public static boolean isTexture2DEnabled() {
        int unit = GlStateManager.activeTextureUnit;
        if (unit >= 0 && unit < GlStateManager.textureState.length) {
            return GlStateManager.textureState[unit].texture2DState.currentState;
        }
        return false;
    }

    public static int getActiveTextureUnit() {
        return GL13.GL_TEXTURE0 + GlStateManager.activeTextureUnit;
    }

    public static void syncActiveTexture(int glTextureUnit) {
        GlStateManager.setActiveTexture(glTextureUnit);
        GL13.glActiveTexture(glTextureUnit);
    }

    public static void syncBindTexture2D(int glTextureUnit, int texId) {
        GlStateManager.setActiveTexture(glTextureUnit);
        GL13.glActiveTexture(glTextureUnit);
        GlStateManager.bindTexture(texId);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texId);
    }
}
