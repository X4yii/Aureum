package com.aureum.engine;

import com.aureum.config.EngineConfig;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.engine.backend.gl45.GlMatrixCapture;
import com.aureum.engine.culling.FrustumCuller;
import com.aureum.engine.culling.HierarchicalVisibilityCuller;
import com.aureum.engine.culling.SectionPosKey;
import com.aureum.engine.pipeline.FogStateController;
import com.aureum.features.animations.SmartAnimationTracker;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;

public final class VisibilityCoordinator {
    private static final int COARSE_REGION_X = EngineConstants.REGION_SIZE_X;
    private static final int COARSE_REGION_Y = EngineConstants.REGION_SIZE_Y;
    private static final int COARSE_REGION_Z = EngineConstants.REGION_SIZE_Z;
    private static final int COARSE_REGION_Y_SLICES = EngineConstants.WORLD_SECTIONS_Y / COARSE_REGION_Y;

    private final FrustumCuller frustumCuller = new FrustumCuller();
    private final HierarchicalVisibilityCuller visibilityCuller = new HierarchicalVisibilityCuller();
    private final Long2IntOpenHashMap visibleColumnMasks = new Long2IntOpenHashMap(512);
    private final LongArrayList cachedVisibleKeys = new LongArrayList(2048);
    private final IntArrayList cachedVisibleMasks = new IntArrayList(2048);
    private final float[] mvpMatrix = new float[16];
    private final float[] lastCullMvp = new float[16];
    private final float[] cameraOffsetScratch = new float[3];
    private ChunkRenderBackend activeCollectionBackend;
    private final SectionPosKey.VisibilityLookup visibilityMaskLookup =
            (cx, sy, cz) -> activeCollectionBackend.getVisibilityMask(cx, sy, cz);
    private final SectionPosKey.SectionConsumer visibleSectionConsumer =
            (cx, sy, cz, facingMask) -> {
                cachedVisibleKeys.add(SectionPosKey.packKey(cx, sy, cz));
                cachedVisibleMasks.add(facingMask);
                submitVisibleSection(cx, sy, cz, facingMask);
            };

    private void submitVisibleSection(int cx, int sy, int cz, int facingMask) {
        long colKey = (((long) cx) << 32) | (cz & 0xFFFFFFFFL);
        visibleColumnMasks.put(colKey, visibleColumnMasks.get(colKey) | (1 << sy));
        int[] spriteIds = activeCollectionBackend.acceptVisibleSection(cx, sy, cz, facingMask);
        if (spriteIds != null) {
            SmartAnimationTracker.markVisible(spriteIds);
        }
    }

    private double lastCullX = Double.NaN;
    private double lastCullY = Double.NaN;
    private double lastCullZ = Double.NaN;
    private float lastCullYaw = Float.NaN;
    private float lastCullPitch = Float.NaN;
    private float lastProj0 = Float.NaN;
    private float lastProj5 = Float.NaN;
    private int lastRenderDistance = -1;
    private float lastCullFogEnd = Float.POSITIVE_INFINITY;
    private boolean lastWasGpuDriven = false;
    private boolean cullingDirty = true;
    private boolean visibleCollectionDirty = true;

    private double lastCoarseX = Double.NaN;
    private double lastCoarseY = Double.NaN;
    private double lastCoarseZ = Double.NaN;
    private float lastCoarseYaw = Float.NaN;
    private float lastCoarsePitch = Float.NaN;
    private float lastCoarseProj0 = Float.NaN;
    private float lastCoarseProj5 = Float.NaN;
    private int lastCoarseRenderDist = -1;
    private float lastCoarseFogEnd = Float.POSITIVE_INFINITY;
    private boolean lastCoarseCircular = true;
    private boolean coarseDirty = true;

    public VisibilityCoordinator() {
        visibleColumnMasks.defaultReturnValue(0);
    }

