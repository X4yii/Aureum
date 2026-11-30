package com.aureum.engine.pipeline;

import com.aureum.AureumMod;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.tileentity.TileEntity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

public final class FastTesrBatcher {
    private final List<TileEntity> fastQueue = new ArrayList<>(64);
    private final List<TileEntitySpecialRenderer<TileEntity>> fastRenderers = new ArrayList<>(64);
    private final Set<Class<?>> warnedTesrClasses = Collections.newSetFromMap(new IdentityHashMap<>());
    private int lastBatchedCount = 0;

    public void beginPass() {
        fastQueue.clear();
        fastRenderers.clear();
    }

    public boolean tryEnqueue(TileEntity te, TileEntitySpecialRenderer<TileEntity> renderer) {
        if (renderer == null || !te.hasFastRenderer()) {
            return false;
        }
        fastQueue.add(te);
        fastRenderers.add(renderer);
        return true;
    }

    public void flush(WorldClient world, double camX, double camY, double camZ, float partialTicks, int pass) {
        lastBatchedCount = fastQueue.size();
        if (fastQueue.isEmpty()) {
            return;
        }

        TileEntityRendererDispatcher dispatcher = TileEntityRendererDispatcher.instance;
        Tessellator tessellator = Tessellator.getInstance();
        BufferBuilder buffer = tessellator.getBuffer();
        dispatcher.preDrawBatch();
        try {
            for (int i = 0, n = fastQueue.size(); i < n; i++) {
                TileEntity te = fastQueue.get(i);
                if (te.isInvalid() || (world != null && !world.isBlockLoaded(te.getPos(), false))) {
                    continue;
                }
                if (te.getDistanceSq(camX, camY, camZ) >= te.getMaxRenderDistanceSquared()) {
                    continue;
                }
                TileEntitySpecialRenderer<TileEntity> renderer = fastRenderers.get(i);
                double rx = te.getPos().getX() - camX;
                double ry = te.getPos().getY() - camY;
                double rz = te.getPos().getZ() - camZ;
                try {
                    renderer.renderTileEntityFast(te, rx, ry, rz, partialTicks, -1, 1.0f, buffer);
                } catch (Throwable t) {
                    if (t instanceof OutOfMemoryError oom) {
                        throw oom;
                    }
                    if (warnedTesrClasses.add(te.getClass())) {
                        AureumMod.LOGGER.warn("FastTESR {} threw during batch; isolating tile entity.", te.getClass().getName(), t);
                    }
                } finally {
                    buffer.setTranslation(0.0, 0.0, 0.0);
                }
            }
        } finally {
            buffer.setTranslation(0.0, 0.0, 0.0);
            dispatcher.drawBatch(pass);
            fastQueue.clear();
            fastRenderers.clear();
        }
    }

    public int getLastBatchedCount() {
        return lastBatchedCount;
    }
}
