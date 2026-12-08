package com.aureum.engine.backend.gl45;

import com.aureum.AureumMod;
import com.aureum.api.IRenderExtension;
import com.aureum.api.spi.SpiRegistry;
import com.aureum.config.EngineConfig;
import com.aureum.config.GpuCullingPolicy;
import com.aureum.config.HardwareAutoConfigurator;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.engine.backend.GLStateTracker;
import com.aureum.engine.backend.RenderPassType;
import com.aureum.engine.backend.gl45.gpudriven.GpuCullPipeline;
import com.aureum.engine.backend.gl45.gpudriven.GpuSectionTable;
import com.aureum.engine.backend.gl45.gpudriven.HiZPyramid;
import com.aureum.engine.culling.FrustumCuller;
import com.aureum.engine.pipeline.CelestialTextureBinder;
import com.aureum.features.dynamiclights.DynamicLightManager;
import com.aureum.features.dynamiclights.GpuLightVolume;
import com.aureum.features.dynamiclights.OpacityVolumeGrid;
import com.aureum.features.dynamiclights.UniformLightBuffer;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.client.multiplayer.WorldClient;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;

import java.util.List;

public final class GL45MDIBackend implements ChunkRenderBackend {
    private static final int INITIAL_COMMANDS_PER_FRAME = 65536;
    private static final boolean DEBUG_GL = Boolean.getBoolean("aureum.debug");

    private final boolean useDsa;
    private final boolean computeSupported;
    private EngineConfig.DynamicLightMode dynamicLightMode;
    private boolean smoothLighting = true;
    private final SharedIndexBuffer sharedIbo = new SharedIndexBuffer();
    private final PersistentRingBuffer ringBuffer = new PersistentRingBuffer(INITIAL_COMMANDS_PER_FRAME);
    private final TranslucentIndexRingBuffer translucentRingBuffer = new TranslucentIndexRingBuffer();
    private final StagingUploadBuffer stagingBuffer = new StagingUploadBuffer();
    private final UniformLightBuffer lightUbo = new UniformLightBuffer();
    private final GpuLightVolume lightVolume = new GpuLightVolume();
    private final ChunkShaderProgram shader = new ChunkShaderProgram();

    private final FrameSyncManager syncManager = new FrameSyncManager();
    private final RegionStorageManager regionStorage = new RegionStorageManager();
    private final MdiCommandBuilder commandBuilder = new MdiCommandBuilder();
    private final MdiCommandBuilder.PassDrawContext drawContext = new MdiCommandBuilder.PassDrawContext();
    private final GpuCullPipeline gpuCullPipeline = new GpuCullPipeline();
    private final GpuSectionTable gpuSectionTable = new GpuSectionTable();
    private final HiZPyramid hiZPyramid = new HiZPyramid();
    private final FrustumCuller frameFrustum = new FrustumCuller();

    private GpuCullingPolicy.EffectiveMode effectiveCullingMode = GpuCullingPolicy.EffectiveMode.CPU;
    private boolean supportsIndirectParameters = false;
    private float cullMaxDistSq = Float.POSITIVE_INFINITY;
    private float cullFogEndSq = Float.POSITIVE_INFINITY;
    private boolean cullCircularEnabled = true;
    private boolean cullFogEnabled = true;
    private int mainFboId = -1;
    private int mainFbWidth = 0;
    private int mainFbHeight = 0;
    private boolean frameOnMainFboResolved = false;
    private boolean frameOnMainFbo = false;
    private CameraState realCamera;

    private DynamicLightManager activeLightManager;
    private final float[] mvpMatrix = new float[16];
    private int fogMode = 0;
    private float fogR = 0.7f, fogG = 0.8f, fogB = 1.0f, fogStart = 0.0f, fogEnd = 0.0f, fogDensity = 0.0f;
    private int staleSectionsDiscarded = 0;
    private boolean initialized = false;
    private boolean lightVolumeAvailable = false;
    private boolean lightVolumeInitFailed = false;
    private int vramBudgetMb = HardwareAutoConfigurator.VRAM_BALANCED_MB;

    public GL45MDIBackend() {
        this(false, true, EngineConfig.DynamicLightMode.FAST);
    }

