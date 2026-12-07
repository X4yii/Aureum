package com.aureum.engine.backend.gl45;

import com.aureum.AureumMod;
import com.aureum.api.IRenderExtension;
import com.aureum.api.spi.SpiRegistry;
import com.aureum.config.EngineConfig;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.engine.backend.GLStateTracker;
import com.aureum.engine.backend.RenderPassType;
import com.aureum.engine.pipeline.FogStateController;
import com.aureum.features.dynamiclights.DynamicLightManager;
import com.aureum.features.dynamiclights.GpuLightVolume;
import com.aureum.features.dynamiclights.OpacityVolumeGrid;
import com.aureum.features.dynamiclights.UniformLightBuffer;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.client.Minecraft;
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

    private DynamicLightManager activeLightManager;
    private final float[] mvpMatrix = new float[16];
    private int fogMode = 0;
    private float fogR = 0.7f, fogG = 0.8f, fogB = 1.0f, fogStart = 0.0f, fogEnd = 0.0f, fogDensity = 0.0f;
    private int staleSectionsDiscarded = 0;
    private boolean initialized = false;
    private boolean lightVolumeAvailable = false;
    private int vramBudgetMb = 1536;

    public GL45MDIBackend() {
        this(false);
    }

    public GL45MDIBackend(boolean useDsa) {
        this.useDsa = useDsa;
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
    public void setVramBudgetMb(int vramBudgetMb) {
        this.vramBudgetMb = vramBudgetMb;
        regionStorage.setVramBudgetMb(vramBudgetMb);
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
            int stagingSlotBytes = vramBudgetMb <= 512 ? 4 * 1024 * 1024 : StagingUploadBuffer.DEFAULT_SLOT_BYTES;
            sharedIbo.initialize(65536);
            ringBuffer.initialize();
            translucentRingBuffer.initialize();
            stagingBuffer.initialize(useDsa, stagingSlotBytes);
            lightUbo.initialize();
            com.aureum.config.HardwareDetector.HardwareReport hw = AureumMod.getHardwareReport();
            lightVolumeAvailable = hw == null || hw.supportsComputeShader();
            if (lightVolumeAvailable) {
                lightVolume.initialize();
            }
            shader.initialize(AureumMod.getConfig().dynamicLightMode, lightVolumeAvailable);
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
            EngineConfig.DynamicLightMode mode = AureumMod.getConfig().dynamicLightMode;
            if (mode == EngineConfig.DynamicLightMode.OFF && lightVolumeAvailable) {
                lightVolume.invalidate();
            }
            try {
                shader.initialize(mode, lightVolumeAvailable);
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
        if (initialized && lightVolumeAvailable) {
            lightVolume.updateAndPropagate(world, manager, lightUbo, camBlockX, camBlockY, camBlockZ, mode);
        }
    }

    @Override
    public void markDynamicLightBlockDirty(WorldClient world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        if (initialized && lightVolumeAvailable && AureumMod.getConfig().dynamicLightMode != EngineConfig.DynamicLightMode.OFF) {
            lightVolume.getOpacityGrid().markBlockRangeDirty(world, minX, minY, minZ, maxX, maxY, maxZ);
        }
    }

    @Override
    public void markDynamicLightChunkLoaded(WorldClient world, int chunkX, int chunkZ) {
        if (initialized && lightVolumeAvailable && AureumMod.getConfig().dynamicLightMode != EngineConfig.DynamicLightMode.OFF) {
            lightVolume.getOpacityGrid().markChunkLoaded(world, chunkX, chunkZ);
        }
    }

    @Override
    public OpacityVolumeGrid getOpacityVolumeGrid() {
        return lightVolumeAvailable ? lightVolume.getOpacityGrid() : null;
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
        regionStorage.finishVisibleCollection(camera);
    }

    @Override
    public void setFrameMvp(float[] mvp) {
        System.arraycopy(mvp, 0, this.mvpMatrix, 0, 16);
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
    public void uploadSection(int chunkX, int sectionY, int chunkZ, SectionMeshData mesh) {
        if (!initialized) {
            return;
        }
        regionStorage.uploadSection(
                chunkX, sectionY, chunkZ, mesh, sharedIbo, stagingBuffer,
                ringBuffer.getMetaBufferId(), translucentRingBuffer.getIboId(),
                syncManager.getDeferFrameId(), useDsa
        );
    }

    @Override
    public void removeSection(int chunkX, int sectionY, int chunkZ) {
        if (!initialized) {
            return;
        }
        regionStorage.removeSection(chunkX, sectionY, chunkZ, syncManager.getDeferFrameId());
    }

    @Override
    public void enforceVramBudget(CameraState camera, LongArrayList evictedSectionKeys) {
        if (!initialized) {
            return;
        }
        regionStorage.enforceVramBudget(camera, syncManager.getFrameNumber(), evictedSectionKeys);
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
        if (commandBuilder.consumeCommandOverflow() && ringBuffer.canGrow()) {
            if (syncManager.waitForAllSlots()) {
                ringBuffer.grow(ringBuffer.getMaxCommandsPerFrame() * 2);
                regionStorage.rebindAllMetaBuffers(ringBuffer.getMetaBufferId());
            }
        }
        int neededTranslucent = commandBuilder.consumeTranslucentOverflowNeededIndices();
        if (neededTranslucent > 0 && translucentRingBuffer.canGrow()) {
            if (syncManager.waitForAllSlots()) {
                translucentRingBuffer.grow(Math.max(translucentRingBuffer.getMaxIndicesPerFrame() * 2, neededTranslucent));
                regionStorage.rebindAllTranslucentIbos(translucentRingBuffer.getIboId());
            }
        }

        syncManager.beginFrame();
        commandBuilder.beginFrame();
        int slot = syncManager.getCurrentFrameSlot();
        ringBuffer.beginFrame(slot);
        translucentRingBuffer.beginFrame(slot);
        stagingBuffer.beginFrame(slot);
        lightUbo.beginFrame(slot);
        regionStorage.flushDeferredFrees(syncManager.getCompletedFrameId());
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

        long frameNumber = syncManager.getFrameNumber();
        for (int i = 0, n = visibleRegions.size(); i < n; i++) {
            visibleRegions.get(i).lastUsedFrame = frameNumber;
        }

        boolean hasLights = activeLightManager != null && activeLightManager.getActiveCount() > 0;
        OpacityVolumeGrid opGrid = lightVolume.getOpacityGrid();
        int gridRelOx = opGrid.getOriginX() - camBlockX;
        int gridRelOy = opGrid.getOriginY() - camBlockY;
        int gridRelOz = opGrid.getOriginZ() - camBlockZ;
        int smoothLight = Minecraft.getMinecraft().gameSettings.ambientOcclusion != 0 ? 1 : 0;

        drawContext.set(
                pass, camera, visibleRegions, ringBuffer, translucentRingBuffer, sharedIbo,
                shader, activeLightManager, frameNumber, mvpMatrix,
                camBlockX, camBlockY, camBlockZ, camFracX, camFracY, camFracZ,
                gridRelOx, gridRelOy, gridRelOz, smoothLight,
                alphaCutoff, fogMode, fogR, fogG, fogB, fogStart, fogEnd, fogDensity, hasLights
        );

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
                    FogStateController.bindCelestialTextures();
                    boundCelestialTextures = true;
                }

                if (pass == RenderPassType.TRANSLUCENT) {
                    commandBuilder.renderReversePass(drawContext);
                } else {
                    commandBuilder.renderForwardPass(drawContext);
                }

                if (DEBUG_GL) {
                    int err = GL11.glGetError();
                    if (err != GL11.GL_NO_ERROR) {
                        AureumMod.LOGGER.error("GL error 0x{} after pass {}", Integer.toHexString(err), pass);
                    }
                }
            } finally {
                if (boundCelestialTextures) {
                    FogStateController.unbindCelestialTextures();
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
        stagingBuffer.destroy();
        translucentRingBuffer.destroy();
        ringBuffer.destroy();
        lightVolume.destroy();
        lightUbo.destroy();
        sharedIbo.destroy();
        shader.destroy();
        initialized = false;
    }
}
