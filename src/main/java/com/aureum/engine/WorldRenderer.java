package com.aureum.engine;

import com.aureum.AureumMod;
import com.aureum.config.EngineConfig;
import com.aureum.config.GpuCullingPolicy;
import com.aureum.config.HardwareAutoConfigurator;
import com.aureum.config.HardwareDetector;
import com.aureum.config.UnsupportedHardwareGuard;
import com.aureum.core.particle.ParticleCullingManager;
import com.aureum.debug.ChunkLoadMetrics;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.engine.backend.RenderPassType;
import com.aureum.engine.backend.gl45.GL45MDIBackend;
import com.aureum.engine.culling.FrustumCuller;
import com.aureum.engine.culling.HierarchicalVisibilityCuller;
import com.aureum.engine.culling.SectionPosKey;
import com.aureum.engine.meshing.ChunkMeshingPipeline;
import com.aureum.engine.meshing.QuadEncoder;
import com.aureum.engine.pipeline.CompatibilityFallback;
import com.aureum.engine.pipeline.EntityPassRenderer;
import com.aureum.engine.pipeline.FogStateController;
import com.aureum.engine.pipeline.FogStateMirror;
import com.aureum.engine.pipeline.particle.FastParticleRenderer;
import com.aureum.features.dynamiclights.OpacityVolumeGrid;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.DestroyBlockProgress;
import net.minecraft.client.renderer.chunk.RenderChunk;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.client.shader.ShaderGroup;
import net.minecraft.entity.Entity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.BlockRenderLayer;

import java.util.Map;
import java.util.Set;

public final class WorldRenderer {
    private static final WorldRenderer INSTANCE = new WorldRenderer();
    private static final long WORKER_STALL_THRESHOLD_NS = 2_000_000_000L;

    private final CompatibilityFallback fallback = new CompatibilityFallback();
    private final EntityPassRenderer entityPassRenderer = new EntityPassRenderer();
    private final ChunkStreamingCoordinator streaming = new ChunkStreamingCoordinator();
    private final VisibilityCoordinator visibility = new VisibilityCoordinator();
    private final FrameBudgetController budgetController = new FrameBudgetController();
    private final FrameTelemetry telemetry = new FrameTelemetry();
    private final RendererLifecycleController lifecycle = new RendererLifecycleController();
    private final DynamicLightFrameCoordinator dynamicLights = new DynamicLightFrameCoordinator();
    private final FogStateController fogController = new FogStateController();
    private final LongArrayList evictedKeysScratch = new LongArrayList(256);
    private final float[] cameraOffsetScratch = new float[3];
    private final double[] lookVectorScratch = new double[3];
    private final java.util.function.LongPredicate sectionChunkLoadedPredicate =
            key -> ChunkStreamingCoordinator.isSectionChunkLoaded(this.activeWorld, key);

    private ChunkRenderBackend backend;
    private ChunkMeshingPipeline meshingPipeline;
    private WorldClient activeWorld;
    private CameraState lastCamera;
    private CameraState lastRealCamera;
    private double framePartialTicks = 1.0;

    private boolean fogCapturedThisFrame = false;
    private boolean hiZCapturedThisFrame = false;
    private long lastCheckedVramMutationVersion = -1L;
    private int lastVramCheckCamRx = Integer.MIN_VALUE;
    private int lastVramCheckCamRz = Integer.MIN_VALUE;

    private WorldRenderer() {
    }

    public static WorldRenderer getInstance() {
        return INSTANCE;
    }

    public boolean isActive() {
        return lifecycle.isActive() && backend != null && meshingPipeline != null;
    }

    public boolean isHandlingRenderers() {
        return lifecycle.isHandlingRenderers();
    }

    public boolean isReloadingResources() {
        return lifecycle.isReloadingResources();
    }

    public void resetCircuitBreakerAndReload() {
        lifecycle.clearCircuitBreakerForReload();
        onReloadRenderers();
    }

    public boolean hasNoChunkUpdates() {
        return meshingPipeline == null || meshingPipeline.getPendingTaskCount() == 0;
    }

    public boolean isCircuitBreakerTripped() {
        return lifecycle.isCircuitBreakerTripped();
    }

    public FogStateController getFogController() {
        return fogController;
    }