    public void captureFrustum(float[] outCameraOffset) {
        GlMatrixCapture.captureMvp(mvpMatrix, cameraOffsetScratch);
        frustumCuller.setFromMatrix(mvpMatrix);
        if (outCameraOffset != null && outCameraOffset.length >= 3) {
            outCameraOffset[0] = cameraOffsetScratch[0];
            outCameraOffset[1] = cameraOffsetScratch[1];
            outCameraOffset[2] = cameraOffsetScratch[2];
        }
    }

    public float[] getMvpMatrix() {
        return mvpMatrix;
    }

    public FrustumCuller getFrustumCuller() {
        return frustumCuller;
    }

    public Long2IntOpenHashMap getVisibleColumnMasks() {
        return visibleColumnMasks;
    }

    public void markVisibleCollectionDirty() {
        this.visibleCollectionDirty = true;
    }

    public void invalidateAll() {
        this.cullingDirty = true;
        this.visibleCollectionDirty = true;
        this.coarseDirty = true;
    }

    public boolean invalidateColumnIfAffected(int chunkX, int chunkZ, CameraState originCamera) {
        if (cullingDirty) {
            return false;
        }
        long colKey = (((long) chunkX) << 32) | (chunkZ & 0xFFFFFFFFL);
        if (visibleColumnMasks.get(colKey) != 0 || originCamera == null || Double.isNaN(lastCullX)) {
            invalidateAll();
            return true;
        }
        double ox = originCamera.x();
        double oy = originCamera.y();
        double oz = originCamera.z();
        if (!Double.isFinite(ox) || !Double.isFinite(oy) || !Double.isFinite(oz)) {
            invalidateAll();
            return true;
        }
        float minX = (float) (((long) chunkX << 4) - ox) - 1.0f;
        float maxX = (float) ((((long) chunkX + 1L) << 4) - ox) + 1.0f;
        float minY = (float) (-oy) - 1.0f;
        float maxY = (float) ((EngineConstants.WORLD_SECTIONS_Y << 4) - oy) + 1.0f;
        float minZ = (float) (((long) chunkZ << 4) - oz) - 1.0f;
        float maxZ = (float) ((((long) chunkZ + 1L) << 4) - oz) + 1.0f;
        if (frustumCuller.isBoxVisible(minX, minY, minZ, maxX, maxY, maxZ)) {
            invalidateAll();
            return true;
        }
        return false;
    }

    public void reset() {
        visibleColumnMasks.clear();
        cachedVisibleKeys.clear();
        cachedVisibleMasks.clear();
        cullingDirty = true;
        visibleCollectionDirty = true;
        coarseDirty = true;
        lastWasGpuDriven = false;
        lastCullX = Double.NaN;
        lastCullY = Double.NaN;
        lastCullZ = Double.NaN;
        lastCullYaw = Float.NaN;
        lastCullPitch = Float.NaN;
        lastProj0 = Float.NaN;
        lastProj5 = Float.NaN;
        lastRenderDistance = -1;
        lastCullFogEnd = Float.POSITIVE_INFINITY;
        lastCoarseX = Double.NaN;
        lastCoarseY = Double.NaN;
        lastCoarseZ = Double.NaN;
        lastCoarseYaw = Float.NaN;
        lastCoarsePitch = Float.NaN;
        lastCoarseProj0 = Float.NaN;
        lastCoarseProj5 = Float.NaN;
        lastCoarseRenderDist = -1;
        lastCoarseFogEnd = Float.POSITIVE_INFINITY;
        lastCoarseCircular = true;
    }

