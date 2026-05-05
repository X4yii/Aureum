package com.aureum.engine;

import com.aureum.engine.culling.SectionPosKey;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ChunkLoadSchedulerTest {
    @Test
    void prioritizesCloserChunksWithMildFovBias() {
        double[] look = ChunkLoadScheduler.lookVectorFromAngles(0.0f, 0.0f); // +Z

        // Equal distance from center of chunk (0, 4, 0): 4 chunks ahead (+Z) vs 4 chunks behind (-Z)
        double ahead = ChunkLoadScheduler.computePriorityScore(8.0, 72.0, 8.0, look[0], look[1], look[2], 0, 4, 4);
        double behind = ChunkLoadScheduler.computePriorityScore(8.0, 72.0, 8.0, look[0], look[1], look[2], 0, 4, -4);
        assertTrue(ahead < behind, "In-FOV section should have slightly higher priority (lower score)");

        // Much closer section behind should still beat distant section ahead (distance dominates)
        double closeBehind = ChunkLoadScheduler.computePriorityScore(8.0, 72.0, 8.0, look[0], look[1], look[2], 0, 4, -1);
        double farAhead = ChunkLoadScheduler.computePriorityScore(8.0, 72.0, 8.0, look[0], look[1], look[2], 0, 4, 6);
        assertTrue(closeBehind < farAhead, "Distance must dominate over mild FOV bias");
    }

    @Test
    void sortsCandidatesByScoreAscending() {
        ChunkLoadScheduler scheduler = new ChunkLoadScheduler();
        long far = SectionPosKey.packKey(10, 4, 10);
        long near = SectionPosKey.packKey(1, 4, 1);
        long mid = SectionPosKey.packKey(5, 4, 5);

        scheduler.addCandidate(far, 5000.0);
        scheduler.addCandidate(near, 100.0);
        scheduler.addCandidate(mid, 1200.0);
        scheduler.sortByScoreAscending();

        assertEquals(near, scheduler.getSortedKey(0));
        assertEquals(mid, scheduler.getSortedKey(1));
        assertEquals(far, scheduler.getSortedKey(2));
    }

    @Test
    void radialChunkTraversalVisitsAllSquareChunksIncludingCornersInOrder() {
        for (int r : new int[]{1, 2, 6, 8}) {
            int[] lastDist = {-1};
            java.util.HashSet<Long> visited = new java.util.HashSet<>();
            ChunkLoadScheduler.forEachRadialChunk(10, -5, r, (cx, cz) -> {
                int dx = cx - 10;
                int dz = cz + 5;
                assertTrue(Math.abs(dx) <= r && Math.abs(dz) <= r);
                int d2 = dx * dx + dz * dz;
                assertTrue(d2 >= lastDist[0], "Radial traversal must be non-decreasing in distance");
                lastDist[0] = d2;
                assertTrue(visited.add((((long) cx) << 32) | (cz & 0xFFFFFFFFL)), "Duplicate chunk visited");
            });
            int expected = (2 * r + 1) * (2 * r + 1);
            assertEquals(expected, visited.size(), "Must visit entire (2r+1)^2 square for r=" + r);
            assertTrue(visited.contains((((long) (10 - r)) << 32) | ((-5 - r) & 0xFFFFFFFFL)));
            assertTrue(visited.contains((((long) (10 + r)) << 32) | ((-5 + r) & 0xFFFFFFFFL)));
        }
    }

    @Test
    void radialWatchdogWindowCoversEntireRingAcrossFrames() {
        java.util.HashSet<Long> full = new java.util.HashSet<>();
        ChunkLoadScheduler.forEachRadialChunk(-114, 21, 8, (cx, cz) ->
                full.add((((long) cx) << 32) | (cz & 0xFFFFFFFFL)));

        java.util.HashSet<Long> windowed = new java.util.HashSet<>();
        int cursor = 0;
        for (int frame = 0; frame < 10; frame++) {
            cursor = ChunkLoadScheduler.scanRadialWindow(-114, 21, 8, cursor, 48, (cx, cz) -> {
                windowed.add((((long) cx) << 32) | (cz & 0xFFFFFFFFL));
                return true;
            });
        }
        assertEquals(full, windowed, "Watchdog window must visit every single radial chunk within a few frames");
    }

    @Test
    void highAltitudeColumnPrioritizesTerrainBelowOverDistantCanopy() {
        double[] look = ChunkLoadScheduler.lookVectorFromAngles(0.0f, 30.0f);
        // Player flying high at Y=114: section sy=4 (terrain at Y=64..80) in nearby chunk (0, 2)
        // must beat canopy section sy=5 in a farther chunk (0, 4).
        double nearTerrain = ChunkLoadScheduler.computePriorityScore(8.0, 114.0, 8.0, look[0], look[1], look[2], 0, 4, 2);
        double farCanopy = ChunkLoadScheduler.computePriorityScore(8.0, 114.0, 8.0, look[0], look[1], look[2], 0, 5, 4);
        assertTrue(nearTerrain < farCanopy);
    }
}
