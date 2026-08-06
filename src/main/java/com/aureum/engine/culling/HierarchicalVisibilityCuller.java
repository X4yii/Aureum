package com.aureum.engine.culling;

import com.aureum.api.spi.AureumSpiRegistry;
import com.aureum.api.spi.IOcclusionHintProvider;
import com.aureum.engine.EngineConstants;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.meshing.FacingBucket;

import java.util.Arrays;

public final class HierarchicalVisibilityCuller {
    private static final int MAX_DIAMETER = EngineConstants.MAX_RENDER_DISTANCE * 2 + 3;
    private static final int GRID_Y = EngineConstants.WORLD_SECTIONS_Y;
    private static final int GRID_SIZE = MAX_DIAMETER * MAX_DIAMETER * GRID_Y;
    private static final int REGION_SHIFT_X = EngineConstants.REGION_SHIFT_X;
    private static final int REGION_SHIFT_Y = EngineConstants.REGION_SHIFT_Y;
    private static final int REGION_SHIFT_Z = EngineConstants.REGION_SHIFT_Z;
    private static final int MAX_REGIONS_XZ = ((EngineConstants.MAX_RENDER_DISTANCE * 2 + 1) >> REGION_SHIFT_X) + 3;
    private static final int REGIONS_Y = GRID_Y >>> REGION_SHIFT_Y;
    private static final float FRUSTUM_OVERSIZE_MARGIN = 8.0f;

    private static final int[] DX = {0, 0, -1, 1, 0, 0};
    private static final int[] DY = {0, 0, 0, 0, -1, 1};
    private static final int[] DZ = {-1, 1, 0, 0, 0, 0};
    private static final int[] OPPOSITE = {
            SectionVisibility.SOUTH,
            SectionVisibility.NORTH,
            SectionVisibility.EAST,
            SectionVisibility.WEST,
            SectionVisibility.UP,
            SectionVisibility.DOWN
    };

    private final byte[] enteredFaceMask = new byte[GRID_SIZE];
    private final byte[] emittedFlag = new byte[GRID_SIZE];
    private final byte[] inQueueFlag = new byte[GRID_SIZE];
    private final int[] bfsQueue = new int[GRID_SIZE];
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
        int rawStartSy = camera.sectionY();
        int startSy = Math.max(0, Math.min(GRID_Y - 1, rawStartSy));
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

        int effectiveStartKeySy = rawStartSy < 0 ? -1 : (rawStartSy >= GRID_Y ? GRID_Y : startSy);
        boolean needRebuild = rebuildOcclusion
                || radius != cachedRadius
                || startCx != cachedStartCx
                || effectiveStartKeySy != cachedStartSy
                || startCz != cachedStartCz;
        if (needRebuild) {
            rebuildOcclusionGraph(startCx, rawStartSy, startSy, startCz, radius, diameter, minCx, minCz, visibilityLookup);
            cachedStartSy = effectiveStartKeySy;
        }

