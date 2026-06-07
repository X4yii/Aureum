package com.aureum.engine.pipeline;

import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.Entity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public final class EntityBatchRenderer {
    private static final AtomicInteger NEXT_CLASS_ID = new AtomicInteger(1);
    private static final ClassValue<Integer> CLASS_IDS = new ClassValue<>() {
        @Override
        protected Integer computeValue(Class<?> type) {
            return NEXT_CLASS_ID.getAndIncrement();
        }
    };
    private static final Comparator<Entity> BY_CLASS = Comparator.comparingInt(e -> CLASS_IDS.get(e.getClass()));

    private final List<Entity> queue = new ArrayList<>(128);
    private int lastRenderedCount = 0;

    public void beginPass() {
        queue.clear();
    }

    public void enqueue(Entity entity) {
        queue.add(entity);
    }

    public void flush(RenderManager renderManager, float partialTicks, boolean sortByType) {
        lastRenderedCount = queue.size();
        if (queue.isEmpty()) {
            return;
        }
        if (sortByType && queue.size() > 4) {
            queue.sort(BY_CLASS);
        }
        for (int i = 0, n = queue.size(); i < n; i++) {
            renderManager.renderEntityStatic(queue.get(i), partialTicks, false);
        }
        queue.clear();
    }

    public int getLastRenderedCount() {
        return lastRenderedCount;
    }
}
