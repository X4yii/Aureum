package com.aureum.engine.culling;

import com.aureum.api.spi.AureumSpiRegistry;
import com.aureum.api.spi.IOcclusionHintProvider;
import com.aureum.engine.EngineConstants;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.meshing.FacingBucket;

public final class HierarchicalVisibilityCuller {
    private static final int MAX_DIAMETER = EngineConstants.MAX_RENDER_DISTANCE * 2 + 3;
    private static final int GRID_Y = EngineConstants.WORLD_SECTIONS_Y;
    private static final int GRID_SIZE = MAX_DIAMETER * MAX_DIAMETER * GRID_Y;
    private static final int REGION_SHIFT_X = EngineConstants.REGION_SHIFT_X;
    private static final int REGION_SHIFT_Y = EngineConstants.REGION_SHIFT_Y;
    private static final int REGION_SHIFT_Z = EngineConstants.REGION_SHIFT_Z;
    private static final int MAX_REGIONS_XZ = ((EngineConstants.MAX_RENDER_DISTANCE * 2 + 1) >> REGION_SHIFT_X) + 3;
    private static final int REGIONS_Y = GRID_Y >>> REGION_SHIFT_Y;

    // 6-bit outgoing face mask per section in the current frame's DP grid (0 = unvisited, bit 6 = visited).
    private static final byte VISITED_FLAG = 0x40;
    private final byte[] outMaskGrid = new byte[GRID_SIZE];
    private final int[] occludedX = new int[GRID_SIZE];
    private final int[] occludedY = new int[GRID_SIZE];
    private final int[] occludedZ = new int[GRID_SIZE];
    private final byte[] regionFrustumCache = new byte[MAX_REGIONS_XZ * REGIONS_Y * MAX_REGIONS_XZ];

    private final int[] reachableX = new int[GRID_SIZE];
    private final int[] reachableY = new int[GRID_SIZE];
    private final int[] reachableZ = new int[GRID_SIZE];
    private int reachableCount = 0;
    private int cachedStartCx = Integer.MIN_VALUE;
    private int cachedStartSy = Integer.MIN_VALUE;
    private int cachedStartCz = Integer.MIN_VALUE;
    private int cachedRadius = -1;

    public void invalidateCache() {
        cachedRadius = -1;
    }

    // Precomputed 6x6 -> 6-bit transition table: TRANSITION[inFace][visMaskLow?]: computed inline via bit shifts.
    private static int outFacesForInFace(long visMask, int inFace) {
        return (int) ((visMask >>> (inFace * 6)) & 0x3FL);
    }

    public int collectVisibleSections(
            CameraState camera,
            FrustumCuller frustum,
            int renderDistanceChunks,
            SectionPosKey.VisibilityLookup visibilityLookup,
            SectionPosKey.SectionConsumer consumer,
            boolean rebuildOcclusion
    ) {
        return collectVisibleSections(camera, camera, frustum, renderDistanceChunks, visibilityLookup, consumer, rebuildOcclusion);
    }

