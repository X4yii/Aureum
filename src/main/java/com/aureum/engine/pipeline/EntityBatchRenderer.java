package com.aureum.engine.pipeline;

import com.aureum.AureumMod;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.Entity;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

public final class EntityBatchRenderer {
    private final List<Entity> queue = new ArrayList<>(128);
    private final IdentityHashMap<Class<?>, ArrayList<Entity>> bucketsByClass = new IdentityHashMap<>(32);
    private final List<ArrayList<Entity>> activeBuckets = new ArrayList<>(32);
    private final Set<Class<?>> warnedEntityClasses = Collections.newSetFromMap(new IdentityHashMap<>());
    private int lastRenderedCount = 0;

    public void beginPass() {
        queue.clear();
        clearActiveBuckets();
    }

    public void enqueue(Entity entity) {
        if (entity != null) {
            queue.add(entity);
        }
    }

    public void flush(RenderManager renderManager, float partialTicks) {
        flushInternal(renderManager, partialTicks, null, true);
    }

    public void flushPreservingOrder(RenderManager renderManager, float partialTicks) {
        flushInternal(renderManager, partialTicks, null, false);
    }

    public void flushWithConsumer(Consumer<Entity> renderAction) {
        flushInternal(null, 0.0f, renderAction, true);
    }

    private void flushInternal(
            RenderManager renderManager,
            float partialTicks,
            Consumer<Entity> renderAction,
            boolean allowClassBucketing
    ) {
        lastRenderedCount = queue.size();
        if (queue.isEmpty()) {
            return;
        }
        int baseModelViewDepth = renderAction == null
                ? GL11.glGetInteger(GL11.GL_MODELVIEW_STACK_DEPTH)
                : -1;
        try {
            if (!allowClassBucketing || queue.size() <= 2) {
                for (int i = 0, n = queue.size(); i < n; i++) {
                    invokeEntitySafely(queue.get(i), renderManager, partialTicks, renderAction, baseModelViewDepth);
                }
                return;
            }
            groupIntoBuckets();
            for (int b = 0, bn = activeBuckets.size(); b < bn; b++) {
                ArrayList<Entity> bucket = activeBuckets.get(b);
                for (int i = 0, n = bucket.size(); i < n; i++) {
                    invokeEntitySafely(bucket.get(i), renderManager, partialTicks, renderAction, baseModelViewDepth);
                }
            }
        } finally {
            queue.clear();
            clearActiveBuckets();
        }
    }

    private void groupIntoBuckets() {
        for (int i = 0, n = queue.size(); i < n; i++) {
            Entity entity = queue.get(i);
            Class<?> cls = entity.getClass();
            ArrayList<Entity> bucket = bucketsByClass.get(cls);
            if (bucket == null) {
                bucket = new ArrayList<>(8);
                bucketsByClass.put(cls, bucket);
            }
            if (bucket.isEmpty()) {
                activeBuckets.add(bucket);
            }
            bucket.add(entity);
        }
    }

    private void invokeEntitySafely(
            Entity entity,
            RenderManager renderManager,
            float partialTicks,
            Consumer<Entity> renderAction,
            int baseModelViewDepth
    ) {
        try {
            if (renderAction != null) {
                renderAction.accept(entity);
            } else {
                renderManager.renderEntityStatic(entity, partialTicks, false);
            }
        } catch (Throwable t) {
            if (t instanceof OutOfMemoryError oom) {
                throw oom;
            }
            if (baseModelViewDepth > 0) {
                restoreModelViewStackDepth(baseModelViewDepth);
            }
            if (warnedEntityClasses.add(entity.getClass())) {
                AureumMod.LOGGER.warn("Entity renderer {} threw during pass; isolating entity.", entity.getClass().getName(), t);
            }
        }
    }

    static void restoreModelViewStackDepth(int expectedDepth) {
        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
        int currentDepth = GL11.glGetInteger(GL11.GL_MODELVIEW_STACK_DEPTH);
        while (currentDepth > expectedDepth) {
            GlStateManager.popMatrix();
            currentDepth--;
        }
    }

    private void clearActiveBuckets() {
        for (int i = 0, n = activeBuckets.size(); i < n; i++) {
            activeBuckets.get(i).clear();
        }
        activeBuckets.clear();
    }

    public int getLastRenderedCount() {
        return lastRenderedCount;
    }
}