    public void beginChunkPacketScope() {
        streaming.beginChunkPacketScope();
    }

    public void endChunkPacketScope() {
        streaming.endChunkPacketScope();
    }

    public void onWorldChanged(WorldClient newWorld) {
        shutdown();
        if (AureumMod.getOffHeapArenaManager() != null) {
            AureumMod.getOffHeapArenaManager().trim();
        }
        ChunkLoadMetrics.getInstance().reset();
        lifecycle.markInactive();
        this.activeWorld = newWorld;
        activateEngine();
    }

    public void pauseMeshingForResourceReload() {
        lifecycle.beginResourceReloadPause();
        if (meshingPipeline != null) {
            meshingPipeline.close();
            meshingPipeline = null;
        }
    }

    public void resumeAfterResourceReload() {
        if (lifecycle.isReloadingResources()) {
            onReloadRenderers();
        }
    }

    public void onReloadRenderers() {
        if (!lifecycle.canStartReload()) {
            return;
        }
        if (activeWorld != null) {
            lifecycle.setReloadingInProgress(true);
            try {
                WorldClient world = activeWorld;
                shutdown();
                this.activeWorld = world;
                activateEngine();
            } finally {
                lifecycle.setReloadingInProgress(false);
            }
        }
    }

    private void activateEngine() {
        if (activeWorld == null || AureumMod.isCompatibilityBlocked() || AureumMod.getOffHeapArenaManager() == null) {
            return;
        }
        HardwareDetector.HardwareReport hw = AureumMod.getHardwareReport();
        UnsupportedHardwareGuard.enforceOrCrash(hw);
        HardwareAutoConfigurator.RuntimeSettings runtime = AureumMod.getRuntimeSettings();
        if (runtime == null) {
            runtime = HardwareAutoConfigurator.resolveRuntime(AureumMod.getConfig(), hw);
        }

        try {
            boolean useDsa = hw != null && hw.supportsDirectStateAccess();
            boolean computeSupported = hw == null || hw.supportsComputeShader();
            EngineConfig cfg = AureumMod.getConfig();
            GpuCullingPolicy.Resolution cullRes = GpuCullingPolicy.resolve(
                    cfg != null ? cfg.terrainCullingMode : EngineConfig.TerrainCullingMode.AUTO,
                    hw,
                    cfg != null ? cfg.vramPreset : EngineConfig.VramPreset.AUTO
            );
            if (cullRes.hasAdvisory()) {
                AureumMod.LOGGER.warn("Terrain Culling [{}]: {}", cullRes.requestedMode(), cullRes.advisoryMessage());
            }
            this.backend = new GL45MDIBackend(useDsa, computeSupported, cfg != null ? cfg.dynamicLightMode : EngineConfig.DynamicLightMode.OFF);
            this.backend.setVramBudgetMb(runtime.vramBudgetMb());
            if (cfg != null) {
                this.backend.setHeavyOpLimits(cfg.maxRegionCreatesPerFrame, cfg.maxVboGrowsPerFrame);
            }
            this.backend.configureTerrainCulling(cullRes, hw != null && hw.supportsIndirectParameters());
            this.backend.initialize();
            this.meshingPipeline = new ChunkMeshingPipeline(
                    AureumMod.getOffHeapArenaManager(),
                    fallback,
                    runtime.meshingThreads()
            );
            if (cfg != null) {
                this.meshingPipeline.updateLimits(cfg.maxPendingMeshTasks, cfg.maxCompletedMeshBackpressure);
            }
            this.fallback.resetStats();
            this.streaming.reset();
            this.fogController.reset();
            FogStateMirror.reset();
            this.visibility.reset();
            this.dynamicLights.reset();
            this.lastCheckedVramMutationVersion = -1L;
            this.lastVramCheckCamRx = Integer.MIN_VALUE;
            this.lastVramCheckCamRz = Integer.MIN_VALUE;
            this.lifecycle.markActive();
            AureumMod.LOGGER.info("WorldRenderer activated with {} ({} worker threads).",
                    backend.getName(), runtime.meshingThreads());
        } catch (Throwable t) {
            shutdown();
            throw UnsupportedHardwareGuard.buildBackendInitCrash(hw, t);
        }
    }