    public static boolean shouldRefreshCoarseVisibility(
            boolean dirty,
            double lastX, double lastY, double lastZ,
            float lastYaw, float lastPitch,
            float lastProj0, float lastProj5,
            int lastRenderDist,
            boolean lastCircular,
            float lastFogEnd,
            double camX, double camY, double camZ,
            float yaw, float pitch,
            float proj0, float proj5,
            int renderDist,
            boolean circular,
            float effectiveFogEnd,
            float moveBlocksThreshold,
            float angleDegThreshold
    ) {
        if (dirty
                || !Double.isFinite(lastX) || !Double.isFinite(lastY) || !Double.isFinite(lastZ)
                || !Float.isFinite(lastYaw) || !Float.isFinite(lastPitch)
                || !Float.isFinite(lastProj0) || !Float.isFinite(lastProj5)
                || !Double.isFinite(camX) || !Double.isFinite(camY) || !Double.isFinite(camZ)
                || !Float.isFinite(yaw) || !Float.isFinite(pitch)
                || !Float.isFinite(proj0) || !Float.isFinite(proj5)
                || Float.isNaN(effectiveFogEnd) || Float.isNaN(lastFogEnd)
                || renderDist != lastRenderDist
                || circular != lastCircular) {
            return true;
        }
        boolean fogChanged = (Float.isFinite(effectiveFogEnd) != Float.isFinite(lastFogEnd))
                || (Float.isFinite(effectiveFogEnd) && Math.abs(effectiveFogEnd - lastFogEnd) > 2.0f);
        if (fogChanged) {
            return true;
        }
        if (Math.abs(proj0 - lastProj0) + Math.abs(proj5 - lastProj5) > 1e-4f) {
            return true;
        }
        double moveThresh = Float.isFinite(moveBlocksThreshold) ? Math.max(0.05, moveBlocksThreshold) : 0.05;
        double dx = camX - lastX;
        double dy = camY - lastY;
        double dz = camZ - lastZ;
        if (dx * dx + dy * dy + dz * dz >= moveThresh * moveThresh) {
            return true;
        }
        float angleThresh = Float.isFinite(angleDegThreshold) ? Math.max(0.1f, angleDegThreshold) : 0.1f;
        float dYaw = Math.abs(wrapDegrees(yaw - lastYaw));
        float dPitch = Math.abs(pitch - lastPitch);
        return dYaw >= angleThresh || dPitch >= angleThresh;
    }

    private static float wrapDegrees(float deg) {
        float wrapped = deg % 360.0f;
        if (wrapped >= 180.0f) {
            wrapped -= 360.0f;
        } else if (wrapped < -180.0f) {
            wrapped += 360.0f;
        }
        return wrapped;
    }

    public void refreshIfNeeded(
            ChunkRenderBackend backend,
            EngineConfig cfg,
            FogStateController fogController,
            CameraState realCamera,
            CameraState originCamera,
            int renderDist
    ) {
        float proj0 = GlMatrixCapture.getLastProj0();
        float proj5 = GlMatrixCapture.getLastProj5();
        boolean mvpChanged = false;
        for (int i = 0; i < 16; i++) {
            if (Math.abs(mvpMatrix[i] - lastCullMvp[i]) > 1e-4f) {
                mvpChanged = true;
                break;
            }
        }
        float effectiveFogEnd = resolveEffectiveFogEnd(cfg, fogController, renderDist);
        boolean fogEndChanged = hasFogEndChanged(effectiveFogEnd);
        boolean gpuDriven = backend.isGpuDrivenTerrainActive();
        double camX = realCamera.x();
        double camY = realCamera.y();
        double camZ = realCamera.z();
        float yaw = realCamera.yaw();
        float pitch = realCamera.pitch();

        boolean cameraChanged = Double.isNaN(lastCullX)
                || gpuDriven != lastWasGpuDriven
                || mvpChanged
                || fogEndChanged
                || Math.abs(camX - lastCullX) + Math.abs(camY - lastCullY) + Math.abs(camZ - lastCullZ) > 1e-3
                || Math.abs(yaw - lastCullYaw) + Math.abs(pitch - lastCullPitch) > 1e-2
                || Math.abs(proj0 - lastProj0) + Math.abs(proj5 - lastProj5) > 1e-4f
                || renderDist != lastRenderDistance;

        if (cameraChanged || cullingDirty) {
            if (gpuDriven) {
                if (!lastWasGpuDriven) {
                    coarseDirty = true;
                }
                runGpuDrivenCollection(backend, cfg, realCamera, originCamera, renderDist, effectiveFogEnd, proj0, proj5);
            } else {
                runCollection(backend, cfg, realCamera, originCamera, renderDist, effectiveFogEnd);
            }
            lastCullX = camX;
            lastCullY = camY;
            lastCullZ = camZ;
            lastCullYaw = yaw;
            lastCullPitch = pitch;
            lastProj0 = proj0;
            lastProj5 = proj5;
            lastRenderDistance = renderDist;
            lastWasGpuDriven = gpuDriven;
        } else if (visibleCollectionDirty) {
            if (gpuDriven) {
                backend.collectGpuDrivenVisibleRegions(
                        frustumCuller, realCamera, originCamera, renderDist,
                        cfg.enableCircularRenderDistance, effectiveFogEnd
                );
                visibleCollectionDirty = false;
            } else {
                refreshFromCachedVisibility(backend, realCamera);
            }
        }
    }

