package com.aureum.engine.backend.gl45;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

public final class RegionVramAllocator {
    public record Block(int offset, int length) {
    }

    private record DeferredEntry(Block block, long frameId) {
    }

    private int capacityVertices;
    private final List<Block> freeList = new ArrayList<>();
    private final ArrayDeque<DeferredEntry> deferredFrees = new ArrayDeque<>();
    private int usedVertices = 0;

    public RegionVramAllocator(int capacityVertices) {
        if (capacityVertices <= 0) {
            throw new IllegalArgumentException("capacityVertices must be > 0");
        }
        this.capacityVertices = capacityVertices;
        this.freeList.add(new Block(0, capacityVertices));
    }

    public Block allocate(int vertexCount) {
        if (vertexCount <= 0) {
            throw new IllegalArgumentException("vertexCount must be > 0");
        }
        for (int i = 0, n = freeList.size(); i < n; i++) {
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
        Block tail = new Block(capacityVertices, added);
        capacityVertices = newCapacityVertices;
        insertSortedAndCoalesce(tail);
    }

    public void deferFree(Block block, long frameId) {
        if (block == null || block.length() <= 0) {
            return;
        }
        deferredFrees.addLast(new DeferredEntry(block, frameId));
    }

    public void flushDeferred(long completedFrameId) {
        if (deferredFrees.isEmpty()) {
            return;
        }
        boolean anyFreed = false;
        int remaining = deferredFrees.size();
        for (int i = 0; i < remaining; i++) {
            DeferredEntry entry = deferredFrees.pollFirst();
            if (entry.frameId() <= completedFrameId) {
                if (isValidBlock(entry.block())) {
                    usedVertices = Math.max(0, usedVertices - entry.block().length());
                    insertSorted(entry.block());
                    anyFreed = true;
                }
            } else {
                deferredFrees.addLast(entry);
            }
        }
        if (anyFreed) {
            coalesceLinear();
        }
    }

    public void free(Block block) {
        if (!isValidBlock(block)) {
            return;
        }
        usedVertices = Math.max(0, usedVertices - block.length());
        insertSortedAndCoalesce(block);
    }

    private boolean isValidBlock(Block block) {
        if (block == null || block.length() <= 0 || block.offset() < 0) {
            return false;
        }
        return (long) block.offset() + (long) block.length() <= capacityVertices;
    }

    private void insertSortedAndCoalesce(Block block) {
        insertSorted(block);
        coalesceLinear();
    }

    private void insertSorted(Block block) {
        int lo = 0;
        int hi = freeList.size();
        int targetOffset = block.offset();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (freeList.get(mid).offset() < targetOffset) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        freeList.add(lo, block);
    }

    private void coalesceLinear() {
        int size = freeList.size();
        if (size <= 1) {
            return;
        }
        int writeIdx = 0;
        Block current = freeList.get(0);
        for (int readIdx = 1; readIdx < size; readIdx++) {
            Block next = freeList.get(readIdx);
            int currentEnd = current.offset() + current.length();
            if (currentEnd >= next.offset()) {
                int mergedEnd = Math.max(currentEnd, next.offset() + next.length());
                current = new Block(current.offset(), mergedEnd - current.offset());
            } else {
                freeList.set(writeIdx++, current);
                current = next;
            }
        }
        freeList.set(writeIdx++, current);
        if (writeIdx < size) {
            freeList.subList(writeIdx, size).clear();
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

    public boolean hasPendingDeferredFrees() {
        return !deferredFrees.isEmpty();
    }

    public int getDeferredCount() {
        return deferredFrees.size();
    }
}