    public GL45MDIBackend(boolean useDsa) {
        this(useDsa, true, EngineConfig.DynamicLightMode.FAST);
    }

    public GL45MDIBackend(boolean useDsa, boolean computeSupported, EngineConfig.DynamicLightMode dynamicLightMode) {
        this.useDsa = useDsa;
        this.computeSupported = computeSupported;
        this.dynamicLightMode = dynamicLightMode != null ? dynamicLightMode : EngineConfig.DynamicLightMode.OFF;
    }

    @Override
    public void setSmoothLighting(boolean smoothLighting) {
        this.smoothLighting = smoothLighting;
    }

    @Override
    public boolean isGpuDrivenTerrainActive() {
        return initialized
                && effectiveCullingMode != GpuCullingPolicy.EffectiveMode.CPU
                && gpuCullPipeline.isReady()
                && gpuSectionTable.isGlInitialized();
    }

    @Override
    public void configureTerrainCulling(GpuCullingPolicy.Resolution resolution, boolean supportsIndirectParameters) {
        this.supportsIndirectParameters = supportsIndirectParameters;
        GpuCullingPolicy.EffectiveMode desired = resolution != null
                ? resolution.effectiveMode()
                : GpuCullingPolicy.EffectiveMode.CPU;
        if (!computeSupported || desired == GpuCullingPolicy.EffectiveMode.CPU) {
            this.effectiveCullingMode = GpuCullingPolicy.EffectiveMode.CPU;
            if (initialized) {
                syncManager.waitForAllSlots();
                regionStorage.detachAllFromGpuSectionTable();
                gpuSectionTable.destroy();
                gpuCullPipeline.destroy();
                hiZPyramid.destroy();
            } else {
                hiZPyramid.invalidate();
            }
            return;
        }
        if (initialized) {
            if (!gpuCullPipeline.initialize(supportsIndirectParameters, regionStorage.computeActiveSectionCount())
                    || !gpuSectionTable.initializeGl()) {
                this.effectiveCullingMode = GpuCullingPolicy.EffectiveMode.CPU;
                regionStorage.detachAllFromGpuSectionTable();
                gpuSectionTable.destroy();
                gpuCullPipeline.destroy();
                hiZPyramid.destroy();
                return;
            }
            regionStorage.syncAllToGpuSectionTable(gpuSectionTable);
            if (desired == GpuCullingPolicy.EffectiveMode.GPU_HIZ) {
                if (!hiZPyramid.initialize()) {
                    desired = GpuCullingPolicy.EffectiveMode.GPU_COMPUTE;
                }
            } else if (hiZPyramid.isReady()) {
                syncManager.waitForAllSlots();
                hiZPyramid.destroy();
            }
        }
        if (desired != this.effectiveCullingMode) {
            hiZPyramid.invalidate();
        }
        this.effectiveCullingMode = desired;
    }

    @Override
    public void setCullingParameters(float maxDistSq, float fogEndSq, boolean circularEnabled, boolean fogCullEnabled) {
        this.cullMaxDistSq = maxDistSq;
        this.cullFogEndSq = fogEndSq;
        this.cullCircularEnabled = circularEnabled;
        this.cullFogEnabled = fogCullEnabled;
    }

    @Override
    public void setHeavyOpLimits(int maxRegionCreatesPerFrame, int maxVboGrowsPerFrame) {
        regionStorage.setHeavyOpLimits(maxRegionCreatesPerFrame, maxVboGrowsPerFrame);
    }

    @Override
    public void setRealCamera(CameraState realCamera) {
        this.realCamera = realCamera;
    }

    @Override
    public void setMainFramebuffer(int fboId, int fbWidth, int fbHeight) {
        this.mainFboId = fboId;
        this.mainFbWidth = fbWidth;
        this.mainFbHeight = fbHeight;
    }

    @Override
    public void captureHiZDepth(int sourceFboId, int fbWidth, int fbHeight, CameraState camera) {
        if (initialized && effectiveCullingMode == GpuCullingPolicy.EffectiveMode.GPU_HIZ && hiZPyramid.isReady()) {
            hiZPyramid.captureAndBuild(sourceFboId, fbWidth, fbHeight, camera, mvpMatrix);
        }
    }