    public void reloadShaders() {
        if (isActive() && backend != null) {
            backend.setDynamicLightMode(AureumMod.getConfig().dynamicLightMode);
            backend.reloadShaders();
        }
    }

    public void applyTerrainCullingMode(GpuCullingPolicy.Resolution resolution) {
        if (isActive() && backend != null) {
            HardwareDetector.HardwareReport hw = AureumMod.getHardwareReport();
            backend.configureTerrainCulling(resolution, hw != null && hw.supportsIndirectParameters());
            visibility.invalidateAll();
        }
    }

    public GpuCullingPolicy.EffectiveMode getEffectiveTerrainCullingMode() {
        return backend != null ? backend.getEffectiveTerrainCullingMode() : GpuCullingPolicy.EffectiveMode.CPU;
    }

    public void markBlockRangeDirty(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        if (isActive() && activeWorld != null) {
            streaming.markBlockRangeDirty(activeWorld, minX, minY, minZ, maxX, maxY, maxZ);
            if (backend != null && !streaming.isInChunkPacketScope()) {
                backend.markDynamicLightBlockDirty(activeWorld, minX, minY, minZ, maxX, maxY, maxZ);
            }
        }
    }

    public void markLightRangeDirty(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        if (isActive() && activeWorld != null) {
            streaming.markLightRangeDirty(activeWorld, minX, minY, minZ, maxX, maxY, maxZ);
        }
    }

    public void markLightUpdate(int x, int y, int z) {
        if (isActive() && activeWorld != null) {
            streaming.markLightUpdate(activeWorld, x, y, z);
        }
    }

    public void invalidateCulling() {
        visibility.invalidateAll();
        if (backend != null) {
            backend.invalidateHiZ();
        }
    }

    public void markSectionDirty(int chunkX, int sectionY, int chunkZ) {
        if (isActive() && activeWorld != null) {
            streaming.markSectionDirty(chunkX, sectionY, chunkZ);
        }
    }

    public void onChunkLoaded(int chunkX, int chunkZ) {
        onChunkLoaded(chunkX, chunkZ, true);
    }

    public void onChunkLoaded(int chunkX, int chunkZ, boolean fullChunk) {
        if (!isActive() || activeWorld == null) {
            return;
        }
        long t0 = System.nanoTime();
        boolean removedAny = streaming.onChunkLoaded(activeWorld, meshingPipeline, backend, chunkX, chunkZ, fullChunk);
        if (removedAny) {
            visibility.invalidateColumnIfAffected(chunkX, chunkZ, lastCamera);
        }
        entityPassRenderer.onChunkLoaded(activeWorld, chunkX, chunkZ);
        if (backend != null) {
            backend.markDynamicLightChunkLoaded(activeWorld, chunkX, chunkZ);
        }
        ChunkLoadMetrics.getInstance().recordEngineChunkWork(System.nanoTime() - t0);
    }

    public void onChunkUnloaded(int chunkX, int chunkZ) {
        if (!isActive()) {
            return;
        }
        long t0 = System.nanoTime();
        streaming.onChunkUnloaded(meshingPipeline, backend, chunkX, chunkZ);
        visibility.invalidateColumnIfAffected(chunkX, chunkZ, lastCamera);
        ChunkLoadMetrics.getInstance().recordEngineChunkWork(System.nanoTime() - t0);
    }

    public void onClientTick() {
        if (!isActive() || activeWorld == null) {
            return;
        }
        dynamicLights.onClientTick(activeWorld, AureumMod.getConfig());
    }

    public void setupTerrain(Entity viewEntity, double partialTicks) {
        if (!isActive() || viewEntity == null || activeWorld == null) {
            return;
        }
        dynamicLights.beginFrameFlags();
        this.framePartialTicks = partialTicks;

        double entityX = viewEntity.lastTickPosX + (viewEntity.posX - viewEntity.lastTickPosX) * partialTicks;
        double entityY = viewEntity.lastTickPosY + (viewEntity.posY - viewEntity.lastTickPosY) * partialTicks;
        double entityZ = viewEntity.lastTickPosZ + (viewEntity.posZ - viewEntity.lastTickPosZ) * partialTicks;
        float yaw = viewEntity.prevRotationYaw + (viewEntity.rotationYaw - viewEntity.prevRotationYaw) * (float) partialTicks;
        float pitch = viewEntity.prevRotationPitch + (viewEntity.rotationPitch - viewEntity.prevRotationPitch) * (float) partialTicks;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.gameSettings.thirdPersonView == 2) {
            yaw += 180.0f;
            pitch = -pitch;
        }

