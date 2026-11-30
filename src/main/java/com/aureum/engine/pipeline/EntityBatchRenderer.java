package com.aureum.engine.pipeline;

import com.aureum.AureumMod;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.Entity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

public final class EntityBatchRenderer {
    private final List<Entity> queue = new ArrayList<>(128);
    private final Set<Class<?>> warnedEntityClasses = Collections.newSetFromMap(new IdentityHashMap<>());
    private int lastRenderedCount = 0;

    public void beginPass() {
        queue.clear();
    }

    public void enqueue(Entity entity) {
        queue.add(entity);
    }

    public void flush(RenderManager renderManager, float partialTicks) {
        lastRenderedCount = queue.size();
        if (queue.isEmpty()) {
            return;
        }
        for (int i = 0, n = queue.size(); i < n; i++) {
            Entity entity = queue.get(i);
            try {
                renderManager.renderEntityStatic(entity, partialTicks, false);
            } catch (Throwable t) {
                if (t instanceof OutOfMemoryError oom) {
                    throw oom;
                }
                if (warnedEntityClasses.add(entity.getClass())) {
                    AureumMod.LOGGER.warn("Entity renderer {} threw during pass; isolating entity.", entity.getClass().getName(), t);
                }
            }
        }
        queue.clear();
    }

    public int getLastRenderedCount() {
        return lastRenderedCount;
    }
}
