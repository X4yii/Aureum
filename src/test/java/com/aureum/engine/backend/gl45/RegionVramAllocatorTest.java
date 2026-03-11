package com.aureum.engine.backend.gl45;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RegionVramAllocatorTest {
    @Test
    void allocatesFreesAndCoalescesAdjacentHoles() {
        RegionVramAllocator alloc = new RegionVramAllocator(100);
        var b1 = alloc.allocate(30);
        var b2 = alloc.allocate(40);
        var b3 = alloc.allocate(30);
        assertNotNull(b1);
        assertNotNull(b2);
        assertNotNull(b3);
        assertNull(alloc.allocate(1));
        assertEquals(100, alloc.getUsedVertices());

        alloc.free(b1);
        alloc.free(b3);
        assertEquals(2, alloc.getFreeBlockCount());

        alloc.free(b2);
        assertEquals(0, alloc.getUsedVertices());
        assertEquals(1, alloc.getFreeBlockCount());

        var full = alloc.allocate(100);
        assertNotNull(full);
        assertEquals(0, full.offset());
    }

    @Test
    void growPreservesExistingBlocksAndAddsCapacity() {
        RegionVramAllocator alloc = new RegionVramAllocator(64);
        var b1 = alloc.allocate(64);
        assertNotNull(b1);
        assertNull(alloc.allocate(16));

        alloc.grow(192);
        assertEquals(192, alloc.getCapacityVertices());
        assertEquals(64, alloc.getUsedVertices());

        var b2 = alloc.allocate(128);
        assertNotNull(b2);
        assertEquals(64, b2.offset());
        assertEquals(192, alloc.getUsedVertices());
    }

    @Test
    void deferredFreesRemainProtectedUntilFrameSlotRotates() {
        RegionVramAllocator alloc = new RegionVramAllocator(64);
        var b1 = alloc.allocate(64);
        assertNotNull(b1);

        alloc.deferFree(b1, 0);
        assertEquals(64, alloc.getUsedVertices());
        assertNull(alloc.allocate(64));

        alloc.flushDeferred(1);
        alloc.flushDeferred(2);
        assertEquals(64, alloc.getUsedVertices());

        alloc.flushDeferred(0);
        assertEquals(0, alloc.getUsedVertices());
        assertNotNull(alloc.allocate(64));
    }
}
