package com.aureum.engine;

import com.aureum.AureumMod;
import com.aureum.config.AureumConfig;
import com.aureum.config.HardwareAutoConfigurator;
import com.aureum.core.FrameTimeTracker;
import com.aureum.core.particle.ParticleCullingManager;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.engine.backend.RenderPassType;
import com.aureum.engine.backend.gl45.GL45MDIBackend;
import com.aureum.engine.backend.gl45.GlMatrixCapture;
import com.aureum.engine.culling.FrustumCuller;
import com.aureum.engine.culling.HierarchicalVisibilityCuller;
import com.aureum.engine.culling.SectionPosKey;
import com.aureum.engine.meshing.ChunkMeshingPipeline;
import com.aureum.engine.meshing.QuadEncoder;
import com.aureum.engine.pipeline.CompatibilityFallback;
import com.aureum.engine.pipeline.EntityPassRenderer;
import com.aureum.engine.pipeline.FastCloudRenderer;
import com.aureum.engine.pipeline.FastWeatherRenderer;
import com.aureum.engine.pipeline.FogStateController;
import com.aureum.engine.pipeline.particle.FastParticleRenderer;
import com.aureum.features.animations.SmartAnimationTracker;
import com.aureum.features.dynamiclights.DynamicLightManager;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.entity.Entity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.BlockRenderLayer;

import java.util.Set;

public final class AureumWorldRenderer {
    private static final AureumWorldRenderer INSTANCE = new AureumWorldRenderer();
    private static final long UPLOAD_BUDGET_NS = 1_500_000L;
    private static final long CAPTURE_BUDGET_NS = 1_500_000L;
    private static final long WORKER_STALL_THRESHOLD_NS = 2_000_000_000L;
    private static final long ALFHEIM_FLUSH_INTERVAL_NS = 50_000_000L;

    private final CompatibilityFallback fallback = new CompatibilityFallback();
    private final EntityPassRenderer entityPassRenderer = new EntityPassRenderer();
    private final ChunkStreamingCoordinator streaming = new ChunkStreamingCoordinator();
    private final FrustumCuller frustumCuller = new FrustumCuller();
    private final HierarchicalVisibilityCuller visibilityCuller = new HierarchicalVisibilityCuller();
    private final DynamicLightManager dynamicLightManager = new DynamicLightManager();
    private final FogStateController fogController = new FogStateController();
    private final Long2IntOpenHashMap visibleColumnMasks = new Long2IntOpenHashMap(512);
    private final LongArrayList evictedKeysScratch = new LongArrayList(256);

    private final float[] mvpMatrix = new float[16];
    private final float[] lastCullMvp = new float[16];
    private final float[] cameraOffsetScratch = new float[3];

    private ChunkRenderBackend backend;
    private ChunkMeshingPipeline meshingPipeline;
    private WorldClient activeWorld;
    private CameraState lastCamera;
    private CameraState lastRealCamera;
    private double framePartialTicks = 1.0;
    private double lastCullX = Double.NaN, lastCullY = Double.NaN, lastCullZ = Double.NaN;
    private float lastCullYaw = Float.NaN, lastCullPitch = Float.NaN;
    private float lastProj0 = Float.NaN, lastProj5 = Float.NaN;
    private int lastRenderDistance = -1;
    private float lastCullFogEnd = Float.POSITIVE_INFINITY;
    private enum LifecycleState {
        INACTIVE,
        ACTIVE,
        RELOADING_RESOURCES,
        CIRCUIT_BREAKER_TRIPPED
    }

    private boolean cullingDirty = true;
    private boolean visibleCollectionDirty = true;
    private boolean fogCapturedThisFrame = false;
    private long lastAlfheimFlushNs = 0L;
    private long lastSetupPrepareFrameNs = 0L;
    private long lastSetupDynLightsNs = 0L;
    private long lastSetupAlfheimFlushNs = 0L;
    private long lastSetupDrainDirtyNs = 0L;
    private long lastSetupUploadNs = 0L;
    private long lastSetupVisibilityCullNs = 0L;
    private long lastSetupDiscoverRadialNs = 0L;
    private LifecycleState lifecycleState = LifecycleState.INACTIVE;
    private boolean renderingHand = false;
    private boolean renderingParticles = false;
    private boolean samplingStaticLightOnly = false;
    private volatile boolean activeDynamicLightsPresent = false;