    public int collectVisibleSections(
            CameraState camera,
            CameraState frustumOriginCamera,
            FrustumCuller frustum,
            int renderDistanceChunks,
            SectionPosKey.VisibilityLookup visibilityLookup,
            SectionPosKey.SectionConsumer consumer,
            boolean rebuildOcclusion
    ) {
        int radius = Math.max(1, Math.min(EngineConstants.MAX_RENDER_DISTANCE, renderDistanceChunks));
        int diameter = radius * 2 + 1;
        int startCx = camera.chunkX();
        int startSy = Math.max(0, Math.min(15, camera.sectionY()));
        int startCz = camera.chunkZ();
        int minCx = startCx - radius;
        int minCz = startCz - radius;

        double camX = camera.x();
        double camY = camera.y();
        double camZ = camera.z();
        CameraState fCam = frustumOriginCamera != null ? frustumOriginCamera : camera;
        double fCamX = fCam.x();
        double fCamY = fCam.y();
        double fCamZ = fCam.z();

        boolean needRebuild = rebuildOcclusion
                || radius != cachedRadius
                || startCx != cachedStartCx
                || startSy != cachedStartSy
                || startCz != cachedStartCz;
        if (needRebuild) {
            rebuildOcclusionGraph(startCx, startSy, startCz, radius, diameter, minCx, minCz, visibilityLookup);
        }

        // Pre-classify active RenderRegions (8x4x8 sections = 128x64x128 blocks) against the frustum
        // so INSIDE regions skip all 256 per-section tests and OUTSIDE regions are rejected immediately.
        int minRegX = minCx >> REGION_SHIFT_X;
        int maxRegX = (startCx + radius) >> REGION_SHIFT_X;
        int minRegZ = minCz >> REGION_SHIFT_Z;
        int maxRegZ = (startCz + radius) >> REGION_SHIFT_Z;
        int regSpanX = maxRegX - minRegX + 1;
        int regSpanZ = maxRegZ - minRegZ + 1;
        if (frustum != null) {
            for (int ry = 0; ry < REGIONS_Y; ry++) {
                float rMinY = (float) ((ry << (REGION_SHIFT_Y + 4)) - fCamY);
                float rMaxY = rMinY + 64.0f;
                int ryBase = ry * regSpanZ;
                for (int rz = 0; rz < regSpanZ; rz++) {
                    float rMinZ = (float) (((minRegZ + rz) << (REGION_SHIFT_Z + 4)) - fCamZ);
                    float rMaxZ = rMinZ + 128.0f;
                    int ryzBase = (ryBase + rz) * regSpanX;
                    for (int rx = 0; rx < regSpanX; rx++) {
                        float rMinX = (float) (((minRegX + rx) << (REGION_SHIFT_X + 4)) - fCamX);
                        regionFrustumCache[ryzBase + rx] = (byte) frustum.classifyBox(
                                rMinX, rMinY, rMinZ, rMinX + 128.0f, rMaxY, rMaxZ);
                    }
                }
            }
        }

        int visibleCount = 0;
        for (int i = 0; i < reachableCount; i++) {
            int cx = reachableX[i];
            int sy = reachableY[i];
            int cz = reachableZ[i];
            boolean isStart = (cx == startCx && sy == startSy && cz == startCz);
            if (!isStart && frustum != null) {
                int rClass = regionFrustumCache[(((sy >>> REGION_SHIFT_Y) * regSpanZ)
                        + ((cz >> REGION_SHIFT_Z) - minRegZ)) * regSpanX
                        + ((cx >> REGION_SHIFT_X) - minRegX)];
                if (rClass == FrustumCuller.OUTSIDE) {
                    continue;
                }
                if (rClass == FrustumCuller.INTERSECT) {
                    float minX = (float) ((cx << 4) - fCamX);
                    float minY = (float) ((sy << 4) - fCamY);
                    float minZ = (float) ((cz << 4) - fCamZ);
                    if (!frustum.isBoxVisible(minX, minY, minZ, minX + 16f, minY + 16f, minZ + 16f)) {
                        continue;
                    }
                }
            }
            int facingMask = FacingBucket.computeVisibleMask(camX, camY, camZ, cx, sy, cz);
            consumer.accept(cx, sy, cz, facingMask);
            visibleCount++;
        }
        return visibleCount;
    }

