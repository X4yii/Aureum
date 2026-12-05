package com.aureum.engine.pipeline;

import com.aureum.AureumMod;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.Entity;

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
        flushWithConsumer(entity -> renderManager.renderEntityStatic(entity, partialTicks, false));
    }

    public void flushWithConsumer(Consumer<Entity> renderAction) {
        lastRenderedCount = queue.size();
        if (queue.isEmpty()) {
            return;
        }
        try {
            if (queue.size() <= 2) {
                for (int i = 0, n = queue.size(); i < n; i++) {
                    invokeSafely(queue.get(i), renderAction);
                }
                return;
            }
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
            for (int b = 0, bn = activeBuckets.size(); b < bn; b++) {
                ArrayList<Entity> bucket = activeBuckets.get(b);
                for (int i = 0, n = bucket.size(); i < n; i++) {
                    invokeSafely(bucket.get(i), renderAction);
                }
            }
        } finally {
            queue.clear();
            clearActiveBuckets();
        }
    }

    private void invokeSafely(Entity entity, Consumer<Entity> renderAction) {
        try {
            renderAction.accept(entity);
        } catch (Throwable t) {
            if (t instanceof OutOfMemoryError oom) {
                throw oom;
            }
            if (warnedEntityClasses.add(entity.getClass())) {
                AureumMod.LOGGER.warn("Entity renderer {} threw during pass; isolating entity.", entity.getClass().getName(), t);
            }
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