    private void runGpuDrivenCollection(
            ChunkRenderBackend backend,
            EngineConfig cfg,
            CameraState realCamera,
            CameraState originCamera,
            int renderDist,
            float effectiveFogEnd,
            float proj0,
            float proj5
    ) {
        System.arraycopy(mvpMatrix, 0, lastCullMvp, 0, 16);
        cachedVisibleKeys.clear();
        cachedVisibleMasks.clear();
        backend.collectGpuDrivenVisibleRegions(
                frustumCuller, realCamera, originCamera, renderDist,
                cfg.enableCircularRenderDistance, effectiveFogEnd
        );

        float moveThreshold = cfg != null ? cfg.coarseVisibilityMoveBlocks : EngineConfig.DEFAULT_COARSE_VISIBILITY_MOVE_BLOCKS;
        float angleThreshold = cfg != null ? cfg.coarseVisibilityAngleDeg : EngineConfig.DEFAULT_COARSE_VISIBILITY_ANGLE_DEG;
        boolean circular = cfg == null || cfg.enableCircularRenderDistance;
        if (shouldRefreshCoarseVisibility(
                coarseDirty,
                lastCoarseX, lastCoarseY, lastCoarseZ,
                lastCoarseYaw, lastCoarsePitch,
                lastCoarseProj0, lastCoarseProj5,
                lastCoarseRenderDist, lastCoarseCircular, lastCoarseFogEnd,
                realCamera.x(), realCamera.y(), realCamera.z(),
                realCamera.yaw(), realCamera.pitch(),
                proj0, proj5,
                renderDist, circular, effectiveFogEnd,
                moveThreshold, angleThreshold
        )) {
            float paddingBlocks = Math.max(4.0f, moveThreshold * 2.0f + 4.0f);
            collectCoarseVisibleColumns(
                    frustumCuller, realCamera, originCamera, renderDist,
                    circular, effectiveFogEnd, paddingBlocks, visibleColumnMasks
            );
            lastCoarseX = realCamera.x();
            lastCoarseY = realCamera.y();
            lastCoarseZ = realCamera.z();
            lastCoarseYaw = realCamera.yaw();
            lastCoarsePitch = realCamera.pitch();
            lastCoarseProj0 = proj0;
            lastCoarseProj5 = proj5;
            lastCoarseRenderDist = renderDist;
            lastCoarseCircular = circular;
            lastCoarseFogEnd = effectiveFogEnd;
            coarseDirty = false;
        }
        lastCullFogEnd = effectiveFogEnd;
        cullingDirty = false;
        visibleCollectionDirty = false;
    }

