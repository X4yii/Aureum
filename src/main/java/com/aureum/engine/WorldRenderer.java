package com.aureum.engine;

import com.aureum.AureumMod;
import com.aureum.config.EngineConfig;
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
import com.aureum.engine.culling.SectionPosKey;
import com.aureum.engine.meshing.ChunkMeshingPipeline;
import com.aureum.engine.meshing.QuadEncoder;
import com.aureum.engine.pipeline.CompatibilityFallback;
import com.aureum.engine.pipeline.EntityPassRenderer;
import com.aureum.engine.pipeline.FastCloudRenderer;
import com.aureum.engine.pipeline.FastWeatherRenderer;
import com.aureum.engine.pipeline.FogStateController;
import com.aureum.engine.pipeline.FogStateMirror;
import com.aureum.engine.pipeline.particle.FastParticleRenderer;
import com.aureum.features.animations.SmartAnimationTracker;
import com.aureum.features.dynamiclights.DynamicLightManager;
import com.aureum.features.dynamiclights.OpacityVolumeGrid;
import com.aureum.features.entitymodels.cem.CemRegistry;
import com.aureum.features.entitymodels.random.RandomEntitiesManager;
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
    private static final long ALFHEIM_FLUSH_INTERVAL_NS = 50_000_000L;

    private final CompatibilityFallback fallback = new CompatibilityFallback();
    private final EntityPassRenderer entityPassRenderer = new EntityPassRenderer();
    private final ChunkStreamingCoordinator streaming = new ChunkStreamingCoordinator();
    private final VisibilityCoordinator visibility = new VisibilityCoordinator();
    private final FrameTelemetry telemetry = new FrameTelemetry();
    private final DynamicLightManager dynamicLightManager = new DynamicLightManager();
    private final FogStateController fogController = new FogStateController();
    private final LongArrayList evictedKeysScratch = new LongArrayList(256);
    private final float[] cameraOffsetScratch = new float[3];

    private ChunkRenderBackend backend;
    private ChunkMeshingPipeline meshingPipeline;
    private WorldClient activeWorld;
    private CameraState lastCamera;
    private CameraState lastRealCamera;
    private double framePartialTicks = 1.0;

    private enum LifecycleState {
        INACTIVE,
        ACTIVE,
        RELOADING_RESOURCES,
        CIRCUIT_BREAKER_TRIPPED
    }

    private boolean fogCapturedThisFrame = false;
    private long lastAlfheimFlushNs = 0L;
    private LifecycleState lifecycleState = LifecycleState.INACTIVE;
    private boolean renderingHand = false;
    private boolean renderingParticles = false;
    private boolean samplingStaticLightOnly = false;
    private volatile boolean activeDynamicLightsPresent = false;
    private boolean reloadingInProgress = false;

    private WorldRenderer() {
    }

    public static WorldRenderer getInstance() {
        return INSTANCE;
    }

    public boolean isActive() {
        return lifecycleState == LifecycleState.ACTIVE && backend != null && meshingPipeline != null;
    }

    public boolean isHandlingRenderers() {
        return lifecycleState == LifecycleState.ACTIVE || lifecycleState == LifecycleState.RELOADING_RESOURCES;
    }

    public boolean isReloadingResources() {
        return lifecycleState == LifecycleState.RELOADING_RESOURCES;
    }

    public void resetCircuitBreakerAndReload() {
        if (lifecycleState == LifecycleState.CIRCUIT_BREAKER_TRIPPED) {
            lifecycleState = LifecycleState.INACTIVE;
        }
        onReloadRenderers();
    }

    public boolean hasNoChunkUpdates() {
        return meshingPipeline == null || meshingPipeline.getPendingTaskCount() == 0;
    }

    public boolean isCircuitBreakerTripped() {
        return lifecycleState == LifecycleState.CIRCUIT_BREAKER_TRIPPED;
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
        lifecycleState = LifecycleState.INACTIVE;
        this.activeWorld = newWorld;
        activateEngine();
    }

    public void pauseMeshingForResourceReload() {
        if (lifecycleState == LifecycleState.ACTIVE) {
            lifecycleState = LifecycleState.RELOADING_RESOURCES;
        }
        if (meshingPipeline != null) {
            meshingPipeline.close();
            meshingPipeline = null;
        }
    }

    public void resumeAfterResourceReload() {
        if (lifecycleState == LifecycleState.RELOADING_RESOURCES) {
            onReloadRenderers();
        }
    }

    public void onReloadRenderers() {
        if (lifecycleState == LifecycleState.CIRCUIT_BREAKER_TRIPPED || reloadingInProgress) {
            return;
        }
        if (activeWorld != null) {
            reloadingInProgress = true;
            try {
                WorldClient world = activeWorld;
                shutdown();
                this.activeWorld = world;
                activateEngine();
            } finally {
                reloadingInProgress = false;
            }
        }
    }

    private void activateEngine() {
        if (activeWorld == null) {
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
            this.backend = new GL45MDIBackend(useDsa);
            this.backend.setVramBudgetMb(runtime.vramBudgetMb());
            this.backend.initialize();
            this.meshingPipeline = new ChunkMeshingPipeline(
                    AureumMod.getOffHeapArenaManager(),
                    fallback,
                    runtime.meshingThreads()
            );
            this.fallback.resetStats();
            this.streaming.reset();
            this.fogController.reset();
            FogStateMirror.reset();
            this.visibility.reset();
            FastCloudRenderer.getInstance().invalidate();
            FastWeatherRenderer.getInstance().invalidate();
            this.lifecycleState = LifecycleState.ACTIVE;
            AureumMod.LOGGER.info("WorldRenderer activated with {} ({} worker threads).",
                    backend.getName(), runtime.meshingThreads());
        } catch (Throwable t) {
            shutdown();
            throw UnsupportedHardwareGuard.buildBackendInitCrash(hw, t);
        }
    }

    public void reloadShaders() {
        if (isActive() && backend != null) {
            backend.reloadShaders();
        }
    }

    public void markBlockRangeDirty(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        if (isActive() && activeWorld != null) {
            streaming.markBlockRangeDirty(activeWorld, minX, minY, minZ, maxX, maxY, maxZ);
            if (backend != null && !streaming.isInChunkPacketScope()) {
                backend.markDynamicLightBlockDirty(activeWorld, minX, minY, minZ, maxX, maxY, maxZ);
            }
        }
    }

    public void markLightUpdate(int x, int y, int z) {
        if (isActive() && activeWorld != null) {
            streaming.markLightUpdate(activeWorld, x, y, z);
        }
    }

    public void invalidateCulling() {
        visibility.invalidateAll();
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
            visibility.invalidateAll();
        }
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
        visibility.invalidateAll();
        ChunkLoadMetrics.getInstance().recordEngineChunkWork(System.nanoTime() - t0);
    }

    public void setupTerrain(Entity viewEntity, double partialTicks) {
        if (!isActive() || viewEntity == null || activeWorld == null) {
            return;
        }
        this.renderingHand = false;
        this.renderingParticles = false;
        this.samplingStaticLightOnly = false;
        this.framePartialTicks = partialTicks;

        double entityX = viewEntity.lastTickPosX + (viewEntity.posX - viewEntity.lastTickPosX) * partialTicks;
        double entityY = viewEntity.lastTickPosY + (viewEntity.posY - viewEntity.lastTickPosY) * partialTicks;
        double entityZ = viewEntity.lastTickPosZ + (viewEntity.posZ - viewEntity.lastTickPosZ) * partialTicks;
        float yaw = viewEntity.prevRotationYaw + (viewEntity.rotationYaw - viewEntity.prevRotationYaw) * (float) partialTicks;
        float pitch = viewEntity.prevRotationPitch + (viewEntity.rotationPitch - viewEntity.prevRotationPitch) * (float) partialTicks;
        if (Minecraft.getMinecraft().gameSettings.thirdPersonView == 2) {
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

        long t0 = System.nanoTime();
        if (backend.isFrameOpen()) {
            backend.finishFrame();
        }
        backend.prepareFrame(lastCamera);
        long t1 = System.nanoTime();
        if (!backend.isFrameOpen()) {
            telemetry.resetSkippedFrame(t1 - t0);
            return;
        }
        telemetry.setPrepareFrameNs(t1 - t0);
        meshingPipeline.checkStalledWorkers(WORKER_STALL_THRESHOLD_NS);

        EngineConfig cfg = AureumMod.getConfig();
        HardwareAutoConfigurator.RuntimeSettings runtime = AureumMod.getRuntimeSettings();
        if (runtime == null) {
            runtime = HardwareAutoConfigurator.resolveRuntime(cfg, AureumMod.getHardwareReport());
        }

        updateDynamicLights(cfg, runtime, entityX, entityY, entityZ, partialTicks);
        long t2 = System.nanoTime();
        telemetry.setDynLightsNs(t2 - t1);

        drainMesherRetries();
        flushAlfheimLightingIfNeeded(camX, camY, camZ);
        long t3 = System.nanoTime();
        telemetry.setAlfheimFlushNs(t3 - t2);

        int renderDist = Minecraft.getMinecraft().gameSettings.renderDistanceChunks;
        long captureDeadline = t3 + runtime.captureBudgetNs();
        boolean urgentRemain = streaming.drainUrgentDirty(activeWorld, meshingPipeline, backend, captureDeadline, camX, camY, camZ);
        if (streaming.didLastDrainRemoveSection()) {
            visibility.invalidateAll();
        }
        long tDisc0 = System.nanoTime();
        if (!urgentRemain) {
            streaming.discoverRadialSections(
                    activeWorld, meshingPipeline, lastRealCamera, renderDist, captureDeadline,
                    backend.getVramCapacityBytes(), backend.getVramBudgetBytes()
            );
        }
        long tDisc1 = System.nanoTime();
        long discoverNs = Math.max(0L, tDisc1 - tDisc0);
        telemetry.setDiscoverRadialNs(discoverNs);
        if (!urgentRemain && !streaming.shouldDeferNeighborDirty() && tDisc1 < captureDeadline) {
            streaming.drainNeighborDirty(activeWorld, meshingPipeline, backend, captureDeadline, camX, camY, camZ);
            if (streaming.didLastDrainRemoveSection()) {
                visibility.invalidateAll();
            }
        }
        long t4 = System.nanoTime();
        telemetry.setDrainDirtyNs((t4 - t3) - discoverNs);

        int uploaded = meshingPipeline.drainCompletedToBackend(
                backend,
                runtime.uploadBudgetNs(),
                streaming.getSectionVersions(),
                key -> ChunkStreamingCoordinator.isSectionChunkLoaded(activeWorld, key)
        );
        if (uploaded > 0) {
            RenderChunk.renderChunksUpdated += uploaded;
            if (meshingPipeline.didLastDrainChangeVisibility()) {
                visibility.invalidateAll();
            } else {
                visibility.markVisibleCollectionDirty();
            }
        }

        evictedKeysScratch.clear();
        backend.enforceVramBudget(lastCamera, evictedKeysScratch);
        if (!evictedKeysScratch.isEmpty()) {
            streaming.onEvictedKeys(meshingPipeline, evictedKeysScratch);
            visibility.invalidateAll();
        }
        long t5 = System.nanoTime();
        telemetry.setUploadNs(t5 - t4);

        visibility.refreshIfNeeded(backend, cfg, fogController, lastRealCamera, lastCamera, renderDist);
        long t6 = System.nanoTime();
        telemetry.setVisibilityCullNs(t6 - t5);
        backend.setFrameMvp(visibility.getMvpMatrix());
    }

    private void updateDynamicLights(
            EngineConfig cfg,
            HardwareAutoConfigurator.RuntimeSettings runtime,
            double entityX, double entityY, double entityZ,
            double partialTicks
    ) {
        if (cfg.dynamicLightMode != EngineConfig.DynamicLightMode.OFF && runtime.maxDynamicLights() > 0) {
            int camBlockX = (int) Math.floor(entityX);
            int camBlockY = (int) Math.floor(entityY);
            int camBlockZ = (int) Math.floor(entityZ);
            dynamicLightManager.update(activeWorld, lastCamera, visibility.getFrustumCuller(), runtime.maxDynamicLights(), partialTicks);
            activeDynamicLightsPresent = dynamicLightManager.getActiveCount() > 0;
            backend.uploadDynamicLights(dynamicLightManager, camBlockX, camBlockY, camBlockZ);
            backend.updateDynamicLightVolume(activeWorld, dynamicLightManager, camBlockX, camBlockY, camBlockZ, cfg.dynamicLightMode);
        } else if (activeDynamicLightsPresent) {
            dynamicLightManager.update(null, null, null, 0, partialTicks);
            backend.uploadDynamicLights(dynamicLightManager, 0, 0, 0);
            backend.updateDynamicLightVolume(activeWorld, dynamicLightManager, 0, 0, 0, EngineConfig.DynamicLightMode.OFF);
            activeDynamicLightsPresent = false;
        }
    }

    private void drainMesherRetries() {
        Long retryKey;
        while ((retryKey = meshingPipeline.pollRetrySectionKey()) != null) {
            streaming.markSectionDirty(
                    SectionPosKey.unpackChunkX(retryKey),
                    SectionPosKey.unpackSectionY(retryKey),
                    SectionPosKey.unpackChunkZ(retryKey)
            );
        }
    }

    private void flushAlfheimLightingIfNeeded(double camX, double camY, double camZ) {
        if (streaming.hasPendingWork()) {
            long nowNs = System.nanoTime();
            if (nowNs - lastAlfheimFlushNs >= ALFHEIM_FLUSH_INTERVAL_NS) {
                lastAlfheimFlushNs = nowNs;
                com.aureum.compat.AlfheimCompat.flushWorldLighting(
                        activeWorld, (int) Math.floor(camX), (int) Math.floor(camY), (int) Math.floor(camZ)
                );
            }
        }
    }

    public void onWorldFogSetup(float partialTicks) {
        if (!isActive() || activeWorld == null || lastRealCamera == null || backend == null || !backend.isFrameOpen()) {
            return;
        }
        fogController.captureAndApply(activeWorld, lastRealCamera, backend, partialTicks);
        fogCapturedThisFrame = true;
        int renderDist = Minecraft.getMinecraft().gameSettings.renderDistanceChunks;
        visibility.onFogUpdated(backend, AureumMod.getConfig(), fogController, lastRealCamera, lastCamera, renderDist);
    }

    public void renderBlockLayer(BlockRenderLayer layer) {
        if (!isActive() || lastCamera == null) {
            return;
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
            backend.finishFrame();
        }
        FastParticleRenderer.getInstance().finishFrame();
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
        entityPassRenderer.render(
                activeWorld, viewEntity, camera, partialTicks,
                globalTileEntities, visibility.getVisibleColumnMasks(),
                damagedBlocks, renderOutlines, entityOutlineFramebuffer, entityOutlineShader
        );
    }

    public void setRenderingHand(boolean renderingHand) {
        this.renderingHand = renderingHand;
        if (!renderingHand) {
            this.samplingStaticLightOnly = false;
        }
    }

    public void setRenderingParticles(boolean renderingParticles) {
        this.renderingParticles = renderingParticles;
        if (!renderingParticles) {
            this.samplingStaticLightOnly = false;
        }
    }

    public void setSamplingStaticLightOnly(boolean samplingStaticLightOnly) {
        this.samplingStaticLightOnly = samplingStaticLightOnly;
    }

    public boolean isSamplingStaticLightOnly() {
        return samplingStaticLightOnly;
    }

    public static boolean hasActiveEntityDynamicLights() {
        return INSTANCE.activeDynamicLightsPresent;
    }

    public boolean isApplyingEntityDynamicLight() {
        return activeDynamicLightsPresent
                && (entityPassRenderer.isRenderingEntities() || renderingHand || renderingParticles)
                && isActive();
    }

    public int getDynamicLightLevelAt(double x, double y, double z) {
        return dynamicLightManager.getDynamicLightLevelAt(x, y, z);
    }

    public double getFramePartialTicks() {
        return framePartialTicks;
    }

    public FrustumCuller getFrustumCuller() {
        return visibility.getFrustumCuller();
    }

    public int getActiveDynamicLightCount() {
        return dynamicLightManager.getActiveCount();
    }

    public int getDynamicLightLightmapCoordAt(double x, double y, double z) {
        OpacityVolumeGrid opGrid = backend != null ? backend.getOpacityVolumeGrid() : null;
        Minecraft mc = Minecraft.getMinecraft();
        boolean smooth = mc == null || mc.gameSettings.ambientOcclusion != 0;
        return dynamicLightManager.getDynamicLightLightmapCoordAt(x, y, z, opGrid, smooth);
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

    public void handleRenderFailure(String stage, Throwable t) {
        if (t instanceof OutOfMemoryError oom) {
            throw oom;
        }
        AureumMod.LOGGER.error("Render failure in {} — tripping circuit breaker and falling back to vanilla renderer.", stage, t);
        shutdown();
        lifecycleState = LifecycleState.CIRCUIT_BREAKER_TRIPPED;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && mc.renderGlobal != null && mc.world != null) {
            mc.renderGlobal.loadRenderers();
        }
    }

    public int getVisibleSectionCount() {
        return backend != null ? backend.getVisibleSectionCount() : 0;
    }

    public boolean isRenderingHand() {
        return renderingHand;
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
        lifecycleState = LifecycleState.INACTIVE;
        if (meshingPipeline != null) {
            meshingPipeline.close();
            meshingPipeline = null;
        }
        entityPassRenderer.reset();
        renderingHand = false;
        renderingParticles = false;
        samplingStaticLightOnly = false;
        activeDynamicLightsPresent = false;
        fogController.reset();
        FogStateMirror.reset();
        fogCapturedThisFrame = false;
        visibility.reset();
        streaming.reset();
        FastCloudRenderer.getInstance().invalidate();
        FastWeatherRenderer.getInstance().invalidate();
        FastParticleRenderer.getInstance().destroy();
        SmartAnimationTracker.reset();
        RandomEntitiesManager.getInstance().clearWorldCache();
        CemRegistry.getInstance().clearWorldCache();
        if (backend != null) {
            backend.destroy();
            backend = null;
        }
        activeWorld = null;
        lastCamera = null;
        lastRealCamera = null;
        com.aureum.api.TelemetryApi.publishInactive();
    }
}
