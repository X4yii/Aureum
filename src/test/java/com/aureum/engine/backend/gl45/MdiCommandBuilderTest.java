package com.aureum.engine.backend.gl45;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MdiCommandBuilderTest {
    @Test
    void splitTranslucentSubBatchesNeverMixesRingAndSharedIbo() {
        boolean[] usesRing = {true, true, false, true, false, false};
        int[] regions = {2, 2, 2, 1, 1, 0};
        boolean[] needsLit = {false, false, false, true, true, false};

        List<MdiCommandBuilder.SubBatch> batches = MdiCommandBuilder.splitTranslucentSubBatches(usesRing, regions, needsLit);
        assertEquals(5, batches.size());

        assertEquals(new MdiCommandBuilder.SubBatch(0, 2, true, 2, false), batches.get(0));
        assertEquals(new MdiCommandBuilder.SubBatch(2, 1, false, 2, false), batches.get(1));
        assertEquals(new MdiCommandBuilder.SubBatch(3, 1, true, 1, true), batches.get(2));
        assertEquals(new MdiCommandBuilder.SubBatch(4, 1, false, 1, true), batches.get(3));
        assertEquals(new MdiCommandBuilder.SubBatch(5, 1, false, 0, false), batches.get(4));
    }
}