    public static void collectCoarseVisibleColumns(
            FrustumCuller frustum,
            CameraState realCamera,
            CameraState originCamera,
            int renderDist,
            boolean circularEnabled,
            float effectiveFogEnd,
            Long2IntOpenHashMap outColumnMasks
    ) {
        collectCoarseVisibleColumns(
                frustum, realCamera, originCamera, renderDist,
                circularEnabled, effectiveFogEnd, 0.0f, outColumnMasks);
    }

    public static void collectCoarseVisibleColumns(
            FrustumCuller frustum,
            CameraState realCamera,
            CameraState originCamera,
            int renderDist,
            boolean circularEnabled,
            float effectiveFogEnd,
            float frustumPaddingBlocks,
            Long2IntOpenHashMap outColumnMasks
    ) {
        outColumnMasks.clear();
        if (frustum == null || realCamera == null || originCamera == null) {
            return;
        }
        float pad = Math.max(0.0f, frustumPaddingBlocks);
        int clampedDist = Math.max(1, Math.min(EngineConstants.MAX_RENDER_DISTANCE, renderDist));
        int camCx = realCamera.chunkX();
        int camCz = realCamera.chunkZ();
        int minCx = camCx - clampedDist;
        int maxCx = camCx + clampedDist;
        int minCz = camCz - clampedDist;
        int maxCz = camCz + clampedDist;

        double ox = originCamera.x();
        double oy = originCamera.y();
        double oz = originCamera.z();
        double rx = realCamera.x();
        double ry = realCamera.y();
        double rz = realCamera.z();

        float maxDistBlocks = (clampedDist + 0.5f) * EngineConstants.SECTION_SIZE + pad;
        float maxDistSq = maxDistBlocks * maxDistBlocks;
        boolean fogActive = Float.isFinite(effectiveFogEnd) && effectiveFogEnd > 0.0f;
        float fogMaxDist = fogActive ? (effectiveFogEnd + HierarchicalVisibilityCuller.FOG_CULL_PADDING + pad) : Float.POSITIVE_INFINITY;
        float fogMaxDistSq = fogActive ? fogMaxDist * fogMaxDist : Float.POSITIVE_INFINITY;

        int minRx = Math.floorDiv(minCx, COARSE_REGION_X);
        int maxRx = Math.floorDiv(maxCx, COARSE_REGION_X);
        int minRz = Math.floorDiv(minCz, COARSE_REGION_Z);
        int maxRz = Math.floorDiv(maxCz, COARSE_REGION_Z);

        for (int regX = minRx; regX <= maxRx; regX++) {
            int rMinCx = Math.max(minCx, regX * COARSE_REGION_X);
            int rMaxCx = Math.min(maxCx, (regX + 1) * COARSE_REGION_X - 1);
            float rMinWorldX = (float) ((rMinCx << 4) - ox) - pad;
            float rMaxWorldX = (float) (((rMaxCx + 1) << 4) - ox) + pad;
            for (int regZ = minRz; regZ <= maxRz; regZ++) {
                int rMinCz = Math.max(minCz, regZ * COARSE_REGION_Z);
                int rMaxCz = Math.min(maxCz, (regZ + 1) * COARSE_REGION_Z - 1);
                float rMinWorldZ = (float) ((rMinCz << 4) - oz) - pad;
                float rMaxWorldZ = (float) (((rMaxCz + 1) << 4) - oz) + pad;

                for (int regY = 0; regY < COARSE_REGION_Y_SLICES; regY++) {
                    int baseSy = regY * COARSE_REGION_Y;
                    float rMinWorldY = (float) ((baseSy << 4) - oy) - pad;
                    float rMaxWorldY = (float) (((baseSy + COARSE_REGION_Y) << 4) - oy) + pad;
                    int regClass = frustum.classifyBox(
                            rMinWorldX, rMinWorldY, rMinWorldZ,
                            rMaxWorldX, rMaxWorldY, rMaxWorldZ
                    );
                    if (regClass == FrustumCuller.OUTSIDE) {
                        continue;
                    }
                    int sliceAllMask = 0xF << baseSy;
                    for (int cx = rMinCx; cx <= rMaxCx; cx++) {
                        float cMinX = (float) ((cx << 4) - ox) - pad;
                        float cMaxX = (float) (((cx + 1) << 4) - ox) + pad;
                        float dxH = 0.0f;
                        if (circularEnabled || fogActive) {
                            float relMinX = (float) ((cx << 4) - rx);
                            dxH = relMinX > 0.0f ? relMinX : (relMinX + 16.0f < 0.0f ? -(relMinX + 16.0f) : 0.0f);
                        }
                        for (int cz = rMinCz; cz <= rMaxCz; cz++) {
                            float dzH = 0.0f;
                            float horizDistSq = 0.0f;
                            if (circularEnabled || fogActive) {
                                float relMinZ = (float) ((cz << 4) - rz);
                                dzH = relMinZ > 0.0f ? relMinZ : (relMinZ + 16.0f < 0.0f ? -(relMinZ + 16.0f) : 0.0f);
                                horizDistSq = dxH * dxH + dzH * dzH;
                                if (circularEnabled && horizDistSq > maxDistSq) {
                                    continue;
                                }
                                if (fogActive && horizDistSq > fogMaxDistSq) {
                                    continue;
                                }
                            }

                            int addMask = 0;
                            if (regClass == FrustumCuller.INSIDE) {
                                if (!fogActive) {
                                    addMask = sliceAllMask;
                                } else {
                                    for (int dy = 0; dy < COARSE_REGION_Y; dy++) {
                                        int sy = baseSy + dy;
                                        float relMinY = (float) ((sy << 4) - ry);
                                        float dyV = relMinY > 0.0f ? relMinY : (relMinY + 16.0f < 0.0f ? -(relMinY + 16.0f) : 0.0f);
                                        if (horizDistSq + dyV * dyV <= fogMaxDistSq) {
                                            addMask |= (1 << sy);
                                        }
                                    }
                                }
                            } else {
                                float cMinZ = (float) ((cz << 4) - oz) - pad;
                                float cMaxZ = (float) (((cz + 1) << 4) - oz) + pad;
                                int colClass = frustum.classifyBox(cMinX, rMinWorldY, cMinZ, cMaxX, rMaxWorldY, cMaxZ);
                                if (colClass == FrustumCuller.OUTSIDE) {
                                    continue;
                                }
                                if (colClass == FrustumCuller.INSIDE && !fogActive) {
                                    addMask = sliceAllMask;
                                } else {
                                    for (int dy = 0; dy < COARSE_REGION_Y; dy++) {
                                        int sy = baseSy + dy;
                                        if (fogActive) {
                                            float relMinY = (float) ((sy << 4) - ry);
                                            float dyV = relMinY > 0.0f ? relMinY : (relMinY + 16.0f < 0.0f ? -(relMinY + 16.0f) : 0.0f);
                                            if (horizDistSq + dyV * dyV > fogMaxDistSq) {
                                                continue;
                                            }
                                        }
                                        if (colClass == FrustumCuller.INSIDE) {
                                            addMask |= (1 << sy);
                                        } else {
                                            float sMinY = (float) ((sy << 4) - oy) - pad;
                                            float sMaxY = (float) (((sy + 1) << 4) - oy) + pad;
                                            if (frustum.isBoxVisible(cMinX, sMinY, cMinZ, cMaxX, sMaxY, cMaxZ)) {
                                                addMask |= (1 << sy);
                                            }
                                        }
                                    }
                                }
                            }

                            if (addMask != 0) {
                                long colKey = (((long) cx) << 32) | (cz & 0xFFFFFFFFL);
                                outColumnMasks.put(colKey, outColumnMasks.get(colKey) | addMask);
                            }
                        }
                    }
                }
            }
        }
        int camSy = Math.max(0, Math.min(EngineConstants.WORLD_SECTIONS_Y - 1, realCamera.sectionY()));
        long camColKey = (((long) camCx) << 32) | (camCz & 0xFFFFFFFFL);
        outColumnMasks.put(camColKey, outColumnMasks.get(camColKey) | (1 << camSy));
    }

