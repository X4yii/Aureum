package com.aureum.engine.meshing;

import com.aureum.core.memory.OffHeapArenaManager;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.engine.backend.RenderPassType;
import com.aureum.engine.culling.SectionVisibility;
import org.junit.jupiter.api.Test;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.*;

class ChunkPipelineOptimizationTest {
    private static final ValueLayout.OfShort SHORT_LE = ValueLayout.JAVA_SHORT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);

    @Test
    void urgentRebuildTasksAlwaysPrecedeBackgroundExplorationTasks() {
        // Urgent task at distance 400^2 must sort BEFORE background task at distance 1^2
        assertTrue(ChunkMeshingPipeline.compareTaskPriority(true, 160_000.0, 10L, false, 1.0, 1L) < 0);
        assertTrue(ChunkMeshingPipeline.compareTaskPriority(false, 1.0, 1L, true, 160_000.0, 10L) > 0);
        // Same urgency sorts by distance ascending
        assertTrue(ChunkMeshingPipeline.compareTaskPriority(true, 16.0, 5L, true, 64.0, 1L) < 0);
        assertTrue(ChunkMeshingPipeline.compareTaskPriority(false, 256.0, 2L, false, 1024.0, 1L) < 0);
    }

    @Test
    void quadEncoderZeroCopyPacksBucketsAndTranslucentCentroidsAccurately() {
        try (OffHeapArenaManager arena = new OffHeapArenaManager(1024 * 1024)) {
            QuadEncoder encoder = new QuadEncoder();
            int nfUp = VertexFormat20B.packNormalAndFlags(0f, 1f, 0f, true);

            encoder.emitRawQuad(
                    RenderPassType.SOLID,
                    FacingBucket.UP,
                    1f, 2f, 3f, 0f, 0f,
                    1f, 2f, 4f, 0f, 1f,
                    2f, 2f, 4f, 1f, 1f,
                    2f, 2f, 3f, 1f, 0f,
                    0xFFFFFFFF,
                    240, 128,
                    nfUp
            );
            encoder.emitRawQuad(
                    RenderPassType.TRANSLUCENT,
                    FacingBucket.UP,
                    0f, 1f, 0f, 0f, 0f,
                    0f, 1f, 2f, 0f, 1f,
                    2f, 1f, 2f, 1f, 1f,
                    2f, 1f, 0f, 1f, 0f,
                    0x80FFFFFF,
                    160, 255,
                    nfUp
            );

            try (ChunkRenderBackend.SectionMeshData mesh = encoder.build(arena, 1, 2, 3, SectionVisibility.ALL_VISIBLE, 7)) {
                ChunkRenderBackend.PassMeshData solid = mesh.passes[RenderPassType.SOLID.ordinal()];
                assertEquals(4, solid.totalVertices);
                assertEquals(4, solid.bucketVertexCounts[FacingBucket.UP.index]);
                assertEquals(0, solid.bucketVertexOffsets[FacingBucket.UP.index]);

                MemorySegment seg = solid.vertexBuffer.segment();
                float decodedX = VertexFormat20B.decodePos(seg.get(SHORT_LE, 0) & 0xFFFF);
                float decodedY = VertexFormat20B.decodePos(seg.get(SHORT_LE, 2) & 0xFFFF);
                float decodedZ = VertexFormat20B.decodePos(seg.get(SHORT_LE, 4) & 0xFFFF);
                assertEquals(1.0f, decodedX, 1e-4f);
                assertEquals(2.0f, decodedY, 1e-4f);
                assertEquals(3.0f, decodedZ, 1e-4f);
                assertEquals(240, seg.get(ValueLayout.JAVA_BYTE, VertexFormat20B.OFFSET_LIGHT) & 0xFF);
                assertEquals(128, seg.get(ValueLayout.JAVA_BYTE, VertexFormat20B.OFFSET_LIGHT + 1) & 0xFF);

                ChunkRenderBackend.PassMeshData trans = mesh.passes[RenderPassType.TRANSLUCENT.ordinal()];
                assertEquals(4, trans.totalVertices);
                assertEquals(4, trans.bucketVertexCounts[FacingBucket.UNASSIGNED.index]);
                assertNotNull(trans.quadCentroids);
                assertEquals(3, trans.quadCentroids.length);
                assertEquals(1.0f, trans.quadCentroids[0], 1e-5f);
                assertEquals(1.0f, trans.quadCentroids[1], 1e-5f);
                assertEquals(1.0f, trans.quadCentroids[2], 1e-5f);
            }
        }
    }
}
