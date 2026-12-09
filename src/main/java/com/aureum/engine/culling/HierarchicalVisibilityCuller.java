package com.aureum.engine.culling;

import com.aureum.api.spi.IOcclusionHintProvider;
import com.aureum.api.spi.SpiRegistry;
import com.aureum.engine.EngineConstants;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.meshing.FacingBucket;

import java.util.Arrays;

public final class HierarchicalVisibilityCuller {
    public static final float FOG_CULL_PADDING = 16.0f;

    private static final int GRID_Y = EngineConstants.WORLD_SECTIONS_Y;
    private static final int REGION_SHIFT_X = EngineConstants.REGION_SHIFT_X;
    private static final int REGION_SHIFT_Y = EngineConstants.REGION_SHIFT_Y;
    private static final int REGION_SHIFT_Z = EngineConstants.REGION_SHIFT_Z;
    private static final int REGION_SIZE_X = 1 << REGION_SHIFT_X;
    private static final int REGION_SIZE_Y = 1 << REGION_SHIFT_Y;
    private static final int REGION_SIZE_Z = 1 << REGION_SHIFT_Z;
    private static final int REGIONS_Y = GRID_Y >>> REGION_SHIFT_Y;
    private static final float FRUSTUM_OVERSIZE_MARGIN = 0.25f;

    private static final int ALL_FACES_MASK = 0x3F;
    private static final int STATE_EMITTED = 0x40;
    private static final int STATE_IN_QUEUE = 0x80;

    private static final byte REG_UNKNOWN = 0;
    private static final byte REG_OUTSIDE = 1;
    private static final byte REG_INTERSECT = 2;
    private static final byte REG_INSIDE = 3;

    private static final int[] DIR_DX = {0, 0, -1, 1, 0, 0};
    private static final int[] DIR_DY = {0, 0, 0, 0, -1, 1};
    private static final int[] DIR_DZ = {-1, 1, 0, 0, 0, 0};

    private byte[] nodeState = new byte[0];
    private byte[] seenInMask = new byte[0];
    private byte[] regionFrustumCache = new byte[0];
    private int[] queue = new int[0];

    public int collectVisibleSections(
            CameraState camera,
            FrustumCuller frustum,
            int renderDistanceChunks,
            SectionPosKey.VisibilityLookup visibilityLookup,
            SectionPosKey.SectionConsumer consumer
    ) {
        return collectVisibleSections(
                camera, camera, frustum, renderDistanceChunks, visibilityLookup, consumer,
                true, true, Float.POSITIVE_INFINITY
        );
    }

    public int collectVisibleSections(
            CameraState camera,
            CameraState frustumOriginCamera,
            FrustumCuller frustum,
            int renderDistanceChunks,
            SectionPosKey.VisibilityLookup visibilityLookup,
            SectionPosKey.SectionConsumer consumer
    ) {
        return collectVisibleSections(
                camera, frustumOriginCamera, frustum, renderDistanceChunks, visibilityLookup, consumer,
                true, true, Float.POSITIVE_INFINITY
        );
    }

    public int collectVisibleSections(
            CameraState camera,
            CameraState frustumOriginCamera,
            FrustumCuller frustum,
            int renderDistanceChunks,
            SectionPosKey.VisibilityLookup visibilityLookup,
            SectionPosKey.SectionConsumer consumer,
            boolean enableCaveCulling,
            boolean enableCircularDistance,
            float fogEndBlocks
    ) {
        if (camera == null || consumer == null) {
            return 0;
        }
        int radius = Math.max(1, Math.min(EngineConstants.MAX_RENDER_DISTANCE, renderDistanceChunks));
        CameraState fCam = frustumOriginCamera != null ? frustumOriginCamera : camera;
        float maxRadius = radius + 0.5f;
        float maxDistSq = maxRadius * maxRadius;
        float fogMaxDist = Float.isFinite(fogEndBlocks) && fogEndBlocks > 0.0f
                ? (fogEndBlocks + FOG_CULL_PADDING)
                : Float.POSITIVE_INFINITY;
        float circularLimitBlocks = maxRadius * EngineConstants.SECTION_SIZE;
        boolean applyFogCull = Float.isFinite(fogMaxDist) && fogMaxDist < circularLimitBlocks - 8.0f;
        float fogMaxDistSq = applyFogCull ? (fogMaxDist * fogMaxDist) : 0.0f;
        IOcclusionHintProvider hints = SpiRegistry.getOcclusionHintProvider();

        if (enableCaveCulling && visibilityLookup != null) {
            return collectWithDirectionalBfs(
                    camera, fCam, frustum, radius, maxDistSq,
                    enableCircularDistance, applyFogCull, fogMaxDistSq,
                    visibilityLookup, hints, consumer
            );
        }
        return collectWithoutOcclusion(
                camera, fCam, frustum, radius, maxDistSq,
                enableCircularDistance, applyFogCull, fogMaxDistSq,
                hints, consumer
        );
    }