    private void refreshFromCachedVisibility(ChunkRenderBackend backend, CameraState realCamera) {
        backend.beginVisibleCollection();
        SmartAnimationTracker.beginVisibleCollection();
        visibleColumnMasks.clear();
        activeCollectionBackend = backend;
        try {
            for (int i = 0, n = cachedVisibleKeys.size(); i < n; i++) {
                long key = cachedVisibleKeys.getLong(i);
                submitVisibleSection(
                        SectionPosKey.unpackChunkX(key),
                        SectionPosKey.unpackSectionY(key),
                        SectionPosKey.unpackChunkZ(key),
                        cachedVisibleMasks.getInt(i)
                );
            }
        } finally {
            activeCollectionBackend = null;
        }
        backend.finishVisibleCollection(realCamera);
        visibleCollectionDirty = false;
    }

    private void filterCachedByTighterFog(ChunkRenderBackend backend, CameraState realCamera, float effectiveFogEnd) {
        float fogMaxDist = effectiveFogEnd + HierarchicalVisibilityCuller.FOG_CULL_PADDING;
        float fogMaxDistSq = fogMaxDist * fogMaxDist;
        double camX = realCamera.x();
        double camY = realCamera.y();
        double camZ = realCamera.z();
        int startCx = realCamera.chunkX();
        int startSy = realCamera.sectionY();
        int startCz = realCamera.chunkZ();

        backend.beginVisibleCollection();
        SmartAnimationTracker.beginVisibleCollection();
        visibleColumnMasks.clear();
        activeCollectionBackend = backend;
        int writeIdx = 0;
        try {
            for (int i = 0, n = cachedVisibleKeys.size(); i < n; i++) {
                long key = cachedVisibleKeys.getLong(i);
                int cx = SectionPosKey.unpackChunkX(key);
                int sy = SectionPosKey.unpackSectionY(key);
                int cz = SectionPosKey.unpackChunkZ(key);
                boolean keep = (cx == startCx && sy == startSy && cz == startCz);
                if (!keep) {
                    float sFogMinX = (float) ((cx << 4) - camX);
                    float sFogMinY = (float) ((sy << 4) - camY);
                    float sFogMinZ = (float) ((cz << 4) - camZ);
                    float sDx = sFogMinX > 0.0f ? sFogMinX : (sFogMinX + 16.0f < 0.0f ? -(sFogMinX + 16.0f) : 0.0f);
                    float sDy = sFogMinY > 0.0f ? sFogMinY : (sFogMinY + 16.0f < 0.0f ? -(sFogMinY + 16.0f) : 0.0f);
                    float sDz = sFogMinZ > 0.0f ? sFogMinZ : (sFogMinZ + 16.0f < 0.0f ? -(sFogMinZ + 16.0f) : 0.0f);
                    keep = (sDx * sDx + sDy * sDy + sDz * sDz) <= fogMaxDistSq;
                }
                if (keep) {
                    int facingMask = cachedVisibleMasks.getInt(i);
                    if (writeIdx != i) {
                        cachedVisibleKeys.set(writeIdx, key);
                        cachedVisibleMasks.set(writeIdx, facingMask);
                    }
                    writeIdx++;
                    submitVisibleSection(cx, sy, cz, facingMask);
                }
            }
            if (writeIdx < cachedVisibleKeys.size()) {
                cachedVisibleKeys.size(writeIdx);
                cachedVisibleMasks.size(writeIdx);
            }
        } finally {
            activeCollectionBackend = null;
        }
        backend.finishVisibleCollection(realCamera);
        lastCullFogEnd = effectiveFogEnd;
        visibleCollectionDirty = false;
    }

