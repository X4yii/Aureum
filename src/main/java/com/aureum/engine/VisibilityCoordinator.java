package com.aureum.engine;

import com.aureum.config.EngineConfig;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.engine.backend.gl45.GlMatrixCapture;
import com.aureum.engine.culling.FrustumCuller;
import com.aureum.engine.culling.HierarchicalVisibilityCuller;
import com.aureum.engine.pipeline.FogStateController;
import com.aureum.features.animations.SmartAnimationTracker;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;

public final class VisibilityCoordinator {
    private final FrustumCuller frustumCuller = new FrustumCuller();
    private final HierarchicalVisibilityCuller visibilityCuller = new HierarchicalVisibilityCuller();
    private final Long2IntOpenHashMap visibleColumnMasks = new Long2IntOpenHashMap(512);
    private final float[] mvpMatrix = new float[16];
    private final float[] lastCullMvp = new float[16];
    private final float[] cameraOffsetScratch = new float[3];

    private double lastCullX = Double.NaN;
    private double lastCullY = Double.NaN;
    private double lastCullZ = Double.NaN;
    private float lastCullYaw = Float.NaN;
    private float lastCullPitch = Float.NaN;
    private float lastProj0 = Float.NaN;
    private float lastProj5 = Float.NaN;
    private int lastRenderDistance = -1;
    private float lastCullFogEnd = Float.POSITIVE_INFINITY;
    private boolean cullingDirty = true;
    private boolean visibleCollectionDirty = true;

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
    }

    public void reset() {
        visibleColumnMasks.clear();
        cullingDirty = true;
        visibleCollectionDirty = true;
        lastCullX = Double.NaN;
        lastCullY = Double.NaN;
        lastCullZ = Double.NaN;
        lastCullYaw = Float.NaN;
        lastCullPitch = Float.NaN;
        lastProj0 = Float.NaN;
        lastProj5 = Float.NaN;
        lastRenderDistance = -1;
        lastCullFogEnd = Float.POSITIVE_INFINITY;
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
        float effectiveFogEnd = resolveEffectiveFogEnd(cfg, fogController);
        boolean fogEndChanged = hasFogEndChanged(effectiveFogEnd);
        double camX = realCamera.x();
        double camY = realCamera.y();
        double camZ = realCamera.z();
        float yaw = realCamera.yaw();
        float pitch = realCamera.pitch();

        boolean cameraChanged = Double.isNaN(lastCullX)
                || mvpChanged
                || fogEndChanged
                || Math.abs(camX - lastCullX) + Math.abs(camY - lastCullY) + Math.abs(camZ - lastCullZ) > 1e-3
                || Math.abs(yaw - lastCullYaw) + Math.abs(pitch - lastCullPitch) > 1e-2
                || Math.abs(proj0 - lastProj0) + Math.abs(proj5 - lastProj5) > 1e-4f
                || renderDist != lastRenderDistance;

        if (cameraChanged || cullingDirty || visibleCollectionDirty) {
            runCollection(backend, cfg, realCamera, originCamera, renderDist, effectiveFogEnd);
            lastCullX = camX;
            lastCullY = camY;
            lastCullZ = camZ;
            lastCullYaw = yaw;
            lastCullPitch = pitch;
            lastProj0 = proj0;
            lastProj5 = proj5;
            lastRenderDistance = renderDist;
        }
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
        float effectiveFogEnd = resolveEffectiveFogEnd(cfg, fogController);
        if (hasFogEndChanged(effectiveFogEnd)) {
            runCollection(backend, cfg, realCamera, originCamera, renderDist, effectiveFogEnd);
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

        visibilityCuller.collectVisibleSections(
                realCamera,
                originCamera,
                frustumCuller,
                renderDist,
                backend::getVisibilityMask,
                (cx, sy, cz, facingMask) -> {
                    long colKey = (((long) cx) << 32) | (cz & 0xFFFFFFFFL);
                    visibleColumnMasks.put(colKey, visibleColumnMasks.get(colKey) | (1 << sy));
                    int[] spriteIds = backend.acceptVisibleSection(cx, sy, cz, facingMask);
                    if (spriteIds != null) {
                        SmartAnimationTracker.markVisible(spriteIds);
                    }
                },
                cfg.enableCaveCulling,
                cfg.enableCircularRenderDistance,
                effectiveFogEnd
        );
        backend.finishVisibleCollection(realCamera);
        lastCullFogEnd = effectiveFogEnd;
        cullingDirty = false;
        visibleCollectionDirty = false;
    }

    public static float resolveEffectiveFogEnd(EngineConfig cfg, FogStateController fogController) {
        return (cfg.enableFogCulling && fogController.getActiveMode() == 1 && fogController.getActiveEnd() > 0.0f)
                ? fogController.getActiveEnd()
                : Float.POSITIVE_INFINITY;
    }

    private boolean hasFogEndChanged(float effectiveFogEnd) {
        return (Float.isFinite(effectiveFogEnd) != Float.isFinite(lastCullFogEnd))
                || (Float.isFinite(effectiveFogEnd) && Math.abs(effectiveFogEnd - lastCullFogEnd) > 2.0f);
    }
}