    private int collectWithDirectionalBfs(
            CameraState camera,
            CameraState fCam,
            FrustumCuller frustum,
            int radius,
            float maxDistSq,
            boolean enableCircularDistance,
            boolean applyFogCull,
            float fogMaxDistSq,
            SectionPosKey.VisibilityLookup visibilityLookup,
            IOcclusionHintProvider hints,
            SectionPosKey.SectionConsumer consumer
    ) {
        int startCx = camera.chunkX();
        int rawStartSy = camera.sectionY();
        int startCz = camera.chunkZ();
        int minCx = startCx - radius;
        int maxCx = startCx + radius;
        int minCz = startCz - radius;
        int maxCz = startCz + radius;
        int dimXZ = radius * 2 + 1;
        int layerStride = dimXZ * dimXZ;
        int gridSize = layerStride * GRID_Y;

        int minRegX = minCx >> REGION_SHIFT_X;
        int maxRegX = maxCx >> REGION_SHIFT_X;
        int minRegZ = minCz >> REGION_SHIFT_Z;
        int maxRegZ = maxCz >> REGION_SHIFT_Z;
        int regDimX = maxRegX - minRegX + 1;
        int regDimZ = maxRegZ - minRegZ + 1;
        int regGridSize = REGIONS_Y * regDimZ * regDimX;

        ensureBuffers(gridSize, regGridSize);
        Arrays.fill(nodeState, 0, gridSize, (byte) 0);
        Arrays.fill(seenInMask, 0, gridSize, (byte) 0);
        if (frustum != null) {
            Arrays.fill(regionFrustumCache, 0, regGridSize, REG_UNKNOWN);
        }

        double camX = camera.x();
        double camY = camera.y();
        double camZ = camera.z();
        double fCamX = fCam.x();
        double fCamY = fCam.y();
        double fCamZ = fCam.z();
        float sectionSpan = EngineConstants.SECTION_SIZE + FRUSTUM_OVERSIZE_MARGIN * 2.0f;
        float regionSpanX = (REGION_SIZE_X << 4) + FRUSTUM_OVERSIZE_MARGIN * 2.0f;
        float regionSpanY = (REGION_SIZE_Y << 4) + FRUSTUM_OVERSIZE_MARGIN * 2.0f;
        float regionSpanZ = (REGION_SIZE_Z << 4) + FRUSTUM_OVERSIZE_MARGIN * 2.0f;

        int queueMask = queue.length - 1;
        int head = 0;
        int tail = 0;
        int visibleCount = 0;
        int lastRegIdx = -1;
        byte lastRegClass = REG_UNKNOWN;

        boolean startInsideWorld = rawStartSy >= 0 && rawStartSy < GRID_Y;
        int startSyVirtual = startInsideWorld ? rawStartSy : (rawStartSy >= GRID_Y ? GRID_Y : -1);
        int startIdx = -1;

        if (startInsideWorld) {
            int localX = startCx - minCx;
            int localZ = startCz - minCz;
            startIdx = (rawStartSy * dimXZ + localZ) * dimXZ + localX;
            seenInMask[startIdx] = (byte) ALL_FACES_MASK;
            nodeState[startIdx] = (byte) (ALL_FACES_MASK | STATE_EMITTED | STATE_IN_QUEUE);
            queue[tail] = (rawStartSy << 20) | (localZ << 10) | localX;
            tail = (tail + 1) & queueMask;
            if (!hints.isSectionKnownOccludedOrEmpty(startCx, rawStartSy, startCz)) {
                int facingMask = FacingBucket.computeVisibleMask(camX, camY, camZ, startCx, rawStartSy, startCz);
                consumer.accept(startCx, rawStartSy, startCz, facingMask);
                visibleCount++;
            }
        } else {
            int seedSy = rawStartSy >= GRID_Y ? (GRID_Y - 1) : 0;
            int seedInBit = 1 << (rawStartSy >= GRID_Y ? SectionVisibility.UP : SectionVisibility.DOWN);
            int seedRegY = seedSy >>> REGION_SHIFT_Y;
            float sMinY = (float) ((seedSy << 4) - fCamY) - FRUSTUM_OVERSIZE_MARGIN;
            float sFogMinY = (float) ((seedSy << 4) - camY);
            float sDy = sFogMinY > 0.0f ? sFogMinY : (sFogMinY + 16.0f < 0.0f ? -(sFogMinY + 16.0f) : 0.0f);
            float sDySq = sDy * sDy;
            for (int cz = minCz; cz <= maxCz; cz++) {
                int dz = cz - startCz;
                int dzSq = dz * dz;
                float sMinZ = (float) ((cz << 4) - fCamZ) - FRUSTUM_OVERSIZE_MARGIN;
                float sFogMinZ = (float) ((cz << 4) - camZ);
                float sDz = sFogMinZ > 0.0f ? sFogMinZ : (sFogMinZ + 16.0f < 0.0f ? -(sFogMinZ + 16.0f) : 0.0f);
                float sDyzSq = sDySq + sDz * sDz;
                int localZ = cz - minCz;
                int rowBase = (seedSy * dimXZ + localZ) * dimXZ;
                int regZ = cz >> REGION_SHIFT_Z;
                int regRowBase = (seedRegY * regDimZ + (regZ - minRegZ)) * regDimX;
                for (int cx = minCx; cx <= maxCx; cx++) {
                    if (enableCircularDistance) {
                        int dx = cx - startCx;
                        if (dx * dx + dzSq > maxDistSq) {
                            continue;
                        }
                    }
                    if (applyFogCull) {
                        float sFogMinX = (float) ((cx << 4) - camX);
                        float sDx = sFogMinX > 0.0f ? sFogMinX : (sFogMinX + 16.0f < 0.0f ? -(sFogMinX + 16.0f) : 0.0f);
                        if (sDx * sDx + sDyzSq > fogMaxDistSq) {
                            continue;
                        }
                    }
                    if (frustum != null) {
                        int regX = cx >> REGION_SHIFT_X;
                        int regIdx = regRowBase + (regX - minRegX);
                        byte regClass;
                        if (regIdx == lastRegIdx) {
                            regClass = lastRegClass;
                        } else {
                            regClass = regionFrustumCache[regIdx];
                            if (regClass == REG_UNKNOWN) {
                                regClass = classifyRegion(
                                        frustum, regX, seedRegY, regZ, fCamX, fCamY, fCamZ,
                                        regionSpanX, regionSpanY, regionSpanZ
                                );
                                regionFrustumCache[regIdx] = regClass;
                            }
                            lastRegIdx = regIdx;
                            lastRegClass = regClass;
                        }
                        if (regClass == REG_OUTSIDE) {
                            continue;
                        }
                        if (regClass == REG_INTERSECT) {
                            float sMinX = (float) ((cx << 4) - fCamX) - FRUSTUM_OVERSIZE_MARGIN;
                            if (!frustum.isBoxVisible(sMinX, sMinY, sMinZ, sMinX + sectionSpan, sMinY + sectionSpan, sMinZ + sectionSpan)) {
                                continue;
                            }
                        }
                    }
                    int localX = cx - minCx;
                    int idx = rowBase + localX;
                    seenInMask[idx] = (byte) seedInBit;
                    nodeState[idx] = (byte) (seedInBit | STATE_EMITTED | STATE_IN_QUEUE);
                    queue[tail] = (seedSy << 20) | (localZ << 10) | localX;
                    tail = (tail + 1) & queueMask;
                    if (!hints.isSectionKnownOccludedOrEmpty(cx, seedSy, cz)) {
                        int facingMask = FacingBucket.computeVisibleMask(camX, camY, camZ, cx, seedSy, cz);
                        consumer.accept(cx, seedSy, cz, facingMask);
                        visibleCount++;
                    }
                }
            }
        }

        while (head != tail) {
            int packed = queue[head];
            head = (head + 1) & queueMask;

            int sy = packed >>> 20;
            int localZ = (packed >>> 10) & 0x3FF;
            int localX = packed & 0x3FF;
            int idx = (sy * dimXZ + localZ) * dimXZ + localX;

            int state = nodeState[idx] & 0xFF;
            int pendingIn = state & ALL_FACES_MASK;
            nodeState[idx] = (byte) (state & ~(STATE_IN_QUEUE | ALL_FACES_MASK));
            if (pendingIn == 0) {
                continue;
            }

            int cx = minCx + localX;
            int cz = minCz + localZ;

            long visMask = (idx == startIdx)
                    ? SectionVisibility.ALL_VISIBLE
                    : visibilityLookup.getVisibilityMask(cx, sy, cz);
            if (visMask == SectionVisibility.NONE_VISIBLE) {
                continue;
            }

            int outMask;
            if (visMask == SectionVisibility.ALL_VISIBLE) {
                outMask = ALL_FACES_MASK;
            } else {
                outMask = 0;
                int bits = pendingIn;
                while (bits != 0) {
                    int inFace = Integer.numberOfTrailingZeros(bits);
                    bits &= bits - 1;
                    outMask |= (int) ((visMask >>> (inFace * 6)) & 0x3FL);
                }
                if (outMask == 0) {
                    continue;
                }
            }

            int allowedMask = computeMonotoneOutMask(cx, sy, cz, startCx, startSyVirtual, startCz);
            int stepMask = outMask & allowedMask;
            while (stepMask != 0) {
                int outFace = Integer.numberOfTrailingZeros(stepMask);
                stepMask &= stepMask - 1;

                int nLocalX = localX + DIR_DX[outFace];
                int nSy = sy + DIR_DY[outFace];
                int nLocalZ = localZ + DIR_DZ[outFace];
                if (nLocalX < 0 || nLocalX >= dimXZ || nLocalZ < 0 || nLocalZ >= dimXZ || nSy < 0 || nSy >= GRID_Y) {
                    continue;
                }

                int nIdx = (nSy * dimXZ + nLocalZ) * dimXZ + nLocalX;
                int entryFaceBit = 1 << SectionVisibility.opposite(outFace);
                int alreadySeen = seenInMask[nIdx] & ALL_FACES_MASK;
                if ((alreadySeen & entryFaceBit) != 0) {
                    continue;
                }

                int nState = nodeState[nIdx] & 0xFF;
                if ((nState & STATE_EMITTED) == 0) {
                    int nCx = minCx + nLocalX;
                    int nCz = minCz + nLocalZ;
                    if (!passesDistanceBounds(
                            nCx, nSy, nCz, startCx, startCz,
                            camX, camY, camZ,
                            maxDistSq, enableCircularDistance, applyFogCull, fogMaxDistSq
                    )) {
                        seenInMask[nIdx] = (byte) ALL_FACES_MASK;
                        continue;
                    }
                    if (frustum != null) {
                        int regX = nCx >> REGION_SHIFT_X;
                        int regY = nSy >>> REGION_SHIFT_Y;
                        int regZ = nCz >> REGION_SHIFT_Z;
                        int regIdx = (regY * regDimZ + (regZ - minRegZ)) * regDimX + (regX - minRegX);
                        byte regClass;
                        if (regIdx == lastRegIdx) {
                            regClass = lastRegClass;
                        } else {
                            regClass = regionFrustumCache[regIdx];
                            if (regClass == REG_UNKNOWN) {
                                regClass = classifyRegion(
                                        frustum, regX, regY, regZ, fCamX, fCamY, fCamZ,
                                        regionSpanX, regionSpanY, regionSpanZ
                                );
                                regionFrustumCache[regIdx] = regClass;
                            }
                            lastRegIdx = regIdx;
                            lastRegClass = regClass;
                        }
                        if (regClass == REG_OUTSIDE) {
                            seenInMask[nIdx] = (byte) ALL_FACES_MASK;
                            continue;
                        }
                        if (regClass == REG_INTERSECT) {
                            float sMinX = (float) ((nCx << 4) - fCamX) - FRUSTUM_OVERSIZE_MARGIN;
                            float sMinY = (float) ((nSy << 4) - fCamY) - FRUSTUM_OVERSIZE_MARGIN;
                            float sMinZ = (float) ((nCz << 4) - fCamZ) - FRUSTUM_OVERSIZE_MARGIN;
                            if (!frustum.isBoxVisible(
                                    sMinX, sMinY, sMinZ,
                                    sMinX + sectionSpan, sMinY + sectionSpan, sMinZ + sectionSpan
                            )) {
                                seenInMask[nIdx] = (byte) ALL_FACES_MASK;
                                continue;
                            }
                        }
                    }
                    nState |= STATE_EMITTED;
                    if (!hints.isSectionKnownOccludedOrEmpty(nCx, nSy, nCz)) {
                        int facingMask = FacingBucket.computeVisibleMask(camX, camY, camZ, nCx, nSy, nCz);
                        consumer.accept(nCx, nSy, nCz, facingMask);
                        visibleCount++;
                    }
                }

                seenInMask[nIdx] = (byte) (alreadySeen | entryFaceBit);
                nState |= entryFaceBit;
                if ((nState & STATE_IN_QUEUE) == 0) {
                    nState |= STATE_IN_QUEUE;
                    queue[tail] = (nSy << 20) | (nLocalZ << 10) | nLocalX;
                    tail = (tail + 1) & queueMask;
                }
                nodeState[nIdx] = (byte) nState;
            }
        }
        return visibleCount;
    }