    public void onFogUpdated(
            ChunkRenderBackend backend,
            EngineConfig cfg,
            FogStateController fogController,
            CameraState realCamera,
            CameraState originCamera,
            int renderDist
    ) {
        if (!cfg.enableFogCulling || backend == null || realCamera == null || originCamera == null) {
            return;
        }
        float effectiveFogEnd = resolveEffectiveFogEnd(cfg, fogController, renderDist);
        if (!hasFogEndChanged(effectiveFogEnd)) {
            return;
        }
        if (backend.isGpuDrivenTerrainActive()) {
            coarseDirty = true;
            runGpuDrivenCollection(
                    backend, cfg, realCamera, originCamera, renderDist, effectiveFogEnd,
                    GlMatrixCapture.getLastProj0(), GlMatrixCapture.getLastProj5());
            lastRenderDistance = renderDist;
            lastWasGpuDriven = true;
            return;
        }
        boolean fogTightened = Float.isFinite(effectiveFogEnd)
                && !cullingDirty
                && !lastWasGpuDriven
                && !Double.isNaN(lastCullX)
                && renderDist == lastRenderDistance
                && (!Float.isFinite(lastCullFogEnd) || effectiveFogEnd < lastCullFogEnd);
        if (fogTightened) {
            filterCachedByTighterFog(backend, realCamera, effectiveFogEnd);
        } else {
            runCollection(backend, cfg, realCamera, originCamera, renderDist, effectiveFogEnd);
            lastRenderDistance = renderDist;
            lastWasGpuDriven = false;
        }
    }