    @Override
    public void invalidateHiZ() {
        hiZPyramid.invalidate();
    }

    @Override
    public GpuCullingPolicy.EffectiveMode getEffectiveTerrainCullingMode() {
        return effectiveCullingMode;
    }

    public void setDynamicLightMode(EngineConfig.DynamicLightMode mode) {
        this.dynamicLightMode = mode != null ? mode : EngineConfig.DynamicLightMode.OFF;
    }

    @Override
    public String getName() {
        return useDsa ? "GL 4.3+ MDI (DSA)" : "GL 4.3+ MDI";
    }

    @Override
    public int getVisibleSectionCount() {
        return regionStorage.getVisibleSectionCount();
    }

    @Override
    public int getActiveSectionCount() {
        return regionStorage.computeActiveSectionCount();
    }

    @Override
    public long getUsedVramBytes() {
        return regionStorage.computeUsedVramBytes();
    }

    @Override
    public long getVramMutationVersion() {
        return regionStorage.getVramMutationVersion();
    }

    @Override
    public void setVramBudgetMb(int vramBudgetMb) {
        this.vramBudgetMb = vramBudgetMb;
        regionStorage.setVramBudgetMb(vramBudgetMb);
        applyRingBufferCapsForVram(vramBudgetMb);
    }

    private void applyRingBufferCapsForVram(int budgetMb) {
        if (budgetMb <= HardwareAutoConfigurator.VRAM_CONSERVATIVE_MB) {
            ringBuffer.setMaxCommandsCap(262_144);
            translucentRingBuffer.setMaxIndicesCap(4_194_304);
        } else if (budgetMb <= HardwareAutoConfigurator.VRAM_BALANCED_MB) {
            ringBuffer.setMaxCommandsCap(524_288);
            translucentRingBuffer.setMaxIndicesCap(8_388_608);
        } else {
            ringBuffer.setMaxCommandsCap(PersistentRingBuffer.MAX_COMMANDS_PER_FRAME);
            translucentRingBuffer.setMaxIndicesCap(TranslucentIndexRingBuffer.MAX_INDICES_PER_FRAME);
        }
    }

    private void ensureLightVolumeForMode(EngineConfig.DynamicLightMode mode) {
        if (!initialized) {
            return;
        }
        if (mode == EngineConfig.DynamicLightMode.OFF) {
            if (lightVolumeAvailable) {
                syncManager.waitForAllSlots();
                lightVolume.destroy();
                lightVolumeAvailable = false;
            }
            return;
        }
        if (computeSupported && !lightVolumeAvailable && !lightVolumeInitFailed) {
            try {
                lightVolume.initialize();
                lightVolumeAvailable = true;
            } catch (Throwable t) {
                AureumMod.LOGGER.warn("GPU dynamic light volume initialization failed; falling back to analytical lights.", t);
                lightVolume.destroy();
                lightVolumeAvailable = false;
                lightVolumeInitFailed = true;
            }
        }
    }

    @Override
    public void recordStaleSectionDiscarded() {
        staleSectionsDiscarded++;
    }

