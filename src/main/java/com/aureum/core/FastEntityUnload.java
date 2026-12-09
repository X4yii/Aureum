package com.aureum.core;

import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import net.minecraftforge.fml.common.Loader;

import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.RandomAccess;
import java.util.concurrent.CopyOnWriteArrayList;

public final class FastEntityUnload {
    private static volatile int externalModState = -1;

    private FastEntityUnload() {
    }

    public static boolean isExternalUnloadModPresent() {
        int state = externalModState;
        if (state >= 0) {
            return state == 1;
        }
        boolean found = false;
        try {
            found = Loader.isModLoaded("vintagefix") || Loader.isModLoaded("universaltweaks");
        } catch (Throwable ignored) {
        }
        externalModState = found ? 1 : 0;
        return found;
    }

    public static <T> boolean removeAllFast(List<T> target, Collection<?> toRemove) {
        if (target == null || toRemove == null || target.isEmpty() || toRemove.isEmpty()) {
            return false;
        }
        ObjectOpenHashSet<Object> removeSet = new ObjectOpenHashSet<>(toRemove.size());
        removeSet.addAll(toRemove);
        if (target instanceof CopyOnWriteArrayList) {
            return target.removeAll(removeSet);
        }
        if (!(target instanceof RandomAccess)) {
            boolean modified = false;
            Iterator<T> it = target.iterator();
            while (it.hasNext()) {
                if (removeSet.contains(it.next())) {
                    it.remove();
                    modified = true;
                }
            }
            return modified;
        }
        int size = target.size();
        int writeIdx = 0;
        for (int readIdx = 0; readIdx < size; readIdx++) {
            T elem = target.get(readIdx);
            if (!removeSet.contains(elem)) {
                if (writeIdx != readIdx) {
                    target.set(writeIdx, elem);
                }
                writeIdx++;
            }
        }
        if (writeIdx < size) {
            target.subList(writeIdx, size).clear();
            return true;
        }
        return false;
    }
}