        visibility.captureFrustum(cameraOffsetScratch);
        double camX = entityX + cameraOffsetScratch[0];
        double camY = entityY + cameraOffsetScratch[1];
        double camZ = entityZ + cameraOffsetScratch[2];

        lastCamera = new CameraState(
                entityX, entityY, entityZ, yaw, pitch,
                (int) Math.floor(entityX) >> 4, (int) Math.floor(entityY) >> 4, (int) Math.floor(entityZ) >> 4
        );
        lastRealCamera = new CameraState(
                camX, camY, camZ, yaw, pitch,
                (int) Math.floor(camX) >> 4, (int) Math.floor(camY) >> 4, (int) Math.floor(camZ) >> 4
        );
        ParticleCullingManager.beginFrame();
        FastParticleRenderer.getInstance().beginFrame();
        fogCapturedThisFrame = false;

        EngineConfig cfg = AureumMod.getConfig();
        long t0 = System.nanoTime();
        if (!prepareFrameAndTelemetry(mc, cfg, t0)) {
            return;
        }
        long t1 = System.nanoTime();

        HardwareAutoConfigurator.RuntimeSettings runtime = AureumMod.getRuntimeSettings();
        if (runtime == null) {
            runtime = HardwareAutoConfigurator.resolveRuntime(cfg, AureumMod.getHardwareReport());
        }

        updateDynamicLightsPhase(cfg, runtime, entityX, entityY, entityZ, partialTicks);
        long t2 = System.nanoTime();
        telemetry.setDynLightsNs(t2 - t1);

        drainMesherRetries();
        telemetry.setAlfheimFlushNs(0L);
        long t3 = System.nanoTime();

        int renderDist = Math.max(1, Math.min(EngineConstants.MAX_RENDER_DISTANCE, mc.gameSettings.renderDistanceChunks));
        long unlimitedFloorNs = (long) (cfg.unlimitedFrameFloorMs * 1_000_000.0f);
        FrameBudgetController.FrameBudgetPlan budgetPlan = budgetController.computeFrameBudgetPlan(
                runtime.captureBudgetNs(),
                runtime.uploadBudgetNs(),
                t3 - t0,
                unlimitedFloorNs,
                streaming.hasMissingNearSections()
        );
        ChunkLoadScheduler.writeLookVectorFromAngles(yaw, pitch, lookVectorScratch);
        long captureDeadline = t3 + budgetPlan.captureBudgetNs();
        long captureUsedNs = streamAndCaptureChunksPhase(cfg, renderDist, camX, camY, camZ, lookVectorScratch, captureDeadline);

        long t4 = System.nanoTime();
        long remainingForUpload = Math.max(
                FrameBudgetController.MIN_ADAPTIVE_BUDGET_NS,
                budgetPlan.combinedBudgetNs() - captureUsedNs
        );
        long uploadBudget = Math.min(budgetPlan.uploadBudgetNs(), remainingForUpload);
        uploadMeshesAndBudgetPhase(cfg, camX, camY, camZ, lookVectorScratch, uploadBudget);
        long t5 = System.nanoTime();
        telemetry.setUploadNs(t5 - t4);
        budgetController.recordStreamingTime(t5 - t3);

