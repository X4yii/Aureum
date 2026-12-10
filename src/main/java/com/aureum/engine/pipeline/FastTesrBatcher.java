package com.aureum.engine.pipeline;

import com.aureum.AureumMod;
import com.aureum.mixin.client.TileEntityRendererDispatcherAccessor;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.tileentity.TileEntity;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

public final class FastTesrBatcher {
    private final List<TileEntity> fastQueue = new ArrayList<>(64);
    private final List<TileEntitySpecialRenderer<TileEntity>> fastRenderers = new ArrayList<>(64);
    private boolean[] fastNeedsLoadCheck = new boolean[64];
    private final Set<Class<?>> warnedTesrClasses = Collections.newSetFromMap(new IdentityHashMap<>());
    private int lastBatchedCount = 0;

    public void beginPass() {
        fastQueue.clear();
        fastRenderers.clear();
    }

    public boolean tryEnqueue(TileEntity te, TileEntitySpecialRenderer<TileEntity> renderer, boolean needsLoadCheck) {
        if (te == null || renderer == null || !te.hasFastRenderer()) {
            return false;
        }
        int idx = fastQueue.size();
        if (idx >= fastNeedsLoadCheck.length) {
            fastNeedsLoadCheck = Arrays.copyOf(fastNeedsLoadCheck, fastNeedsLoadCheck.length * 2);
        }
        fastNeedsLoadCheck[idx] = needsLoadCheck;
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
        BufferBuilder buffer = ((TileEntityRendererDispatcherAccessor) dispatcher).getBatchBuffer().getBuffer();
        dispatcher.preDrawBatch();
        try {
            for (int i = 0, n = fastQueue.size(); i < n; i++) {
                TileEntity te = fastQueue.get(i);
                if (te.isInvalid() || (fastNeedsLoadCheck[i] && world != null && !world.isBlockLoaded(te.getPos(), false))) {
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
