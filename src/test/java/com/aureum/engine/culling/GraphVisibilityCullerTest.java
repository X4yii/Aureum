package com.aureum.engine.culling;

import com.aureum.engine.backend.CameraState;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class GraphVisibilityCullerTest {
    @Test
    void cachesBfsOnRotationAndRespectsNoneVisible() {
        GraphVisibilityCuller culler = new GraphVisibilityCuller();
        CameraState cam = new CameraState(8.0, 70.0, 8.0, 0f, 0f, 0, 4, 0);

        AtomicInteger lookupCalls = new AtomicInteger();
        int count1 = culler.collectVisibleSections(
                cam,
                null,
                2,
                (cx, sy, cz) -> {
                    lookupCalls.incrementAndGet();
                    return (cx == 1 && sy == 4 && cz == 0) ? SectionVisibility.NONE_VISIBLE : SectionVisibility.ALL_VISIBLE;
                },
                (cx, sy, cz, mask) -> {
                },
                true
        );
        assertTrue(count1 > 0);
        int firstLookups = lookupCalls.get();

        // Rotation only (rebuildBfs = false) should not re-run BFS
        int count2 = culler.collectVisibleSections(
                cam,
                null,
                2,
                (cx, sy, cz) -> {
                    lookupCalls.incrementAndGet();
                    return SectionVisibility.ALL_VISIBLE;
                },
                (cx, sy, cz, mask) -> {
                },
                false
        );
        assertEquals(count1, count2);
        assertEquals(firstLookups, lookupCalls.get());

        AtomicInteger bfsTotal = new AtomicInteger();
        culler.forEachBfsSection((cx, sy, cz) -> bfsTotal.incrementAndGet());
        assertEquals(count1, bfsTotal.get());
    }
}
