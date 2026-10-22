package com.aureum.features.entitymodels.cem.expr;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;

public final class CemSmootherStore {
    private static final int MAX_TRACKED_ENTITIES = 4096;
    private static final int MAX_SMOOTHERS_PER_ENTITY = 128;

    private static final class Entry {
        double value;
        long lastNanos;

        Entry(double value, long lastNanos) {
            this.value = value;
            this.lastNanos = lastNanos;
        }
    }

    private final Int2ObjectOpenHashMap<Int2ObjectOpenHashMap<Entry>> perEntity = new Int2ObjectOpenHashMap<>(32);

    public double smooth(int entityId, int smoothId, double target, double fadeUpSec, double fadeDownSec) {
        Int2ObjectOpenHashMap<Entry> entityMap = perEntity.get(entityId);
        if (entityMap == null) {
            if (perEntity.size() >= MAX_TRACKED_ENTITIES) {
                perEntity.clear();
            }
            entityMap = new Int2ObjectOpenHashMap<>(8);
            perEntity.put(entityId, entityMap);
        }
        Entry entry = entityMap.get(smoothId);
        long now = System.nanoTime();
        if (!Double.isFinite(target)) {
            if (entry != null && Double.isFinite(entry.value)) {
                entry.lastNanos = now;
                return entry.value;
            }
            return 0.0;
        }
        if (entry == null) {
            if (entityMap.size() >= MAX_SMOOTHERS_PER_ENTITY) {
                entityMap.clear();
            }
            entityMap.put(smoothId, new Entry(target, now));
            return target;
        }
        if (!Double.isFinite(entry.value)) {
            entry.value = target;
            entry.lastNanos = now;
            return target;
        }
        double dtSec = Math.max(0.0, Math.min(1.0, (now - entry.lastNanos) * 1.0e-9));
        entry.lastNanos = now;
        double fade = target > entry.value ? fadeUpSec : fadeDownSec;
        if (!Double.isFinite(fade) || fade <= 0.0) {
            entry.value = target;
        } else {
            double alpha = 1.0 - Math.exp(-dtSec / fade);
            double next = entry.value + (target - entry.value) * alpha;
            entry.value = Double.isFinite(next) ? next : target;
        }
        return entry.value;
    }

    public void clear() {
        perEntity.clear();
    }
}