    private static byte classifyRegion(
            FrustumCuller frustum,
            int regX, int regY, int regZ,
            double fCamX, double fCamY, double fCamZ,
            float regionSpanX, float regionSpanY, float regionSpanZ
    ) {
        float rMinX = (float) (((long) regX << (REGION_SHIFT_X + 4)) - fCamX) - FRUSTUM_OVERSIZE_MARGIN;
        float rMinY = (float) (((long) regY << (REGION_SHIFT_Y + 4)) - fCamY) - FRUSTUM_OVERSIZE_MARGIN;
        float rMinZ = (float) (((long) regZ << (REGION_SHIFT_Z + 4)) - fCamZ) - FRUSTUM_OVERSIZE_MARGIN;
        int cls = frustum.classifyBox(
                rMinX, rMinY, rMinZ,
                rMinX + regionSpanX, rMinY + regionSpanY, rMinZ + regionSpanZ
        );
        if (cls == FrustumCuller.OUTSIDE) {
            return REG_OUTSIDE;
        }
        return cls == FrustumCuller.INSIDE ? REG_INSIDE : REG_INTERSECT;
    }

    private static int computeMonotoneOutMask(int cx, int sy, int cz, int startCx, int startSy, int startCz) {
        int mask = 0;
        if (cz <= startCz) {
            mask |= (1 << SectionVisibility.NORTH);
        }
        if (cz >= startCz) {
            mask |= (1 << SectionVisibility.SOUTH);
        }
        if (cx <= startCx) {
            mask |= (1 << SectionVisibility.WEST);
        }
        if (cx >= startCx) {
            mask |= (1 << SectionVisibility.EAST);
        }
        if (sy <= startSy) {
            mask |= (1 << SectionVisibility.DOWN);
        }
        if (sy >= startSy) {
            mask |= (1 << SectionVisibility.UP);
        }
        return mask;
    }

