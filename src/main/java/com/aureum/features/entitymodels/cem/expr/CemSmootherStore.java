package com.aureum.features.entitymodels.cem.expr;

import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;

public final class CemSmootherStore {
    public static final int MAX_TRACKED_ENTITIES = 4096;
    public static final int MAX_SMOOTHERS_PER_ENTITY = 128;

    private static final class Entry {
        double value;
        long lastNanos;

        Entry(double value, long lastNanos) {
            this.value = value;
            this.lastNanos = lastNanos;
        }
    }

    private final Int2ObjectLinkedOpenHashMap<Int2ObjectLinkedOpenHashMap<Entry>> perEntity =
            new Int2ObjectLinkedOpenHashMap<>(32);

    public double smooth(int entityId, int smoothId, double target, double fadeUpSec, double fadeDownSec) {
        Int2ObjectLinkedOpenHashMap<Entry> entityMap = perEntity.getAndMoveToLast(entityId);
        if (entityMap == null) {
            while (perEntity.size() >= MAX_TRACKED_ENTITIES) {
                perEntity.removeFirst();
            }
            entityMap = new Int2ObjectLinkedOpenHashMap<>(8);
            perEntity.put(entityId, entityMap);
        }
        Entry entry = entityMap.getAndMoveToLast(smoothId);
        long now = System.nanoTime();
        if (!Double.isFinite(target)) {
            if (entry != null && Double.isFinite(entry.value)) {
                entry.lastNanos = now;
                return entry.value;
            }
            return 0.0;
        }
        if (entry == null) {
            while (entityMap.size() >= MAX_SMOOTHERS_PER_ENTITY) {
                entityMap.removeFirst();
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

    public int getTrackedEntityCount() {
        return perEntity.size();
    }

    public boolean hasEntity(int entityId) {
        return perEntity.containsKey(entityId);
    }

    public void clear() {
        perEntity.clear();
    }
}
