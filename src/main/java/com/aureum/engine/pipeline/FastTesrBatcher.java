package com.aureum.engine.pipeline;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.client.model.animation.FastTESR;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.List;

public final class FastTesrBatcher {
    private final List<TileEntity> fastQueue = new ArrayList<>(64);
    private int lastBatchedCount = 0;

    public void beginPass() {
        fastQueue.clear();
    }

    public boolean tryEnqueue(TileEntity te) {
        TileEntitySpecialRenderer<TileEntity> renderer = TileEntityRendererDispatcher.instance.getRenderer(te);
        if (renderer instanceof FastTESR) {
            fastQueue.add(te);
            return true;
        }
        return false;
    }

    public void flush(double camX, double camY, double camZ, float partialTicks) {
        lastBatchedCount = fastQueue.size();
        if (fastQueue.isEmpty()) {
            return;
        }

        Minecraft.getMinecraft().getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
        RenderHelper.disableStandardItemLighting();
        GlStateManager.blendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GlStateManager.enableBlend();
        GlStateManager.disableCull();
        if (Minecraft.isAmbientOcclusionEnabled()) {
            GlStateManager.shadeModel(GL11.GL_SMOOTH);
        } else {
            GlStateManager.shadeModel(GL11.GL_FLAT);
        }

        Tessellator tessellator = Tessellator.getInstance();
        BufferBuilder buffer = tessellator.getBuffer();
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);

        for (int i = 0, n = fastQueue.size(); i < n; i++) {
            TileEntity te = fastQueue.get(i);
            TileEntitySpecialRenderer<TileEntity> renderer = TileEntityRendererDispatcher.instance.getRenderer(te);
            if (renderer instanceof FastTESR<TileEntity> fast) {
                double rx = te.getPos().getX() - camX;
                double ry = te.getPos().getY() - camY;
                double rz = te.getPos().getZ() - camZ;
                fast.renderTileEntityFast(te, rx, ry, rz, partialTicks, -1, 1.0f, buffer);
            }
        }

        tessellator.draw();
        GlStateManager.shadeModel(GL11.GL_FLAT);
        GlStateManager.color(1.0f, 1.0f, 1.0f, 1.0f);
        GlStateManager.enableCull();
        GlStateManager.disableBlend();
        RenderHelper.enableStandardItemLighting();
        fastQueue.clear();
    }

    public int getLastBatchedCount() {
        return lastBatchedCount;
    }
}
