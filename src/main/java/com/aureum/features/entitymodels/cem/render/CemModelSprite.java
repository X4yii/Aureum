package com.aureum.features.entitymodels.cem.render;

import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import org.lwjgl.opengl.GL11;

public final class CemModelSprite {
    private final float posX;
    private final float posY;
    private final float posZ;
    private final int sizeX;
    private final int sizeY;
    private final int sizeZ;
    private final float sizeAdd;
    private final float minU;
    private final float minV;
    private final float maxU;
    private final float maxV;

    public CemModelSprite(
            int texWidth, int texHeight,
            int texU, int texV,
            float posX, float posY, float posZ,
            int sizeX, int sizeY, int sizeZ,
            float sizeAdd
    ) {
        this.posX = posX;
        this.posY = posY;
        this.posZ = posZ;
        this.sizeX = Math.max(1, Math.min(256, sizeX));
        this.sizeY = Math.max(1, Math.min(256, sizeY));
        this.sizeZ = Math.max(1, Math.min(256, sizeZ));
        this.sizeAdd = sizeAdd;
        float tw = Math.max(1.0f, texWidth);
        float th = Math.max(1.0f, texHeight);
        this.minU = texU / tw;
        this.minV = texV / th;
        this.maxU = (texU + this.sizeX) / tw;
        this.maxV = (texV + this.sizeY) / th;
    }

    public void render(Tessellator tessellator, float scale) {
        GlStateManager.translate(posX * scale, posY * scale, posZ * scale);
        float w = sizeX * scale + sizeAdd * 2.0f * scale;
        float h = sizeY * scale + sizeAdd * 2.0f * scale;
        float d = sizeZ * scale + sizeAdd * 2.0f * scale;

        BufferBuilder bb = tessellator.getBuffer();
        GlStateManager.pushMatrix();
        GlStateManager.scale(w, h, d);
        renderExtruded(tessellator, bb, minU, minV, maxU, maxV, sizeX, sizeY);
        GlStateManager.popMatrix();
        GlStateManager.translate(-posX * scale, -posY * scale, -posZ * scale);
    }

    private static void renderExtruded(
            Tessellator tessellator,
            BufferBuilder bb,
            float minU, float minV,
            float maxU, float maxV,
            int sizeX, int sizeY
    ) {
        float du = maxU - minU;
        float dv = maxV - minV;
        float halfU = 0.5f * du / sizeX;
        float halfV = 0.5f * dv / sizeY;

        bb.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_NORMAL);
        bb.pos(0.0, 0.0, 0.0).tex(minU, minV).normal(0.0f, 0.0f, -1.0f).endVertex();
        bb.pos(1.0, 0.0, 0.0).tex(maxU, minV).normal(0.0f, 0.0f, -1.0f).endVertex();
        bb.pos(1.0, 1.0, 0.0).tex(maxU, maxV).normal(0.0f, 0.0f, -1.0f).endVertex();
        bb.pos(0.0, 1.0, 0.0).tex(minU, maxV).normal(0.0f, 0.0f, -1.0f).endVertex();

        bb.pos(0.0, 1.0, 1.0).tex(minU, maxV).normal(0.0f, 0.0f, 1.0f).endVertex();
        bb.pos(1.0, 1.0, 1.0).tex(maxU, maxV).normal(0.0f, 0.0f, 1.0f).endVertex();
        bb.pos(1.0, 0.0, 1.0).tex(maxU, minV).normal(0.0f, 0.0f, 1.0f).endVertex();
        bb.pos(0.0, 0.0, 1.0).tex(minU, minV).normal(0.0f, 0.0f, 1.0f).endVertex();

        for (int i = 0; i < sizeX; i++) {
            float t = (float) i / sizeX;
            float u = minU + du * t + halfU;
            bb.pos(t, 0.0, 1.0).tex(u, minV).normal(-1.0f, 0.0f, 0.0f).endVertex();
            bb.pos(t, 0.0, 0.0).tex(u, minV).normal(-1.0f, 0.0f, 0.0f).endVertex();
            bb.pos(t, 1.0, 0.0).tex(u, maxV).normal(-1.0f, 0.0f, 0.0f).endVertex();
            bb.pos(t, 1.0, 1.0).tex(u, maxV).normal(-1.0f, 0.0f, 0.0f).endVertex();
        }
        for (int i = 0; i < sizeX; i++) {
            float t = (float) i / sizeX;
            float u = minU + du * t + halfU;
            float tNext = t + 1.0f / sizeX;
            bb.pos(tNext, 1.0, 1.0).tex(u, maxV).normal(1.0f, 0.0f, 0.0f).endVertex();
            bb.pos(tNext, 1.0, 0.0).tex(u, maxV).normal(1.0f, 0.0f, 0.0f).endVertex();
            bb.pos(tNext, 0.0, 0.0).tex(u, minV).normal(1.0f, 0.0f, 0.0f).endVertex();
            bb.pos(tNext, 0.0, 1.0).tex(u, minV).normal(1.0f, 0.0f, 0.0f).endVertex();
        }
        for (int i = 0; i < sizeY; i++) {
            float t = (float) i / sizeY;
            float v = minV + dv * t + halfV;
            float tNext = t + 1.0f / sizeY;
            bb.pos(0.0, tNext, 1.0).tex(minU, v).normal(0.0f, 1.0f, 0.0f).endVertex();
            bb.pos(1.0, tNext, 1.0).tex(maxU, v).normal(0.0f, 1.0f, 0.0f).endVertex();
            bb.pos(1.0, tNext, 0.0).tex(maxU, v).normal(0.0f, 1.0f, 0.0f).endVertex();
            bb.pos(0.0, tNext, 0.0).tex(minU, v).normal(0.0f, 1.0f, 0.0f).endVertex();
        }
        for (int i = 0; i < sizeY; i++) {
            float t = (float) i / sizeY;
            float v = minV + dv * t + halfV;
            bb.pos(1.0, t, 1.0).tex(maxU, v).normal(0.0f, -1.0f, 0.0f).endVertex();
            bb.pos(0.0, t, 1.0).tex(minU, v).normal(0.0f, -1.0f, 0.0f).endVertex();
            bb.pos(0.0, t, 0.0).tex(minU, v).normal(0.0f, -1.0f, 0.0f).endVertex();
            bb.pos(1.0, t, 0.0).tex(maxU, v).normal(0.0f, -1.0f, 0.0f).endVertex();
        }
        tessellator.draw();
    }
}
