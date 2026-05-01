package com.aureum.engine.culling;

import com.aureum.engine.backend.CameraState;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HierarchicalVisibilityCullerTest {
    @Test
    void openCornerAroundBlockedSectionStillReachesBehindIt() {
        HierarchicalVisibilityCuller culler = new HierarchicalVisibilityCuller();
        CameraState cam = new CameraState(8.0, 72.0, 8.0, 0f, 0f, 0, 4, 0);

        // Block section (0, 4, 1) completely, and block (0, 3, 2) below;
        // (0, 4, 2) behind the blocked section should still be reached via (1, 4, 1) -> (1, 4, 2) -> (0, 4, 2)
        // or via (0, 5, 1) -> (0, 5, 2) -> (0, 4, 2)!
        final boolean[] reachedBehind = {false};
        int count = culler.collectVisibleSections(
                cam,
                null,
                3,
                (cx, sy, cz) -> (cx == 0 && sy == 4 && cz == 1)
                        ? SectionVisibility.NONE_VISIBLE
                        : SectionVisibility.ALL_VISIBLE,
                (cx, sy, cz, mask) -> {
                    if (cx == 0 && sy == 4 && cz == 2) {
                        reachedBehind[0] = true;
                    }
                },
                true
        );

        assertTrue(count > 0);
        assertTrue(reachedBehind[0], "Section behind a single opaque pillar must still be reached via open air above/beside");
    }

    @Test
    void frustumClassifyBoxDistinguishesOutsideIntersectAndInside() {
        FrustumCuller frustum = new FrustumCuller();
        float[] identity = {
                1, 0, 0, 0,
                0, 1, 0, 0,
                0, 0, 1, 0,
                0, 0, 0, 1
        };
        frustum.setFromMatrix(identity);

        assertEquals(FrustumCuller.INSIDE, frustum.classifyBox(-0.5f, -0.5f, -0.5f, 0.5f, 0.5f, 0.5f));
        assertEquals(FrustumCuller.INTERSECT, frustum.classifyBox(-0.5f, -0.5f, -0.5f, 1.5f, 0.5f, 0.5f));
        assertEquals(FrustumCuller.OUTSIDE, frustum.classifyBox(2.0f, 0.0f, 0.0f, 3.0f, 1.0f, 1.0f));
    }

    @Test
    void regionLevelFrustumCullingMatchesLongRenderDistance16() {
        HierarchicalVisibilityCuller culler = new HierarchicalVisibilityCuller();
        CameraState cam = new CameraState(8.0, 72.0, 8.0, 0f, 0f, 0, 4, 0);
        FrustumCuller frustum = new FrustumCuller();
        // Wide frustum centered at origin covering [-512, 512] in X/Y/Z
        float s = 1.0f / 512.0f;
        float[] wide = {
                s, 0, 0, 0,
                0, s, 0, 0,
                0, 0, s, 0,
                0, 0, 0, 1
        };
        frustum.setFromMatrix(wide);

        int visible = culler.collectVisibleSections(
                cam,
                frustum,
                16,
                (cx, sy, cz) -> SectionVisibility.ALL_VISIBLE,
                (cx, sy, cz, mask) -> {
                },
                true
        );
        // Full 33x33x16 grid at renderDistance=16 fits inside the wide box -> all 17,424 sections visible.
        assertEquals(33 * 33 * 16, visible);
    }

    @Test
    void regionLevelFrustumCacheSupportsMaxRenderDistance32WithoutOverflow() {
        HierarchicalVisibilityCuller culler = new HierarchicalVisibilityCuller();
        CameraState cam = new CameraState(8.0, 72.0, 8.0, 0f, 0f, 7, 4, 7);
        FrustumCuller frustum = new FrustumCuller();
        float s = 1.0f / 2048.0f;
        float[] wide = {
                s, 0, 0, 0,
                0, s, 0, 0,
                0, 0, s, 0,
                0, 0, 0, 1
        };
        frustum.setFromMatrix(wide);

        int visible = culler.collectVisibleSections(
                cam,
                frustum,
                32,
                (cx, sy, cz) -> SectionVisibility.ALL_VISIBLE,
                (cx, sy, cz, mask) -> {
                },
                true
        );
        assertEquals(65 * 65 * 16, visible);
    }

    @Test
    void occlusionCacheReusesReachableSetOnRotationAndUpdatesOnInvalidation() {
        HierarchicalVisibilityCuller culler = new HierarchicalVisibilityCuller();
        CameraState cam = new CameraState(8.0, 72.0, 8.0, 0f, 0f, 0, 4, 0);
        boolean[] wallPlaced = {false};

        int[] lookupCalls = {0};
        SectionPosKey.VisibilityLookup lookup = (cx, sy, cz) -> {
            lookupCalls[0]++;
            if (wallPlaced[0] && cx == 0 && sy == 4 && cz == 1) {
                return SectionVisibility.NONE_VISIBLE;
            }
            return SectionVisibility.ALL_VISIBLE;
        };

        int first = culler.collectVisibleSections(cam, null, 2, lookup, (cx, sy, cz, m) -> {}, true);
        int firstLookups = lookupCalls[0];
        assertTrue(firstLookups > 0);

        // Same section, rotated camera, rebuildOcclusion = false -> 0 visibility lookups!
        lookupCalls[0] = 0;
        CameraState rotated = new CameraState(8.1, 72.0, 8.1, 135f, -20f, 0, 4, 0);
        int cached = culler.collectVisibleSections(rotated, null, 2, lookup, (cx, sy, cz, m) -> {}, false);
        assertEquals(0, lookupCalls[0], "Cached occlusion pass must not re-query section visibility masks");
        assertEquals(first, cached);

        // Place wall and pass rebuildOcclusion = true -> must re-query
        wallPlaced[0] = true;
        int rebuilt = culler.collectVisibleSections(rotated, null, 2, lookup, (cx, sy, cz, m) -> {}, true);
        assertTrue(lookupCalls[0] > 0);
        assertTrue(rebuilt <= first);
    }

    @Test
    void matchesBruteForce3DBfsOnRandomizedObstacleGrid() {
        int radius = 3;
        int diameter = radius * 2 + 1;
        long[][][] grid = new long[16][diameter][diameter];
        java.util.Random rng = new java.util.Random(42L);
        for (int sy = 0; sy < 16; sy++) {
            for (int z = 0; z < diameter; z++) {
                for (int x = 0; x < diameter; x++) {
                    grid[sy][z][x] = rng.nextInt(4) == 0 ? SectionVisibility.NONE_VISIBLE : SectionVisibility.ALL_VISIBLE;
                }
            }
        }
        grid[4][radius][radius] = SectionVisibility.ALL_VISIBLE;

        HierarchicalVisibilityCuller culler = new HierarchicalVisibilityCuller();
        CameraState cam = new CameraState(8.0, 72.0, 8.0, 0f, 0f, 0, 4, 0);
        java.util.Set<Long> cullerVisited = new java.util.HashSet<>();
        culler.collectVisibleSections(
                cam, null, radius,
                (cx, sy, cz) -> grid[sy][cz + radius][cx + radius],
                (cx, sy, cz, m) -> cullerVisited.add(SectionPosKey.packKey(cx, sy, cz)),
                true
        );

        // Brute-force 3D BFS reference
        java.util.Set<Long> bfsVisited = new java.util.HashSet<>();
        java.util.ArrayDeque<int[]> q = new java.util.ArrayDeque<>();
        q.add(new int[]{0, 4, 0});
        bfsVisited.add(SectionPosKey.packKey(0, 4, 0));
        int[][] dirs = {{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
        while (!q.isEmpty()) {
            int[] cur = q.poll();
            if (grid[cur[1]][cur[2] + radius][cur[0] + radius] == SectionVisibility.NONE_VISIBLE) {
                continue;
            }
            for (int[] d : dirs) {
                int nx = cur[0] + d[0], ny = cur[1] + d[1], nz = cur[2] + d[2];
                if (nx < -radius || nx > radius || nz < -radius || nz > radius || ny < 0 || ny >= 16) {
                    continue;
                }
                long k = SectionPosKey.packKey(nx, ny, nz);
                if (bfsVisited.add(k)) {
                    q.add(new int[]{nx, ny, nz});
                }
            }
        }
        // Every section reached by the culler must be reachable in true BFS.
        assertTrue(bfsVisited.containsAll(cullerVisited));
        assertTrue(cullerVisited.contains(SectionPosKey.packKey(0, 4, 0)));
    }
}