    private void rebuildOcclusionGraph(
            int startCx, int startSy, int startCz,
            int radius, int diameter, int minCx, int minCz,
            SectionPosKey.VisibilityLookup visibilityLookup
    ) {
        IOcclusionHintProvider hints = AureumSpiRegistry.getOcclusionHintProvider();

        // Clear only the active slice of outMaskGrid & visitedGrid
        int activeCells = diameter * diameter * GRID_Y;
        java.util.Arrays.fill(outMaskGrid, 0, activeCells, (byte) 0);

        int startIdx = ((startSy * diameter) + (startCz - minCz)) * diameter + (startCx - minCx);
        outMaskGrid[startIdx] = (byte) (0x3F | VISITED_FLAG); // Camera section can exit through all 6 faces
        int outCount = 0;
        int occludedCount = 0;

        if (!hints.isSectionKnownOccludedOrEmpty(startCx, startSy, startCz)) {
            reachableX[outCount] = startCx;
            reachableY[outCount] = startSy;
            reachableZ[outCount] = startCz;
            outCount++;
        }

        // Sweep each of the 8 octants monotonically outward (DAG topological order: no queue, no U-turns).
        for (int sySign = -1; sySign <= 1; sySign += 2) {
            int maxDy = sySign > 0 ? (15 - startSy) : startSy;
            int outBitFromPrevY = sySign > 0 ? (1 << SectionVisibility.UP) : (1 << SectionVisibility.DOWN);
            int inFaceY = sySign > 0 ? SectionVisibility.DOWN : SectionVisibility.UP;

            for (int szSign = -1; szSign <= 1; szSign += 2) {
                int outBitFromPrevZ = szSign > 0 ? (1 << SectionVisibility.SOUTH) : (1 << SectionVisibility.NORTH);
                int inFaceZ = szSign > 0 ? SectionVisibility.NORTH : SectionVisibility.SOUTH;

                for (int sxSign = -1; sxSign <= 1; sxSign += 2) {
                    int outBitFromPrevX = sxSign > 0 ? (1 << SectionVisibility.EAST) : (1 << SectionVisibility.WEST);
                    int inFaceX = sxSign > 0 ? SectionVisibility.WEST : SectionVisibility.EAST;

                    for (int dy = 0; dy <= maxDy; dy++) {
                        int sy = startSy + dy * sySign;
                        int yBase = sy * diameter;

                        for (int dz = 0; dz <= radius; dz++) {
                            int cz = startCz + dz * szSign;
                            int rz = cz - minCz;
                            int yzBase = (yBase + rz) * diameter;

                            for (int dx = 0; dx <= radius; dx++) {
                                if (dx == 0 && dy == 0 && dz == 0) {
                                    continue;
                                }
                                // Skip axes already covered by the positive-step octants to avoid double-visiting axis planes
                                if ((dx == 0 && sxSign < 0) || (dz == 0 && szSign < 0) || (dy == 0 && sySign < 0)) {
                                    continue;
                                }

                                int cx = startCx + dx * sxSign;
                                int rx = cx - minCx;
                                int idx = yzBase + rx;

                                int enteredFaces = 0;
                                if (dx > 0) {
                                    int prevXIdx = idx - sxSign;
                                    if ((outMaskGrid[prevXIdx] & outBitFromPrevX) != 0) {
                                        enteredFaces |= (1 << inFaceX);
                                    }
                                }
                                if (dz > 0) {
                                    int prevZIdx = idx - szSign * diameter;
                                    if ((outMaskGrid[prevZIdx] & outBitFromPrevZ) != 0) {
                                        enteredFaces |= (1 << inFaceZ);
                                    }
                                }
                                if (dy > 0) {
                                    int prevYIdx = idx - sySign * diameter * diameter;
                                    if ((outMaskGrid[prevYIdx] & outBitFromPrevY) != 0) {
                                        enteredFaces |= (1 << inFaceY);
                                    }
                                }

                                if (enteredFaces == 0) {
                                    occludedX[occludedCount] = cx;
                                    occludedY[occludedCount] = sy;
                                    occludedZ[occludedCount] = cz;
                                    occludedCount++;
                                    continue;
                                }
                                if (hints.isSectionKnownOccludedOrEmpty(cx, sy, cz)) {
                                    continue;
                                }

                                long visMask = visibilityLookup != null
                                        ? visibilityLookup.getVisibilityMask(cx, sy, cz)
                                        : SectionVisibility.ALL_VISIBLE;

                                int outBits = 0;
                                if ((enteredFaces & (1 << inFaceX)) != 0) {
                                    outBits |= outFacesForInFace(visMask, inFaceX);
                                }
                                if ((enteredFaces & (1 << inFaceZ)) != 0) {
                                    outBits |= outFacesForInFace(visMask, inFaceZ);
                                }
                                if ((enteredFaces & (1 << inFaceY)) != 0) {
                                    outBits |= outFacesForInFace(visMask, inFaceY);
                                }
                                outMaskGrid[idx] = (byte) (outBits | VISITED_FLAG);

                                reachableX[outCount] = cx;
                                reachableY[outCount] = sy;
                                reachableZ[outCount] = cz;
                                outCount++;
                            }
                        }
                    }
                }
            }
        }

        // Lateral relaxation pass for sections behind opaque pillars that are reachable sideways/from above
        boolean changed = true;
        for (int pass = 0; pass < 2 && changed && occludedCount > 0; pass++) {
            changed = false;
            int remaining = 0;
            for (int i = 0; i < occludedCount; i++) {
                int cx = occludedX[i];
                int sy = occludedY[i];
                int cz = occludedZ[i];
                int rx = cx - minCx;
                int rz = cz - minCz;
                int idx = ((sy * diameter) + rz) * diameter + rx;
                if ((outMaskGrid[idx] & VISITED_FLAG) != 0) {
                    continue;
                }

                int entered = 0;
                if (rx > 0 && (outMaskGrid[idx - 1] & (1 << SectionVisibility.EAST)) != 0) {
                    entered |= (1 << SectionVisibility.WEST);
                }
                if (rx + 1 < diameter && (outMaskGrid[idx + 1] & (1 << SectionVisibility.WEST)) != 0) {
                    entered |= (1 << SectionVisibility.EAST);
                }
                if (rz > 0 && (outMaskGrid[idx - diameter] & (1 << SectionVisibility.SOUTH)) != 0) {
                    entered |= (1 << SectionVisibility.NORTH);
                }
                if (rz + 1 < diameter && (outMaskGrid[idx + diameter] & (1 << SectionVisibility.NORTH)) != 0) {
                    entered |= (1 << SectionVisibility.SOUTH);
                }
                if (sy > 0 && (outMaskGrid[idx - diameter * diameter] & (1 << SectionVisibility.UP)) != 0) {
                    entered |= (1 << SectionVisibility.DOWN);
                }
                if (sy + 1 < GRID_Y && (outMaskGrid[idx + diameter * diameter] & (1 << SectionVisibility.DOWN)) != 0) {
                    entered |= (1 << SectionVisibility.UP);
                }

                if (entered == 0) {
                    occludedX[remaining] = cx;
                    occludedY[remaining] = sy;
                    occludedZ[remaining] = cz;
                    remaining++;
                    continue;
                }
                changed = true;
                if (hints.isSectionKnownOccludedOrEmpty(cx, sy, cz)) {
                    continue;
                }
                long visMask = visibilityLookup != null
                        ? visibilityLookup.getVisibilityMask(cx, sy, cz)
                        : SectionVisibility.ALL_VISIBLE;
                int outBits = 0;
                for (int f = 0; f < 6; f++) {
                    if ((entered & (1 << f)) != 0) {
                        outBits |= outFacesForInFace(visMask, f);
                    }
                }
                outMaskGrid[idx] = (byte) (outBits | VISITED_FLAG);

                reachableX[outCount] = cx;
                reachableY[outCount] = sy;
                reachableZ[outCount] = cz;
                outCount++;
            }
            occludedCount = remaining;
        }

        this.reachableCount = outCount;
        this.cachedStartCx = startCx;
        this.cachedStartSy = startSy;
        this.cachedStartCz = startCz;
        this.cachedRadius = radius;
    }
}