        int minRegX = minCx >> REGION_SHIFT_X;
        int maxRegX = (startCx + radius) >> REGION_SHIFT_X;
        int minRegZ = minCz >> REGION_SHIFT_Z;
        int maxRegZ = (startCz + radius) >> REGION_SHIFT_Z;
        int regSpanX = maxRegX - minRegX + 1;
        int regSpanZ = maxRegZ - minRegZ + 1;
        if (frustum != null) {
            for (int ry = 0; ry < REGIONS_Y; ry++) {
                float rMinY = (float) ((ry << (REGION_SHIFT_Y + 4)) - fCamY) - FRUSTUM_OVERSIZE_MARGIN;
                float rMaxY = rMinY + EngineConstants.REGION_BLOCKS_Y + FRUSTUM_OVERSIZE_MARGIN * 2.0f;
                int ryBase = ry * regSpanZ;
                for (int rz = 0; rz < regSpanZ; rz++) {
                    float rMinZ = (float) (((minRegZ + rz) << (REGION_SHIFT_Z + 4)) - fCamZ) - FRUSTUM_OVERSIZE_MARGIN;
                    float rMaxZ = rMinZ + EngineConstants.REGION_BLOCKS_Z + FRUSTUM_OVERSIZE_MARGIN * 2.0f;
                    int ryzBase = (ryBase + rz) * regSpanX;
                    for (int rx = 0; rx < regSpanX; rx++) {
                        float rMinX = (float) (((minRegX + rx) << (REGION_SHIFT_X + 4)) - fCamX) - FRUSTUM_OVERSIZE_MARGIN;
                        float rMaxX = rMinX + EngineConstants.REGION_BLOCKS_X + FRUSTUM_OVERSIZE_MARGIN * 2.0f;
                        regionFrustumCache[ryzBase + rx] = (byte) frustum.classifyBox(rMinX, rMinY, rMinZ, rMaxX, rMaxY, rMaxZ);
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
                    float minX = (float) ((cx << 4) - fCamX) - FRUSTUM_OVERSIZE_MARGIN;
                    float minY = (float) ((sy << 4) - fCamY) - FRUSTUM_OVERSIZE_MARGIN;
                    float minZ = (float) ((cz << 4) - fCamZ) - FRUSTUM_OVERSIZE_MARGIN;
                    float span = EngineConstants.SECTION_SIZE + FRUSTUM_OVERSIZE_MARGIN * 2.0f;
                    if (!frustum.isBoxVisible(minX, minY, minZ, minX + span, minY + span, minZ + span)) {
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
            int startCx, int rawStartSy, int startSy, int startCz,
            int radius, int diameter, int minCx, int minCz,
            SectionPosKey.VisibilityLookup visibilityLookup
    ) {
        IOcclusionHintProvider hints = AureumSpiRegistry.getOcclusionHintProvider();

        int planeSize = diameter * diameter;
        int activeCells = planeSize * GRID_Y;
        Arrays.fill(enteredFaceMask, 0, activeCells, (byte) 0);
        Arrays.fill(emittedFlag, 0, activeCells, (byte) 0);
        Arrays.fill(inQueueFlag, 0, activeCells, (byte) 0);

        int head = 0;
        int tail = 0;
        int outCount = 0;

        if (rawStartSy < 0 || rawStartSy >= GRID_Y) {
            int boundarySy = rawStartSy < 0 ? 0 : (GRID_Y - 1);
            byte entryBit = (byte) (1 << (rawStartSy < 0 ? SectionVisibility.DOWN : SectionVisibility.UP));
            int yBase = boundarySy * planeSize;
            for (int rz = 0; rz < diameter; rz++) {
                int zBase = yBase + rz * diameter;
                for (int rx = 0; rx < diameter; rx++) {
                    int idx = zBase + rx;
                    enteredFaceMask[idx] = entryBit;
                    inQueueFlag[idx] = 1;
                    bfsQueue[tail++] = idx;
                }
            }
        } else {
            int startIdx = (startSy * diameter + (startCz - minCz)) * diameter + (startCx - minCx);
            enteredFaceMask[startIdx] = 0x3F;
            inQueueFlag[startIdx] = 1;
            bfsQueue[tail++] = startIdx;
        }

        while (head != tail) {
            int idx = bfsQueue[head];
            head++;
            if (head == activeCells) {
                head = 0;
            }
            inQueueFlag[idx] = 0;

            int sy = idx / planeSize;
            int rem = idx - sy * planeSize;
            int rz = rem / diameter;
            int rx = rem - rz * diameter;
            int cx = minCx + rx;
            int cz = minCz + rz;

            if (hints.isSectionKnownOccludedOrEmpty(cx, sy, cz)) {
                continue;
            }

            if (emittedFlag[idx] == 0) {
                emittedFlag[idx] = 1;
                reachableX[outCount] = cx;
                reachableY[outCount] = sy;
                reachableZ[outCount] = cz;
                outCount++;
            }

            int entered = enteredFaceMask[idx] & 0x3F;
            int outBits;
            if (cx == startCx && sy == startSy && cz == startCz && rawStartSy >= 0 && rawStartSy < GRID_Y) {
                outBits = 0x3F;
            } else {
                long visMask = visibilityLookup != null
                        ? visibilityLookup.getVisibilityMask(cx, sy, cz)
                        : SectionVisibility.ALL_VISIBLE;
                outBits = 0;
                for (int f = 0; f < 6; f++) {
                    if ((entered & (1 << f)) != 0) {
                        outBits |= outFacesForInFace(visMask, f);
                    }
                }
            }

            for (int f = 0; f < 6; f++) {
                if ((outBits & (1 << f)) == 0) {
                    continue;
                }
                int nrx = rx + DX[f];
                int nsy = sy + DY[f];
                int nrz = rz + DZ[f];
                if (nrx < 0 || nrx >= diameter || nsy < 0 || nsy >= GRID_Y || nrz < 0 || nrz >= diameter) {
                    continue;
                }
                int nIdx = (nsy * diameter + nrz) * diameter + nrx;
                int oppBit = 1 << OPPOSITE[f];
                int prevEntered = enteredFaceMask[nIdx] & 0x3F;
                if ((prevEntered & oppBit) == 0) {
                    enteredFaceMask[nIdx] = (byte) (prevEntered | oppBit);
                    if (inQueueFlag[nIdx] == 0) {
                        inQueueFlag[nIdx] = 1;
                        bfsQueue[tail] = nIdx;
                        tail++;
                        if (tail == activeCells) {
                            tail = 0;
                        }
                    }
                }
            }
        }

        this.reachableCount = outCount;
        this.cachedStartCx = startCx;
        this.cachedStartCz = startCz;
        this.cachedRadius = radius;
    }
}