    private static boolean passesDistanceBounds(
            int cx, int sy, int cz,
            int startCx, int startCz,
            double camX, double camY, double camZ,
            float maxDistSq,
            boolean enableCircularDistance,
            boolean applyFogCull,
            float fogMaxDistSq
    ) {
        if (enableCircularDistance) {
            int dx = cx - startCx;
            int dz = cz - startCz;
            if (dx * dx + dz * dz > maxDistSq) {
                return false;
            }
        }
        if (applyFogCull) {
            float sFogMinX = (float) ((cx << 4) - camX);
            float sFogMinY = (float) ((sy << 4) - camY);
            float sFogMinZ = (float) ((cz << 4) - camZ);
            float sDx = sFogMinX > 0.0f ? sFogMinX : (sFogMinX + 16.0f < 0.0f ? -(sFogMinX + 16.0f) : 0.0f);
            float sDy = sFogMinY > 0.0f ? sFogMinY : (sFogMinY + 16.0f < 0.0f ? -(sFogMinY + 16.0f) : 0.0f);
            float sDz = sFogMinZ > 0.0f ? sFogMinZ : (sFogMinZ + 16.0f < 0.0f ? -(sFogMinZ + 16.0f) : 0.0f);
            if (sDx * sDx + sDy * sDy + sDz * sDz > fogMaxDistSq) {
                return false;
            }
        }
        return true;
    }