    private void runCollection(
            ChunkRenderBackend backend,
            EngineConfig cfg,
            CameraState realCamera,
            CameraState originCamera,
            int renderDist,
            float effectiveFogEnd
    ) {
        System.arraycopy(mvpMatrix, 0, lastCullMvp, 0, 16);
        backend.beginVisibleCollection();
        SmartAnimationTracker.beginVisibleCollection();
        visibleColumnMasks.clear();
        cachedVisibleKeys.clear();
        cachedVisibleMasks.clear();

        activeCollectionBackend = backend;
        try {
            visibilityCuller.collectVisibleSections(
                    realCamera,
                    originCamera,
                    frustumCuller,
                    renderDist,
                    visibilityMaskLookup,
                    visibleSectionConsumer,
                    cfg.enableCaveCulling,
                    cfg.enableCircularRenderDistance,
                    effectiveFogEnd
            );
        } finally {
            activeCollectionBackend = null;
        }
        backend.finishVisibleCollection(realCamera);
        lastCullFogEnd = effectiveFogEnd;
        cullingDirty = false;
        visibleCollectionDirty = false;
    }

    public static float resolveEffectiveFogEnd(EngineConfig cfg, FogStateController fogController, int renderDist) {
        if (cfg == null || fogController == null || !cfg.enableFogCulling || fogController.getActiveMode() != 1) {
            return Float.POSITIVE_INFINITY;
        }
        float end = fogController.getActiveEnd();
        if (!Float.isFinite(end) || end <= 0.0f) {
            return Float.POSITIVE_INFINITY;
        }
        int clampedDist = Math.max(1, Math.min(EngineConstants.MAX_RENDER_DISTANCE, renderDist));
        float circularLimitBlocks = (clampedDist + 0.5f) * EngineConstants.SECTION_SIZE;
        if (end + HierarchicalVisibilityCuller.FOG_CULL_PADDING >= circularLimitBlocks - 8.0f) {
            return Float.POSITIVE_INFINITY;
        }
        return end;
    }

    private boolean hasFogEndChanged(float effectiveFogEnd) {
        return (Float.isFinite(effectiveFogEnd) != Float.isFinite(lastCullFogEnd))
                || (Float.isFinite(effectiveFogEnd) && Math.abs(effectiveFogEnd - lastCullFogEnd) > 2.0f);
    }
}