    @Override
    public void initialize() {
        if (initialized) {
            return;
        }
        try {
            int stagingSlotBytes = vramBudgetMb <= HardwareAutoConfigurator.VRAM_CONSERVATIVE_MB
                    ? 4 * 1024 * 1024
                    : StagingUploadBuffer.DEFAULT_SLOT_BYTES;
            applyRingBufferCapsForVram(vramBudgetMb);
            sharedIbo.initialize(65536);
            ringBuffer.initialize();
            translucentRingBuffer.initialize();
            stagingBuffer.initialize(useDsa, stagingSlotBytes);
            lightUbo.initialize();
            lightVolumeAvailable = false;
            lightVolumeInitFailed = false;
            if (computeSupported && dynamicLightMode != EngineConfig.DynamicLightMode.OFF) {
                try {
                    lightVolume.initialize();
                    lightVolumeAvailable = true;
                } catch (Throwable t) {
                    AureumMod.LOGGER.warn("GPU dynamic light volume initialization failed; falling back to analytical lights.", t);
                    lightVolume.destroy();
                    lightVolumeAvailable = false;
                    lightVolumeInitFailed = true;
                }
            }
            shader.initialize(dynamicLightMode, lightVolumeAvailable);
            if (computeSupported && effectiveCullingMode != GpuCullingPolicy.EffectiveMode.CPU) {
                if (!gpuCullPipeline.initialize(supportsIndirectParameters, 16384)
                        || !gpuSectionTable.initializeGl()) {
                    gpuSectionTable.destroy();
                    gpuCullPipeline.destroy();
                    effectiveCullingMode = GpuCullingPolicy.EffectiveMode.CPU;
                } else if (effectiveCullingMode == GpuCullingPolicy.EffectiveMode.GPU_HIZ && !hiZPyramid.initialize()) {
                    effectiveCullingMode = GpuCullingPolicy.EffectiveMode.GPU_COMPUTE;
                }
            }
            GL30.glBindVertexArray(0);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
            GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, 0);
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
            initialized = true;
        } catch (Throwable t) {
            destroyInternal();
            throw t;
        }
    }

    @Override
    public long getVisibilityMask(int chunkX, int sectionY, int chunkZ) {
        return regionStorage.getVisibilityMask(chunkX, sectionY, chunkZ);
    }

    @Override
    public int[] getSectionAnimatedSpriteIds(int chunkX, int sectionY, int chunkZ) {
        return regionStorage.getSectionAnimatedSpriteIds(chunkX, sectionY, chunkZ);
    }

    @Override
    public void reloadShaders() {
        if (initialized) {
            ensureLightVolumeForMode(dynamicLightMode);
            try {
                shader.initialize(dynamicLightMode, lightVolumeAvailable);
            } catch (RuntimeException e) {
                AureumMod.LOGGER.error("Failed reloading chunk shaders; keeping previous compiled programs.", e);
            }
        }
    }

    @Override
    public void uploadDynamicLights(DynamicLightManager manager, int camBlockX, int camBlockY, int camBlockZ) {
        this.activeLightManager = manager;
        if (initialized) {
            lightUbo.upload(manager, camBlockX, camBlockY, camBlockZ);
        }
    }

    @Override
    public void updateDynamicLightVolume(
            WorldClient world,
            DynamicLightManager manager,
            int camBlockX, int camBlockY, int camBlockZ,
            EngineConfig.DynamicLightMode mode
    ) {
        EngineConfig.DynamicLightMode nextMode = mode != null ? mode : EngineConfig.DynamicLightMode.OFF;
        boolean modeChanged = nextMode != this.dynamicLightMode;
        this.dynamicLightMode = nextMode;
        if (!initialized) {
            return;
        }
        boolean wasAvailable = lightVolumeAvailable;
        ensureLightVolumeForMode(this.dynamicLightMode);
        if (modeChanged || wasAvailable != lightVolumeAvailable) {
            try {
                shader.initialize(this.dynamicLightMode, lightVolumeAvailable);
            } catch (RuntimeException e) {
                AureumMod.LOGGER.error("Failed updating chunk shaders after dynamic light mode change.", e);
            }
        }
        if (lightVolumeAvailable) {
            lightVolume.updateAndPropagate(world, manager, lightUbo, camBlockX, camBlockY, camBlockZ, this.dynamicLightMode);
        }
    }

    @Override
    public void markDynamicLightBlockDirty(WorldClient world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        if (initialized && lightVolumeAvailable && dynamicLightMode != EngineConfig.DynamicLightMode.OFF) {
            lightVolume.getOpacityGrid().markBlockRangeDirty(world, minX, minY, minZ, maxX, maxY, maxZ);
        }
    }

    @Override
    public void markDynamicLightChunkLoaded(WorldClient world, int chunkX, int chunkZ) {
        if (initialized && lightVolumeAvailable && dynamicLightMode != EngineConfig.DynamicLightMode.OFF) {
            lightVolume.getOpacityGrid().markChunkLoaded(world, chunkX, chunkZ);
        }
    }

    @Override
    public OpacityVolumeGrid getOpacityVolumeGrid() {
        return lightVolumeAvailable ? lightVolume.getOpacityGrid() : null;
    }

    @Override
    public int sampleDynamicLightLightmapCoord(double x, double y, double z, boolean smoothLight) {
        if (!initialized || !lightVolumeAvailable || dynamicLightMode == EngineConfig.DynamicLightMode.OFF) {
            return 0;
        }
        return lightVolume.sampleReadbackLightmapCoord(x, y, z, smoothLight);
    }

    @Override
    public void bindDynamicLightVolume() {
        if (initialized && lightVolumeAvailable) {
            lightVolume.bindTexturesForSampling();
        }
    }

    @Override
    public void unbindDynamicLightVolume() {
        if (initialized && lightVolumeAvailable) {
            lightVolume.unbindTexturesForSampling();
        }
    }

    @Override
    public boolean bindDynamicLightsUbo() {
        if (!initialized || activeLightManager == null || activeLightManager.getActiveCount() <= 0 || lightUbo.getBufferId() == 0) {
            return false;
        }
        GL30.glBindBufferRange(
                GL31.GL_UNIFORM_BUFFER,
                UniformLightBuffer.UBO_BINDING,
                lightUbo.getBufferId(),
                lightUbo.getCurrentSlotByteOffset(),
                UniformLightBuffer.UBO_BYTES
        );
        return true;
    }

    @Override
    public void unbindDynamicLightsUbo() {
        GL30.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, UniformLightBuffer.UBO_BINDING, 0);
    }

    @Override
    public void beginVisibleCollection() {
        regionStorage.beginVisibleCollection();
    }

    @Override
    public int[] acceptVisibleSection(int chunkX, int sectionY, int chunkZ, int facingMask) {
        return regionStorage.acceptVisibleSection(chunkX, sectionY, chunkZ, facingMask, syncManager.getFrameNumber());
    }

    @Override
    public void finishVisibleCollection(CameraState camera) {
        regionStorage.finishVisibleCollection(camera, !isGpuDrivenTerrainActive());
    }

    @Override
    public void collectGpuDrivenVisibleRegions(
            FrustumCuller frustum,
            CameraState realCamera,
            CameraState originCamera,
            int renderDist,
            boolean circularEnabled,
            float effectiveFogEnd
    ) {
        this.realCamera = realCamera;
        regionStorage.collectGpuDrivenVisibleRegions(
                frustum, realCamera, originCamera, renderDist, circularEnabled, effectiveFogEnd, syncManager.getFrameNumber());
    }

    @Override
    public void setFrameMvp(float[] mvp) {
        System.arraycopy(mvp, 0, this.mvpMatrix, 0, 16);
        frameFrustum.setFromMatrix(this.mvpMatrix);
    }

    @Override
    public void setFogState(int fogMode, float fogR, float fogG, float fogB, float fogStart, float fogEnd, float fogDensity) {
        this.fogMode = fogMode;
        this.fogR = fogR;
        this.fogG = fogG;
        this.fogB = fogB;
        this.fogStart = fogStart;
        this.fogEnd = fogEnd;
        this.fogDensity = fogDensity;
    }

    @Override
    public void setCustomFogEnabled(boolean enabled) {
        shader.setCustomFogEnabled(enabled);
    }

    @Override
    public void setSkyFogState(
            boolean enabled,
            float skyR, float skyG, float skyB,
            float skyPlaneInvDist,
            float sunriseR, float sunriseG, float sunriseB, float sunriseA,
            float sunDirX, float sunDirY, float sunDirZ
    ) {
        shader.setSkyFogState(
                enabled,
                skyR, skyG, skyB,
                skyPlaneInvDist,
                sunriseR, sunriseG, sunriseB, sunriseA,
                sunDirX, sunDirY, sunDirZ
        );
    }

    @Override
    public void setCelestialFogState(
            float celestialAlpha,
            float moonUMin, float moonVMin, float moonUMax, float moonVMax
    ) {
        shader.setCelestialFogState(celestialAlpha, moonUMin, moonVMin, moonUMax, moonVMax);
    }

    @Override
    public boolean canAcceptUpload(long vertexBytes) {
        if (!initialized) {
            return false;
        }
        if (!regionStorage.canAcceptMoreHeavyOps()) {
            return false;
        }
        return stagingBuffer.canFitInStaging(vertexBytes);
    }

    private GpuSectionTable activeGpuSectionTable() {
        return gpuSectionTable.isGlInitialized() ? gpuSectionTable : null;
    }

    @Override
    public void uploadSection(int chunkX, int sectionY, int chunkZ, SectionMeshData mesh) {
        if (!initialized) {
            return;
        }
        regionStorage.uploadSection(
                chunkX, sectionY, chunkZ, mesh, sharedIbo, stagingBuffer,
                ringBuffer.getMetaBufferId(), translucentRingBuffer.getIboId(),
                syncManager.getDeferFrameId(), useDsa, activeGpuSectionTable()
        );
    }

    @Override
    public void removeSection(int chunkX, int sectionY, int chunkZ) {
        if (!initialized) {
            return;
        }
        regionStorage.removeSection(chunkX, sectionY, chunkZ, syncManager.getDeferFrameId(), activeGpuSectionTable());
    }

    @Override
    public void enforceVramBudget(CameraState camera, LongArrayList evictedSectionKeys) {
        if (!initialized) {
            return;
        }
        regionStorage.enforceVramBudget(camera, syncManager.getFrameNumber(), evictedSectionKeys, activeGpuSectionTable());
    }

    @Override
    public void prepareFrame(CameraState camera) {
        if (!initialized) {
            return;
        }
        if (syncManager.isFrameOpen()) {
            finishFrame();
        }
        if (!syncManager.waitForCurrentSlot()) {
            return;
        }
        boolean needRingGrow = commandBuilder.consumeCommandOverflow() && ringBuffer.canGrow();
        boolean needGpuCullGrow = gpuCullPipeline.isReady() && gpuCullPipeline.needsGrowth();
        int neededTranslucent = commandBuilder.consumeTranslucentOverflowNeededIndices();
        boolean needTranslucentGrow = neededTranslucent > 0 && translucentRingBuffer.canGrow();
        if ((needRingGrow || needGpuCullGrow || needTranslucentGrow) && syncManager.waitForAllSlots()) {
            if (needRingGrow) {
                ringBuffer.grow(ringBuffer.getMaxCommandsPerFrame() * 2);
                regionStorage.rebindAllMetaBuffers(ringBuffer.getMetaBufferId());
            }
            if (needGpuCullGrow) {
                gpuCullPipeline.growBuffersIfNeeded();
            }
            if (needTranslucentGrow) {
                translucentRingBuffer.grow(Math.max(translucentRingBuffer.getMaxIndicesPerFrame() * 2, neededTranslucent));
                regionStorage.rebindAllTranslucentIbos(translucentRingBuffer.getIboId());
            }
        }

        frameOnMainFboResolved = false;
        frameOnMainFbo = false;
        syncManager.beginFrame();
        commandBuilder.beginFrame();
        regionStorage.beginFrame();
        if (effectiveCullingMode == GpuCullingPolicy.EffectiveMode.GPU_HIZ) {
            hiZPyramid.validateCameraContinuity(camera);
        }
        int slot = syncManager.getCurrentFrameSlot();
        ringBuffer.beginFrame(slot);
        translucentRingBuffer.beginFrame(slot);
        stagingBuffer.beginFrame(slot);
        lightUbo.beginFrame(slot);
        if (gpuCullPipeline.isReady()) {
            gpuCullPipeline.beginFrame(slot);
        }
        long completedFrame = syncManager.getCompletedFrameId();
        regionStorage.flushDeferredFrees(completedFrame);
        if (gpuSectionTable.isGlInitialized()) {
            gpuSectionTable.flushDeferredFrees(completedFrame);
        }
    }

    @Override
    public boolean isFrameOpen() {
        return initialized && syncManager.isFrameOpen();
    }

    @Override
    public long getVramCapacityBytes() {
        return regionStorage.computeCapacityVramBytes();
    }

    @Override
    public long getVramBudgetBytes() {
        return regionStorage.getVramBudgetBytes();
    }

    @Override
    public boolean hasVisiblePass(RenderPassType pass) {
        return initialized
                && syncManager.isFrameOpen()
                && !regionStorage.getVisibleRegions().isEmpty()
                && (regionStorage.getFrameVisiblePassMask() & (1 << pass.ordinal())) != 0;
    }

    @Override
    public void renderPass(RenderPassType pass, CameraState camera) {
        List<RenderRegion> visibleRegions = regionStorage.getVisibleRegions();
        if (!initialized || !syncManager.isFrameOpen() || visibleRegions.isEmpty()
                || (regionStorage.getFrameVisiblePassMask() & (1 << pass.ordinal())) == 0) {
            return;
        }

        List<IRenderExtension> extensions = SpiRegistry.getRenderExtensions();
        for (int i = 0, n = extensions.size(); i < n; i++) {
            try {
                extensions.get(i).onPreRenderPass(pass, camera);
            } catch (Throwable t) {
                AureumMod.LOGGER.warn("IRenderExtension.onPreRenderPass failed", t);
            }
        }

        float alphaCutoff = switch (pass) {
            case CUTOUT_MIPPED -> 0.5f;
            case CUTOUT -> 0.1f;
            default -> 0.0f;
        };

        int camBlockX = (int) Math.floor(camera.x());
        int camBlockY = (int) Math.floor(camera.y());
        int camBlockZ = (int) Math.floor(camera.z());
        float camFracX = (float) (camera.x() - camBlockX);
        float camFracY = (float) (camera.y() - camBlockY);
        float camFracZ = (float) (camera.z() - camBlockZ);

        CameraState rCam = realCamera != null ? realCamera : camera;
        int realCamBlockX = (int) Math.floor(rCam.x());
        int realCamBlockY = (int) Math.floor(rCam.y());
        int realCamBlockZ = (int) Math.floor(rCam.z());
        float realCamFracX = (float) (rCam.x() - realCamBlockX);
        float realCamFracY = (float) (rCam.y() - realCamBlockY);
        float realCamFracZ = (float) (rCam.z() - realCamBlockZ);

        long frameNumber = syncManager.getFrameNumber();
        for (int i = 0, n = visibleRegions.size(); i < n; i++) {
            visibleRegions.get(i).lastUsedFrame = frameNumber;
        }

        boolean hasLights = activeLightManager != null && activeLightManager.getActiveCount() > 0;
        OpacityVolumeGrid opGrid = lightVolume.getOpacityGrid();
        int gridRelOx = opGrid.getOriginX() - camBlockX;
        int gridRelOy = opGrid.getOriginY() - camBlockY;
        int gridRelOz = opGrid.getOriginZ() - camBlockZ;
        int smoothLight = smoothLighting ? 1 : 0;

        drawContext.set(
                pass, camera, rCam, visibleRegions, ringBuffer, translucentRingBuffer, sharedIbo,
                shader, activeLightManager, frameNumber, mvpMatrix,
                camBlockX, camBlockY, camBlockZ, camFracX, camFracY, camFracZ,
                realCamBlockX, realCamBlockY, realCamBlockZ, realCamFracX, realCamFracY, realCamFracZ,
                gridRelOx, gridRelOy, gridRelOz, smoothLight,
                alphaCutoff, fogMode, fogR, fogG, fogB, fogStart, fogEnd, fogDensity, hasLights
        );

        boolean gpuDriven = isGpuDrivenTerrainActive();
        if (gpuDriven && pass != RenderPassType.TRANSLUCENT) {
            gpuSectionTable.flushToGpu(syncManager.getDeferFrameId());
        }

        try (GLStateTracker.Scope ignored = GLStateTracker.pushMdiState()) {
            boolean boundLightTextures = false;
            boolean boundCelestialTextures = false;
            try {
                GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, ringBuffer.getCmdBufferId());
                if (hasLights && lightUbo.getBufferId() != 0) {
                    GL30.glBindBufferRange(
                            GL31.GL_UNIFORM_BUFFER,
                            UniformLightBuffer.UBO_BINDING,
                            lightUbo.getBufferId(),
                            lightUbo.getCurrentSlotByteOffset(),
                            UniformLightBuffer.UBO_BYTES
                    );
                    if (lightVolumeAvailable) {
                        lightVolume.bindTexturesForSampling();
                        boundLightTextures = true;
                    }
                }
                if (shader.shouldBindCelestialTextures()) {
                    CelestialTextureBinder.bind();
                    boundCelestialTextures = true;
                }

                if (pass == RenderPassType.TRANSLUCENT) {
                    commandBuilder.renderReversePass(
                            drawContext,
                            gpuDriven,
                            frameFrustum,
                            cullMaxDistSq,
                            cullFogEndSq,
                            cullCircularEnabled,
                            cullFogEnabled
                    );
                } else if (gpuDriven) {
                    if (!frameOnMainFboResolved || pass == RenderPassType.SOLID) {
                        frameOnMainFbo = mainFboId >= 0
                                && GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING) == mainFboId;
                        frameOnMainFboResolved = true;
                    }
                    boolean onMainFbo = frameOnMainFbo;
                    GpuCullingPolicy.EffectiveMode drawMode = (effectiveCullingMode == GpuCullingPolicy.EffectiveMode.GPU_HIZ && !onMainFbo)
                            ? GpuCullingPolicy.EffectiveMode.GPU_COMPUTE
                            : effectiveCullingMode;
                    boolean allowTwoPhase = pass == RenderPassType.SOLID && onMainFbo;
                    boolean dispatched = commandBuilder.renderForwardPassGpuDriven(
                            drawContext,
                            gpuSectionTable,
                            gpuCullPipeline,
                            hiZPyramid,
                            drawMode,
                            cullMaxDistSq,
                            cullFogEndSq,
                            cullCircularEnabled,
                            cullFogEnabled,
                            allowTwoPhase,
                            onMainFbo ? mainFboId : -1,
                            mainFbWidth,
                            mainFbHeight
                    );
                    if (!dispatched) {
                        commandBuilder.renderForwardPass(
                                drawContext,
                                true,
                                frameFrustum,
                                cullMaxDistSq,
                                cullFogEndSq,
                                cullCircularEnabled,
                                cullFogEnabled
                        );
                    }
                } else {
                    commandBuilder.renderForwardPass(
                            drawContext,
                            false,
                            null,
                            Float.POSITIVE_INFINITY,
                            Float.POSITIVE_INFINITY,
                            false,
                            false
                    );
                }

                if (DEBUG_GL) {
                    int err = GL11.glGetError();
                    if (err != GL11.GL_NO_ERROR) {
                        AureumMod.LOGGER.error("GL error 0x{} after pass {}", Integer.toHexString(err), pass);
                    }
                }
            } finally {
                if (boundCelestialTextures) {
                    CelestialTextureBinder.unbind();
                }
                if (boundLightTextures) {
                    lightVolume.unbindTexturesForSampling();
                }
            }
        }

        for (int i = 0, n = extensions.size(); i < n; i++) {
            try {
                extensions.get(i).onPostRenderPass(pass, camera);
            } catch (Throwable t) {
                AureumMod.LOGGER.warn("IRenderExtension.onPostRenderPass failed", t);
            }
        }
    }

    @Override
    public void finishFrame() {
        if (initialized) {
            syncManager.finishFrame();
        }
    }

    @Override
    public BackendStats getDebugStats() {
        return new BackendStats(
                regionStorage.computeActiveSectionCount(),
                regionStorage.getActiveRegionCount(),
                regionStorage.getVisibleSectionCount(),
                commandBuilder.getLastFrameDrawCalls(),
                regionStorage.computeUsedVramBytes(),
                commandBuilder.getDroppedCommandsTotal(),
                regionStorage.getFailedAllocationsTotal(),
                staleSectionsDiscarded
        );
    }

    @Override
    public void destroy() {
        destroyInternal();
    }

    private void destroyInternal() {
        syncManager.waitForAllSlots();
        syncManager.destroy();
        regionStorage.destroy();
        gpuSectionTable.destroy();
        gpuCullPipeline.destroy();
        hiZPyramid.destroy();
        stagingBuffer.destroy();
        translucentRingBuffer.destroy();
        ringBuffer.destroy();
        lightVolume.destroy();
        lightVolumeAvailable = false;
        lightVolumeInitFailed = false;
        lightUbo.destroy();
        sharedIbo.destroy();
        shader.destroy();
        initialized = false;
    }
}