    private void ensureBuffers(int gridSize, int regGridSize) {
        if (nodeState.length < gridSize) {
            nodeState = new byte[gridSize];
            seenInMask = new byte[gridSize];
            int pow2 = 1;
            while (pow2 <= gridSize) {
                pow2 <<= 1;
            }
            queue = new int[pow2];
        }
        if (regionFrustumCache.length < regGridSize) {
            regionFrustumCache = new byte[regGridSize];
        }
    }

    private int collectWithoutOcclusion(
            CameraState camera,
            CameraState fCam,
            FrustumCuller frustum,
            int radius,
            float maxDistSq,
            boolean enableCircularDistance,
            boolean applyFogCull,
            float fogMaxDistSq,
            IOcclusionHintProvider hints,
            SectionPosKey.SectionConsumer consumer
    ) {
        int startCx = camera.chunkX();
        int rawStartSy = camera.sectionY();
        int startSy = Math.max(0, Math.min(GRID_Y - 1, rawStartSy));
        int startCz = camera.chunkZ();
        int minCx = startCx - radius;
        int maxCx = startCx + radius;
        int minCz = startCz - radius;
        int maxCz = startCz + radius;

        double camX = camera.x();
        double camY = camera.y();
        double camZ = camera.z();
        double fCamX = fCam.x();
        double fCamY = fCam.y();
        double fCamZ = fCam.z();
        float sectionSpan = EngineConstants.SECTION_SIZE + FRUSTUM_OVERSIZE_MARGIN * 2.0f;

        int minRegX = minCx >> REGION_SHIFT_X;
        int maxRegX = maxCx >> REGION_SHIFT_X;
        int minRegZ = minCz >> REGION_SHIFT_Z;
        int maxRegZ = maxCz >> REGION_SHIFT_Z;
        int startRegX = startCx >> REGION_SHIFT_X;
        int startRegY = startSy >>> REGION_SHIFT_Y;
        int startRegZ = startCz >> REGION_SHIFT_Z;

        int visibleCount = 0;

        for (int ry = 0; ry < REGIONS_Y; ry++) {
            int rMinSy = ry << REGION_SHIFT_Y;
            int rMaxSy = rMinSy + REGION_SIZE_Y - 1;
            float rMinY = (float) ((rMinSy << 4) - fCamY) - FRUSTUM_OVERSIZE_MARGIN;
            float rMaxY = (float) (((rMaxSy + 1) << 4) - fCamY) + FRUSTUM_OVERSIZE_MARGIN;
            float rFogMinY = (float) ((rMinSy << 4) - camY);
            float rFogMaxY = (float) (((rMaxSy + 1) << 4) - camY);
            float rDy = rFogMinY > 0.0f ? rFogMinY : (rFogMaxY < 0.0f ? -rFogMaxY : 0.0f);
            float rDySq = rDy * rDy;

            for (int regZ = minRegZ; regZ <= maxRegZ; regZ++) {
                int rMinCz = Math.max(minCz, regZ << REGION_SHIFT_Z);
                int rMaxCz = Math.min(maxCz, (regZ << REGION_SHIFT_Z) + REGION_SIZE_Z - 1);
                float rMinZ = (float) ((rMinCz << 4) - fCamZ) - FRUSTUM_OVERSIZE_MARGIN;
                float rMaxZ = (float) (((rMaxCz + 1) << 4) - fCamZ) + FRUSTUM_OVERSIZE_MARGIN;
                int cDz = startCz < rMinCz ? (rMinCz - startCz) : (startCz > rMaxCz ? (startCz - rMaxCz) : 0);
                int cDzSq = cDz * cDz;
                float rFogMinZ = (float) ((rMinCz << 4) - camZ);
                float rFogMaxZ = (float) (((rMaxCz + 1) << 4) - camZ);
                float rDz = rFogMinZ > 0.0f ? rFogMinZ : (rFogMaxZ < 0.0f ? -rFogMaxZ : 0.0f);
                float rDyzSq = rDySq + rDz * rDz;

                for (int regX = minRegX; regX <= maxRegX; regX++) {
                    boolean containsStart = (regX == startRegX && ry == startRegY && regZ == startRegZ);
                    int rMinCx = Math.max(minCx, regX << REGION_SHIFT_X);
                    int rMaxCx = Math.min(maxCx, (regX << REGION_SHIFT_X) + REGION_SIZE_X - 1);

                    if (!containsStart) {
                        if (enableCircularDistance) {
                            int cDx = startCx < rMinCx ? (rMinCx - startCx) : (startCx > rMaxCx ? (startCx - rMaxCx) : 0);
                            if (cDx * cDx + cDzSq > maxDistSq) {
                                continue;
                            }
                        }
                        if (applyFogCull) {
                            float rFogMinX = (float) ((rMinCx << 4) - camX);
                            float rFogMaxX = (float) (((rMaxCx + 1) << 4) - camX);
                            float rDx = rFogMinX > 0.0f ? rFogMinX : (rFogMaxX < 0.0f ? -rFogMaxX : 0.0f);
                            if (rDx * rDx + rDyzSq > fogMaxDistSq) {
                                continue;
                            }
                        }
                    }

                    int rClass = FrustumCuller.INSIDE;
                    if (frustum != null) {
                        float rMinX = (float) ((rMinCx << 4) - fCamX) - FRUSTUM_OVERSIZE_MARGIN;
                        float rMaxX = (float) (((rMaxCx + 1) << 4) - fCamX) + FRUSTUM_OVERSIZE_MARGIN;
                        rClass = frustum.classifyBox(rMinX, rMinY, rMinZ, rMaxX, rMaxY, rMaxZ);
                        if (rClass == FrustumCuller.OUTSIDE && !containsStart) {
                            continue;
                        }
                    }

                    for (int sy = rMinSy; sy <= rMaxSy; sy++) {
                        float sMinY = (float) ((sy << 4) - fCamY) - FRUSTUM_OVERSIZE_MARGIN;
                        float sFogMinY = (float) ((sy << 4) - camY);
                        float sDy = sFogMinY > 0.0f ? sFogMinY : (sFogMinY + 16.0f < 0.0f ? -(sFogMinY + 16.0f) : 0.0f);
                        float sDySq = sDy * sDy;

                        for (int cz = rMinCz; cz <= rMaxCz; cz++) {
                            int dz = cz - startCz;
                            int dzSq = dz * dz;
                            float sMinZ = (float) ((cz << 4) - fCamZ) - FRUSTUM_OVERSIZE_MARGIN;
                            float sFogMinZ = (float) ((cz << 4) - camZ);
                            float sDz = sFogMinZ > 0.0f ? sFogMinZ : (sFogMinZ + 16.0f < 0.0f ? -(sFogMinZ + 16.0f) : 0.0f);
                            float sDyzSq = sDySq + sDz * sDz;

                            for (int cx = rMinCx; cx <= rMaxCx; cx++) {
                                boolean isStart = containsStart && (cx == startCx && sy == startSy && cz == startCz);
                                if (!isStart) {
                                    if (rClass == FrustumCuller.OUTSIDE) {
                                        continue;
                                    }
                                    if (enableCircularDistance) {
                                        int dx = cx - startCx;
                                        if (dx * dx + dzSq > maxDistSq) {
                                            continue;
                                        }
                                    }
                                    if (applyFogCull) {
                                        float sFogMinX = (float) ((cx << 4) - camX);
                                        float sDx = sFogMinX > 0.0f ? sFogMinX : (sFogMinX + 16.0f < 0.0f ? -(sFogMinX + 16.0f) : 0.0f);
                                        if (sDx * sDx + sDyzSq > fogMaxDistSq) {
                                            continue;
                                        }
                                    }
                                    if (rClass == FrustumCuller.INTERSECT) {
                                        float sMinX = (float) ((cx << 4) - fCamX) - FRUSTUM_OVERSIZE_MARGIN;
                                        if (!frustum.isBoxVisible(sMinX, sMinY, sMinZ, sMinX + sectionSpan, sMinY + sectionSpan, sMinZ + sectionSpan)) {
                                            continue;
                                        }
                                    }
                                    if (hints.isSectionKnownOccludedOrEmpty(cx, sy, cz)) {
                                        continue;
                                    }
                                }
                                int facingMask = FacingBucket.computeVisibleMask(camX, camY, camZ, cx, sy, cz);
                                consumer.accept(cx, sy, cz, facingMask);
                                visibleCount++;
                            }
                        }
                    }
                }
            }
        }
        return visibleCount;
    }
}