        updateVisibilityPhase(mc, cfg, renderDist);
        long t6 = System.nanoTime();
        telemetry.setVisibilityCullNs(t6 - t5);
        com.aureum.api.TelemetryApi.publishOnRenderThread();
    }

    private boolean prepareFrameAndTelemetry(Minecraft mc, EngineConfig cfg, long t0) {
        budgetController.onFrameStart(t0, lifecycle.resolveEffectiveFpsCap(mc, t0));
        if (backend.isFrameOpen()) {
            backend.finishFrame();
        }
        if (cfg != null) {
            backend.setHeavyOpLimits(cfg.maxRegionCreatesPerFrame, cfg.maxVboGrowsPerFrame);
            meshingPipeline.updateLimits(cfg.maxPendingMeshTasks, cfg.maxCompletedMeshBackpressure);
        }
        backend.prepareFrame(lastCamera);
        long t1 = System.nanoTime();
        if (!backend.isFrameOpen()) {
            budgetController.recordSkippedFrame();
            telemetry.resetSkippedFrame(t1 - t0);
            return false;
        }
        telemetry.setPrepareFrameNs(t1 - t0);
        meshingPipeline.checkStalledWorkers(WORKER_STALL_THRESHOLD_NS);
        meshingPipeline.trimIdleMemoryIfNeeded(t1);
        return true;
    }

    private void updateDynamicLightsPhase(
            EngineConfig cfg,
            HardwareAutoConfigurator.RuntimeSettings runtime,
            double entityX, double entityY, double entityZ,
            double partialTicks
    ) {
        dynamicLights.updateFrame(
                activeWorld, backend, lastCamera, visibility.getFrustumCuller(),
                cfg, runtime, entityX, entityY, entityZ, partialTicks
        );
    }

    private long streamAndCaptureChunksPhase(
            EngineConfig cfg,
            int renderDist,
            double camX, double camY, double camZ,
            double[] look,
            long captureDeadline
    ) {
        long tStart = System.nanoTime();
        double fovBias = cfg.chunkFovBiasStrength;
        double verticalWeight = cfg.chunkVerticalDistanceWeight;

        meshingPipeline.reprioritizeQueuedTasks(
                camX, camY, camZ,
                look[0], look[1], look[2],
                fovBias, verticalWeight,
                cfg.reprioritizeAngleDeg
        );

        boolean urgentRemain = streaming.drainUrgentDirty(
                activeWorld, meshingPipeline, backend, captureDeadline,
                camX, camY, camZ,
                look[0], look[1], look[2],
                fovBias, verticalWeight
        );
        if (streaming.didLastDrainRemoveSection()) {
            invalidateCulling();
        }
        long tDisc0 = System.nanoTime();
        if (!urgentRemain) {
            streaming.discoverRadialSections(
                    activeWorld, meshingPipeline, lastRealCamera, renderDist, captureDeadline,
                    backend.getVramCapacityBytes(), backend.getVramBudgetBytes(),
                    cfg.enableCircularRenderDistance, fovBias, verticalWeight
            );
        }
        long tDisc1 = System.nanoTime();
        long discoverNs = Math.max(0L, tDisc1 - tDisc0);
        telemetry.setDiscoverRadialNs(discoverNs);
        if (!urgentRemain && !streaming.shouldDeferNeighborDirty() && tDisc1 < captureDeadline) {
            streaming.drainNeighborDirty(
                    activeWorld, meshingPipeline, backend, captureDeadline,
                    camX, camY, camZ,
                    look[0], look[1], look[2],
                    fovBias, verticalWeight
            );
            if (streaming.didLastDrainRemoveSection()) {
                invalidateCulling();
            }
        }
        long totalUsedNs = Math.max(0L, System.nanoTime() - tStart);
        telemetry.setDrainDirtyNs(Math.max(0L, totalUsedNs - discoverNs));
        return totalUsedNs;
    }

    private void uploadMeshesAndBudgetPhase(
            EngineConfig cfg,
            double camX, double camY, double camZ,
            double[] look,
            long uploadBudget
    ) {
        int uploaded = meshingPipeline.drainCompletedToBackend(
                backend,
                uploadBudget,
                streaming.getSectionVersions(),
                sectionChunkLoadedPredicate,
                camX, camY, camZ,
                look[0], look[1], look[2],
                cfg.chunkFovBiasStrength,
                cfg.chunkVerticalDistanceWeight
        );
        if (uploaded > 0) {
            RenderChunk.renderChunksUpdated += uploaded;
            if (meshingPipeline.didLastDrainChangeVisibility()) {
                invalidateCulling();
            } else {
                visibility.markVisibleCollectionDirty();
            }
        }

        long vramVersion = backend.getVramMutationVersion();
        int camRx = Math.floorDiv(lastCamera.chunkX(), EngineConstants.REGION_SIZE_X);
        int camRz = Math.floorDiv(lastCamera.chunkZ(), EngineConstants.REGION_SIZE_Z);
        if (vramVersion != lastCheckedVramMutationVersion
                || camRx != lastVramCheckCamRx
                || camRz != lastVramCheckCamRz) {
            evictedKeysScratch.clear();
            backend.enforceVramBudget(lastCamera, evictedKeysScratch);
            if (!evictedKeysScratch.isEmpty()) {
                streaming.onEvictedKeys(meshingPipeline, evictedKeysScratch);
                invalidateCulling();
            }
            lastCheckedVramMutationVersion = backend.getVramMutationVersion();
            lastVramCheckCamRx = camRx;
            lastVramCheckCamRz = camRz;
        }
    }

    private void updateVisibilityPhase(Minecraft mc, EngineConfig cfg, int renderDist) {
        backend.setRealCamera(lastRealCamera);
        Framebuffer fb = mc.getFramebuffer();
        if (fb != null) {
            backend.setMainFramebuffer(fb.framebufferObject, fb.framebufferWidth, fb.framebufferHeight);
        }
        visibility.refreshIfNeeded(backend, cfg, fogController, lastRealCamera, lastCamera, renderDist);
        backend.setFrameMvp(visibility.getMvpMatrix());
        uploadCullingParameters(cfg, renderDist);
        hiZCapturedThisFrame = false;
        backend.setSmoothLighting(mc.gameSettings.ambientOcclusion != 0);
    }

    private void drainMesherRetries() {
        meshingPipeline.drainRetrySectionKeys(this::markSectionDirtyByKey, 8);
    }

    private void markSectionDirtyByKey(long key) {
        streaming.markSectionDirty(
                SectionPosKey.unpackChunkX(key),
                SectionPosKey.unpackSectionY(key),
                SectionPosKey.unpackChunkZ(key)
        );
    }

    private void uploadCullingParameters(EngineConfig cfg, int renderDist) {
        int clampedDist = Math.max(1, Math.min(EngineConstants.MAX_RENDER_DISTANCE, renderDist));
        float maxDistBlocks = (clampedDist + 0.5f) * EngineConstants.SECTION_SIZE;
        float fogEnd = VisibilityCoordinator.resolveEffectiveFogEnd(cfg, fogController, clampedDist);
        float fogEndPadded = Float.isFinite(fogEnd) ? (fogEnd + HierarchicalVisibilityCuller.FOG_CULL_PADDING) : Float.POSITIVE_INFINITY;
        float fogEndSq = Float.isFinite(fogEndPadded) ? fogEndPadded * fogEndPadded : Float.POSITIVE_INFINITY;
        backend.setCullingParameters(
                maxDistBlocks * maxDistBlocks,
                fogEndSq,
                cfg.enableCircularRenderDistance,
                cfg.enableFogCulling && Float.isFinite(fogEndPadded)
        );
    }

    public void onWorldFogSetup(float partialTicks) {
        if (!isActive() || activeWorld == null || lastRealCamera == null || backend == null || !backend.isFrameOpen()) {
            return;
        }
        fogController.captureAndApply(activeWorld, lastRealCamera, backend, partialTicks);
        fogCapturedThisFrame = true;
        int renderDist = Math.max(1, Math.min(EngineConstants.MAX_RENDER_DISTANCE, Minecraft.getMinecraft().gameSettings.renderDistanceChunks));
        EngineConfig cfg = AureumMod.getConfig();
        visibility.onFogUpdated(backend, cfg, fogController, lastRealCamera, lastCamera, renderDist);
        uploadCullingParameters(cfg, renderDist);
    }

    public void renderBlockLayer(BlockRenderLayer layer) {
        if (!isActive() || lastCamera == null) {
            return;
        }
        if (layer == BlockRenderLayer.TRANSLUCENT && !hiZCapturedThisFrame) {
            captureHiZFromMainFramebuffer();
        }
        RenderPassType pass = QuadEncoder.toPassType(layer);
        if (!backend.hasVisiblePass(pass)) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        mc.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
        mc.entityRenderer.enableLightmap();
        if (!fogCapturedThisFrame) {
            fogController.captureAndApply(activeWorld, lastRealCamera, backend, (float) framePartialTicks);
            fogCapturedThisFrame = true;
        }
        backend.renderPass(pass, lastCamera);
        mc.entityRenderer.disableLightmap();
    }

    public void endFrame() {
        if (isActive() && backend != null && backend.isFrameOpen()) {
            if (!hiZCapturedThisFrame && lastCamera != null) {
                captureHiZFromMainFramebuffer();
            }
            backend.finishFrame();
        }
        FastParticleRenderer.getInstance().finishFrame();
    }

    private void captureHiZFromMainFramebuffer() {
        hiZCapturedThisFrame = true;
        if (backend == null || lastCamera == null
                || backend.getEffectiveTerrainCullingMode() != GpuCullingPolicy.EffectiveMode.GPU_HIZ) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || mc.getFramebuffer() == null) {
            return;
        }
        Framebuffer fb = mc.getFramebuffer();
        backend.captureHiZDepth(fb.framebufferObject, fb.framebufferWidth, fb.framebufferHeight, lastCamera);
    }

    public void renderEntitiesAndTileEntities(
            Entity viewEntity,
            ICamera camera,
            float partialTicks,
            Set<TileEntity> globalTileEntities,
            Map<Integer, DestroyBlockProgress> damagedBlocks,
            boolean renderOutlines,
            Framebuffer entityOutlineFramebuffer,
            ShaderGroup entityOutlineShader
    ) {
        if (!isActive() || activeWorld == null) {
            return;
        }
        if (!hiZCapturedThisFrame) {
            captureHiZFromMainFramebuffer();
        }
        entityPassRenderer.render(
                activeWorld, viewEntity, camera, partialTicks,
                globalTileEntities, visibility.getVisibleColumnMasks(),
                damagedBlocks, renderOutlines, entityOutlineFramebuffer, entityOutlineShader
        );
    }

    public int getLastEntitiesTotal() {
        return entityPassRenderer.getLastEntitiesTotal();
    }

    public int getLastEntitiesRendered() {
        return entityPassRenderer.getLastEntitiesRendered();
    }

    public int getLastEntitiesHidden() {
        return entityPassRenderer.getLastEntitiesHidden();
    }

    public void setRenderingHand(boolean renderingHand) {
        dynamicLights.setRenderingHand(renderingHand);
    }

    public void setRenderingParticles(boolean renderingParticles) {
        dynamicLights.setRenderingParticles(renderingParticles);
    }

    public void setSamplingStaticLightOnly(boolean samplingStaticLightOnly) {
        dynamicLights.setSamplingStaticLightOnly(samplingStaticLightOnly);
    }

    public boolean isSamplingStaticLightOnly() {
        return dynamicLights.isSamplingStaticLightOnly();
    }

    public static boolean hasActiveEntityDynamicLights() {
        return INSTANCE.dynamicLights.hasActiveLights();
    }

    public boolean isApplyingEntityDynamicLight() {
        return dynamicLights.isApplyingEntityDynamicLight(entityPassRenderer.isRenderingEntities(), isActive());
    }

    public int getDynamicLightLevelAt(double x, double y, double z) {
        return getDynamicLightLightmapCoordAt(x, y, z) >> 4;
    }

    public double getFramePartialTicks() {
        return framePartialTicks;
    }

    public FrustumCuller getFrustumCuller() {
        return visibility.getFrustumCuller();
    }

    public int getActiveDynamicLightCount() {
        return dynamicLights.getActiveCount();
    }

    public int getDynamicLightLightmapCoordAt(double x, double y, double z) {
        return dynamicLights.sampleLightmapCoord(backend, isActive(), x, y, z, false);
    }

    public int getDynamicLightLightmapCoordAt(double x, double y, double z, boolean isSelfEntity) {
        return dynamicLights.sampleLightmapCoord(backend, isActive(), x, y, z, isSelfEntity);
    }

    public OpacityVolumeGrid getOpacityVolumeGrid() {
        return backend != null ? backend.getOpacityVolumeGrid() : null;
    }

    public void bindDynamicLightVolume() {
        if (isActive() && backend != null) {
            backend.bindDynamicLightVolume();
        }
    }

    public void unbindDynamicLightVolume() {
        if (backend != null) {
            backend.unbindDynamicLightVolume();
        }
    }

    public boolean bindDynamicLightsUbo() {
        return isActive() && backend != null && backend.bindDynamicLightsUbo();
    }

    public void unbindDynamicLightsUbo() {
        if (backend != null) {
            backend.unbindDynamicLightsUbo();
        }
    }

    public CameraState getLastCamera() {
        return lastCamera;
    }

    public CameraState getLastRealCamera() {
        return lastRealCamera;
    }

    public void handleRenderFailure(String stage, Throwable t) {
        lifecycle.tripCircuitBreaker(stage, t, this::shutdown);
    }

    public void processPendingFallbackReload() {
        lifecycle.processPendingFallbackReload();
    }

    public String getActiveCullingModeLabel() {
        return getEffectiveTerrainCullingMode().name();
    }

    public int getUploadedSectionCount() {
        return backend != null ? backend.getActiveSectionCount() : 0;
    }

    public int getVisibleSectionCount() {
        return backend != null ? backend.getVisibleSectionCount() : 0;
    }

    public int getPendingMeshCount() {
        return getPendingMeshTaskCount();
    }

    public int getCompletedMeshCount() {
        return getCompletedMeshQueueSize();
    }

    public long getVramUsedBytes() {
        return backend != null ? backend.getUsedVramBytes() : 0L;
    }

    public boolean isRenderingHand() {
        return dynamicLights.isRenderingHand();
    }

    public String getBackendName() {
        return backend != null ? backend.getName() : "Vanilla";
    }

    public ChunkRenderBackend.BackendStats getBackendStats() {
        return backend != null ? backend.getDebugStats() : ChunkRenderBackend.BackendStats.EMPTY;
    }

    public long getFallbackBlockCount() {
        return fallback.getFallbackBlockCount();
    }

    public long getBuiltSectionsTotal() {
        return meshingPipeline != null ? meshingPipeline.getBuiltSectionsTotal() : 0L;
    }

    public long getLastSetupPrepareFrameNs() {
        return telemetry.getPrepareFrameNs();
    }

    public long getLastSetupDynLightsNs() {
        return telemetry.getDynLightsNs();
    }

    public long getLastSetupAlfheimFlushNs() {
        return telemetry.getAlfheimFlushNs();
    }

    public long getLastSetupDrainDirtyNs() {
        return telemetry.getDrainDirtyNs();
    }

    public long getLastSetupUploadNs() {
        return telemetry.getUploadNs();
    }

    public long getLastSetupVisibilityCullNs() {
        return telemetry.getVisibilityCullNs();
    }

    public long getLastSetupDiscoverRadialNs() {
        return telemetry.getDiscoverRadialNs();
    }

    public int getDirtyQueueSize() {
        return streaming.getDirtyQueueSize();
    }

    public int getNeighborDirtyQueueSize() {
        return streaming.getNeighborDirtyQueueSize();
    }

    public int getPendingMeshTaskCount() {
        return meshingPipeline != null ? meshingPipeline.getPendingTaskCount() : 0;
    }

    public int getCompletedMeshQueueSize() {
        return meshingPipeline != null ? meshingPipeline.getCompletedQueueSize() : 0;
    }

    public void ensureFogCapturedForFrame() {
        if (!fogCapturedThisFrame && activeWorld != null && lastRealCamera != null && backend != null) {
            fogController.captureAndApply(activeWorld, lastRealCamera, backend, (float) framePartialTicks);
            fogCapturedThisFrame = true;
        }
    }

    public void shutdown() {
        lifecycle.markInactive();
        if (meshingPipeline != null) {
            meshingPipeline.close();
            meshingPipeline = null;
        }
        entityPassRenderer.reset();
        dynamicLights.reset();
        fogController.reset();
        budgetController.reset();
        com.aureum.engine.meshing.AsyncTranslucentSorter.getInstance().clearPending();
        fogCapturedThisFrame = false;
        lastCheckedVramMutationVersion = -1L;
        lastVramCheckCamRx = Integer.MIN_VALUE;
        lastVramCheckCamRz = Integer.MIN_VALUE;
        visibility.reset();
        streaming.reset();
        SubsystemLifecycleManager.notifyWorldShutdown();
        if (backend != null) {
            backend.destroy();
            backend = null;
        }
        FogStateMirror.reset();
        activeWorld = null;
        lastCamera = null;
        lastRealCamera = null;
        com.aureum.api.TelemetryApi.publishInactive();
    }
}
