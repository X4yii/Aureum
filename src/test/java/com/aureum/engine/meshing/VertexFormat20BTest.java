package com.aureum.engine.meshing;

import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.*;

class VertexFormat20BTest {
    @Test
    void quantizesExtendedRangeWithoutOverflow() {
        float[] testCoords = {-8.0f, -0.5f, 0.0f, 8.25f, 16.0f, 16.75f, 23.5f};
        for (float c : testCoords) {
            int q = VertexFormat20B.quantizePos(c);
            assertTrue(q >= 0 && q <= 65535);
            float decoded = VertexFormat20B.decodePos(q);
            assertEquals(c, decoded, 0.0f, "Exact power-of-2 mismatch for coord " + c);
        }
        assertEquals(0, VertexFormat20B.quantizePos(-100.0f));
        assertEquals(65535, VertexFormat20B.quantizePos(100.0f));
    }

    @Test
    void writesAligned20ByteVertexCorrectly() {
        assertEquals(20, VertexFormat20B.STRIDE);
        assertEquals(0, VertexFormat20B.OFFSET_COLOR % 4);
        assertEquals(0, VertexFormat20B.OFFSET_UV % 4);
        assertEquals(0, VertexFormat20B.OFFSET_NORMAL_FLAGS % 4);

        try (Arena arena = Arena.ofConfined()) {
            MemorySegment seg = arena.allocate(VertexFormat20B.STRIDE, 16);
            int normalFlags = VertexFormat20B.packNormalAndFlags(0f, 1f, 0f, true);
            VertexFormat20B.writeVertex(seg, 0, -0.25f, 16.5f, 4.0f, 240, 128, 0xFF112233, 0.5f, 0.25f, normalFlags);

            var shortLe = ValueLayout.JAVA_SHORT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
            var intLe = ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);

            assertEquals(-0.25f, VertexFormat20B.decodePos(seg.get(shortLe, 0) & 0xFFFF), 0.001f);
            assertEquals(16.5f, VertexFormat20B.decodePos(seg.get(shortLe, 2) & 0xFFFF), 0.001f);
            assertEquals(4.0f, VertexFormat20B.decodePos(seg.get(shortLe, 4) & 0xFFFF), 0.001f);
            assertEquals(240, seg.get(ValueLayout.JAVA_BYTE, 6) & 0xFF);
            assertEquals(128, seg.get(ValueLayout.JAVA_BYTE, 7) & 0xFF);
            assertEquals(0xFF112233, seg.get(intLe, 8));
            assertEquals(normalFlags, seg.get(intLe, 16));
            assertEquals(127, (normalFlags >>> 24) & 0xFF);
            assertEquals(0, (VertexFormat20B.packNormalAndFlags(0f, 1f, 0f, false) >>> 24) & 0xFF);
        }
    }
}
