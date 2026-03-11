package com.aureum.engine.backend.gl45;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class RegionVramAllocator {
    public record Block(int offset, int length) {
    }

    public static final int DEFERRED_FRAMES = PersistentRingBuffer.FRAMES_IN_FLIGHT;

    private int capacityVertices;
    private final List<Block> freeList = new ArrayList<>();
    @SuppressWarnings("unchecked")
    private final List<Block>[] deferredFrees = new List[DEFERRED_FRAMES];
    private int usedVertices = 0;

    public RegionVramAllocator(int capacityVertices) {
        if (capacityVertices <= 0) {
            throw new IllegalArgumentException("capacityVertices must be > 0");
        }
        this.capacityVertices = capacityVertices;
        this.freeList.add(new Block(0, capacityVertices));
        for (int i = 0; i < DEFERRED_FRAMES; i++) {
            this.deferredFrees[i] = new ArrayList<>();
        }
    }

    public Block allocate(int vertexCount) {
        if (vertexCount <= 0) {
            throw new IllegalArgumentException("vertexCount must be > 0");
        }
        for (int i = 0; i < freeList.size(); i++) {
            Block free = freeList.get(i);
            if (free.length() >= vertexCount) {
                Block allocated = new Block(free.offset(), vertexCount);
                int remaining = free.length() - vertexCount;
                if (remaining == 0) {
                    freeList.remove(i);
                } else {
                    freeList.set(i, new Block(free.offset() + vertexCount, remaining));
                }
                usedVertices += vertexCount;
                return allocated;
            }
        }
        return null;
    }

    public void grow(int newCapacityVertices) {
        if (newCapacityVertices <= capacityVertices) {
            return;
        }
        int added = newCapacityVertices - capacityVertices;
        freeList.add(new Block(capacityVertices, added));
        capacityVertices = newCapacityVertices;
        freeList.sort(Comparator.comparingInt(Block::offset));
        coalesce();
    }

    public void deferFree(Block block, int frameSlot) {
        if (block == null || block.length() <= 0) {
            return;
        }
        deferredFrees[frameSlot % DEFERRED_FRAMES].add(block);
    }

    public void flushDeferred(int frameSlot) {
        List<Block> pending = deferredFrees[frameSlot % DEFERRED_FRAMES];
        if (pending.isEmpty()) {
            return;
        }
        for (int i = 0, n = pending.size(); i < n; i++) {
            Block block = pending.get(i);
            usedVertices -= block.length();
            freeList.add(block);
        }
        pending.clear();
        freeList.sort(Comparator.comparingInt(Block::offset));
        coalesce();
    }

    public void free(Block block) {
        if (block == null || block.length() <= 0) {
            return;
        }
        usedVertices -= block.length();
        freeList.add(block);
        freeList.sort(Comparator.comparingInt(Block::offset));
        coalesce();
    }

    private void coalesce() {
        for (int i = 0; i < freeList.size() - 1; ) {
            Block cur = freeList.get(i);
            Block next = freeList.get(i + 1);
            if (cur.offset() + cur.length() == next.offset()) {
                freeList.set(i, new Block(cur.offset(), cur.length() + next.length()));
                freeList.remove(i + 1);
            } else {
                i++;
            }
        }
    }

    public int getCapacityVertices() {
        return capacityVertices;
    }

    public int getUsedVertices() {
        return usedVertices;
    }

    public int getFreeBlockCount() {
        return freeList.size();
    }
}