    private AureumWorldRenderer() {
        visibleColumnMasks.defaultReturnValue(0);
    }

    public static AureumWorldRenderer getInstance() {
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

    public void onWorldChanged(WorldClient newWorld) {
        shutdown();
        if (AureumMod.getOffHeapArenaManager() != null) {
            AureumMod.getOffHeapArenaManager().trim();
        }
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

    private boolean reloadingInProgress = false;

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
        if (activeWorld == null || !AureumMod.getConfig().enableChunkRenderer) {
            return;
        }
        HardwareAutoConfigurator.RuntimeSettings runtime = AureumMod.getRuntimeSettings();
        com.aureum.config.HardwareDetector.HardwareReport hw = AureumMod.getHardwareReport();
        if (runtime == null || !runtime.modernBackendActive()) {
            AureumMod.LOGGER.info("Aureum GL 4.3+ MDI backend not active on this GPU; keeping vanilla chunk renderer.");
            return;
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
            this.visibleColumnMasks.clear();
            this.visibilityCuller.invalidateCache();
            FastCloudRenderer.getInstance().invalidate();
            FastWeatherRenderer.getInstance().invalidate();
            this.cullingDirty = true;
            this.visibleCollectionDirty = true;
            this.lifecycleState = LifecycleState.ACTIVE;
            AureumMod.LOGGER.info("AureumWorldRenderer activated with {} ({} worker threads).",
                    backend.getName(), runtime.meshingThreads());
        } catch (Throwable t) {
            AureumMod.LOGGER.error("Failed to initialize GL45MDIBackend; falling back to vanilla renderer.", t);
            shutdown();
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
            if (backend != null) {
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
        cullingDirty = true;
        visibleCollectionDirty = true;
    }

    public void markSectionDirty(int chunkX, int sectionY, int chunkZ) {
        if (isActive() && activeWorld != null) {
            streaming.markSectionDirty(chunkX, sectionY, chunkZ);
        }
    }

    public void onChunkLoaded(int chunkX, int chunkZ) {
        if (!isActive() || activeWorld == null) {
            return;
        }
        streaming.onChunkLoaded(activeWorld, chunkX, chunkZ);
        if (backend != null) {
            var opacityGrid = backend.getOpacityVolumeGrid();
            if (opacityGrid != null) {
                opacityGrid.markChunkLoaded(activeWorld, chunkX, chunkZ);
            }
        }
    }

    public void onChunkUnloaded(int chunkX, int chunkZ) {
        if (!isActive()) {
            return;
        }
        streaming.onChunkUnloaded(meshingPipeline, backend, chunkX, chunkZ);
        cullingDirty = true;
        visibleCollectionDirty = true;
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

        GlMatrixCapture.captureMvp(mvpMatrix, cameraOffsetScratch);
        frustumCuller.setFromMatrix(mvpMatrix);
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
        lastSetupPrepareFrameNs = Math.max(0L, t1 - t0);
        if (!backend.isFrameOpen()) {
            lastSetupDynLightsNs = 0L;
            lastSetupAlfheimFlushNs = 0L;
            lastSetupDrainDirtyNs = 0L;
            lastSetupUploadNs = 0L;
            lastSetupVisibilityCullNs = 0L;
            lastSetupDiscoverRadialNs = 0L;
            return;
        }
        meshingPipeline.checkStalledWorkers(WORKER_STALL_THRESHOLD_NS);

        AureumConfig cfg = AureumMod.getConfig();
        HardwareAutoConfigurator.RuntimeSettings runtime = AureumMod.getRuntimeSettings();
        if (cfg.dynamicLightMode != AureumConfig.DynamicLightMode.OFF && runtime != null && runtime.maxDynamicLights() > 0) {
            int camBlockX = (int) Math.floor(entityX);
            int camBlockY = (int) Math.floor(entityY);
            int camBlockZ = (int) Math.floor(entityZ);
            dynamicLightManager.update(activeWorld, lastCamera, frustumCuller, runtime.maxDynamicLights(), partialTicks);
            activeDynamicLightsPresent = dynamicLightManager.getActiveCount() > 0;
            backend.uploadDynamicLights(dynamicLightManager, camBlockX, camBlockY, camBlockZ);
            backend.updateDynamicLightVolume(activeWorld, dynamicLightManager, camBlockX, camBlockY, camBlockZ, cfg.dynamicLightMode);
        } else {
            if (activeDynamicLightsPresent) {
                dynamicLightManager.update(null, null, null, 0, partialTicks);
                backend.uploadDynamicLights(dynamicLightManager, 0, 0, 0);
                activeDynamicLightsPresent = false;
            }
        }
        long t2 = System.nanoTime();
        lastSetupDynLightsNs = Math.max(0L, t2 - t1);

        Long retryKey;
        while ((retryKey = meshingPipeline.pollRetrySectionKey()) != null) {
            streaming.markSectionDirty(
                    SectionPosKey.unpackChunkX(retryKey),
                    SectionPosKey.unpackSectionY(retryKey),
                    SectionPosKey.unpackChunkZ(retryKey)
            );
        }

        if (streaming.hasPendingWork()) {
            long nowNs = System.nanoTime();
            if (nowNs - lastAlfheimFlushNs >= ALFHEIM_FLUSH_INTERVAL_NS) {
                lastAlfheimFlushNs = nowNs;
                com.aureum.compat.AlfheimCompat.flushWorldLighting(activeWorld, (int) Math.floor(camX), (int) Math.floor(camY), (int) Math.floor(camZ));
            }
        }
        long t3 = System.nanoTime();
        lastSetupAlfheimFlushNs = Math.max(0L, t3 - t2);

        long captureDeadline = t3 + CAPTURE_BUDGET_NS;
        streaming.drainDirty(activeWorld, meshingPipeline, backend, captureDeadline, camX, camY, camZ);
        if (streaming.didLastDrainRemoveSection()) {
            visibleCollectionDirty = true;
            cullingDirty = true;
        }
        long t4 = System.nanoTime();
        lastSetupDrainDirtyNs = Math.max(0L, t4 - t3);

        int uploaded = meshingPipeline.drainCompletedToBackend(
                backend,
                UPLOAD_BUDGET_NS,
                streaming.getSectionVersions(),
                key -> ChunkStreamingCoordinator.isSectionChunkLoaded(activeWorld, key)
        );
        if (uploaded > 0) {
            visibleCollectionDirty = true;
            if (meshingPipeline.didLastDrainChangeVisibility()) {
                cullingDirty = true;
            }
        }

        evictedKeysScratch.clear();
        backend.enforceVramBudget(lastCamera, evictedKeysScratch);
        if (!evictedKeysScratch.isEmpty()) {
            streaming.onEvictedKeys(meshingPipeline, evictedKeysScratch);
            cullingDirty = true;
            visibleCollectionDirty = true;
        }
        long t5 = System.nanoTime();
        lastSetupUploadNs = Math.max(0L, t5 - t4);

        int renderDist = Minecraft.getMinecraft().gameSettings.renderDistanceChunks;
        float proj0 = GlMatrixCapture.getLastProj0();
        float proj5 = GlMatrixCapture.getLastProj5();
        boolean mvpChanged = false;
        for (int i = 0; i < 16; i++) {
            if (Math.abs(mvpMatrix[i] - lastCullMvp[i]) > 1e-4f) {
                mvpChanged = true;
                break;
            }
        }
        float effectiveFogEnd = (cfg.enableFogCulling && fogController.getActiveMode() == 1 && fogController.getActiveEnd() > 0.0f)
                ? fogController.getActiveEnd()
                : Float.POSITIVE_INFINITY;
        boolean fogEndChanged = (Float.isFinite(effectiveFogEnd) != Float.isFinite(lastCullFogEnd))
                || (Float.isFinite(effectiveFogEnd) && Math.abs(effectiveFogEnd - lastCullFogEnd) > 2.0f);
        boolean cameraChanged = Double.isNaN(lastCullX)
                || mvpChanged
                || fogEndChanged
                || Math.abs(camX - lastCullX) + Math.abs(camY - lastCullY) + Math.abs(camZ - lastCullZ) > 1e-3
                || Math.abs(yaw - lastCullYaw) + Math.abs(pitch - lastCullPitch) > 1e-2
                || Math.abs(proj0 - lastProj0) + Math.abs(proj5 - lastProj5) > 1e-4f
                || renderDist != lastRenderDistance;

        if (cameraChanged || cullingDirty || visibleCollectionDirty) {
            System.arraycopy(mvpMatrix, 0, lastCullMvp, 0, 16);
            backend.beginVisibleCollection();
            SmartAnimationTracker.beginVisibleCollection();
            visibleColumnMasks.clear();

            visibilityCuller.collectVisibleSections(
                    lastRealCamera,
                    lastCamera,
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
                    cullingDirty,
                    cfg.enableCaveCulling,
                    cfg.enableCircularRenderDistance,
                    effectiveFogEnd
            );
            backend.finishVisibleCollection(lastRealCamera);

            lastCullX = camX;
            lastCullY = camY;
            lastCullZ = camZ;
            lastCullYaw = yaw;
            lastCullPitch = pitch;
            lastProj0 = proj0;
            lastProj5 = proj5;
            lastRenderDistance = renderDist;
            lastCullFogEnd = effectiveFogEnd;
            cullingDirty = false;
            visibleCollectionDirty = false;
        }
        long t6 = System.nanoTime();
        lastSetupVisibilityCullNs = Math.max(0L, t6 - t5);

        long discoveryDeadline = Math.max(captureDeadline, t6 + 400_000L);
        streaming.discoverRadialSections(
                activeWorld, meshingPipeline, lastRealCamera, renderDist, discoveryDeadline,
                backend.getVramCapacityBytes(), backend.getVramBudgetBytes()
        );
        backend.setFrameMvp(mvpMatrix);
        lastSetupDiscoverRadialNs = Math.max(0L, System.nanoTime() - t6);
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
            java.util.Map<Integer, net.minecraft.client.renderer.DestroyBlockProgress> damagedBlocks,
            boolean renderOutlines,
            net.minecraft.client.shader.Framebuffer entityOutlineFramebuffer,
            net.minecraft.client.shader.ShaderGroup entityOutlineShader
    ) {
        if (!isActive() || activeWorld == null) {
            return;
        }
        entityPassRenderer.render(
                activeWorld, viewEntity, camera, partialTicks,
                globalTileEntities, visibleColumnMasks,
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
        return frustumCuller;
    }

    public int getActiveDynamicLightCount() {
        return dynamicLightManager.getActiveCount();
    }

    public int getDynamicLightLightmapCoordAt(double x, double y, double z) {
        com.aureum.features.dynamiclights.OpacityVolumeGrid opGrid = backend != null ? backend.getOpacityVolumeGrid() : null;
        Minecraft mc = Minecraft.getMinecraft();
        boolean smooth = mc == null || mc.gameSettings.ambientOcclusion != 0;
        return dynamicLightManager.getDynamicLightLightmapCoordAt(x, y, z, opGrid, smooth);
    }

    public com.aureum.features.dynamiclights.OpacityVolumeGrid getOpacityVolumeGrid() {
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
        AureumMod.LOGGER.error("Aureum render failure in {} — tripping circuit breaker and falling back to vanilla renderer.", stage, t);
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
        return lastSetupPrepareFrameNs;
    }

    public long getLastSetupDynLightsNs() {
        return lastSetupDynLightsNs;
    }

    public long getLastSetupAlfheimFlushNs() {
        return lastSetupAlfheimFlushNs;
    }

    public long getLastSetupDrainDirtyNs() {
        return lastSetupDrainDirtyNs;
    }

    public long getLastSetupUploadNs() {
        return lastSetupUploadNs;
    }

    public long getLastSetupVisibilityCullNs() {
        return lastSetupVisibilityCullNs;
    }

    public long getLastSetupDiscoverRadialNs() {
        return lastSetupDiscoverRadialNs;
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
        fogCapturedThisFrame = false;
        cullingDirty = true;
        visibleCollectionDirty = true;
        lastCullX = Double.NaN;
        streaming.reset();
        visibleColumnMasks.clear();
        visibilityCuller.invalidateCache();
        FastCloudRenderer.getInstance().invalidate();
        FastWeatherRenderer.getInstance().invalidate();
        FastParticleRenderer.getInstance().destroy();
        SmartAnimationTracker.reset();
        com.aureum.features.entitymodels.random.RandomEntitiesManager.getInstance().clearWorldCache();
        com.aureum.features.entitymodels.cem.CemRegistry.getInstance().clearWorldCache();
        if (backend != null) {
            backend.destroy();
            backend = null;
        }
        activeWorld = null;
        lastCamera = null;
        lastRealCamera = null;
        com.aureum.api.AureumTelemetryApi.publishInactive();
    }
}
