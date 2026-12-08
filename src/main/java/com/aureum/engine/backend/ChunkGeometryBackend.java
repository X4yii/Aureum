package com.aureum.engine.backend;

import com.aureum.config.GpuCullingPolicy;
import com.aureum.engine.culling.FrustumCuller;
import it.unimi.dsi.fastutil.longs.LongArrayList;

public interface ChunkGeometryBackend {
    String getName();

    void initialize();

    void setVramBudgetMb(int vramBudgetMb);

    void recordStaleSectionDiscarded();

    long getVisibilityMask(int chunkX, int sectionY, int chunkZ);

    int[] getSectionAnimatedSpriteIds(int chunkX, int sectionY, int chunkZ);

    void reloadShaders();

    void beginVisibleCollection();

    int[] acceptVisibleSection(int chunkX, int sectionY, int chunkZ, int facingMask);

    void finishVisibleCollection(CameraState camera);

    boolean isGpuDrivenTerrainActive();

    void collectGpuDrivenVisibleRegions(
            FrustumCuller frustum,
            CameraState realCamera,
            CameraState originCamera,
            int renderDist,
            boolean circularEnabled,
            float effectiveFogEnd
    );

    void setFrameMvp(float[] mvp);

    void setRealCamera(CameraState realCamera);

    void setMainFramebuffer(int fboId, int fbWidth, int fbHeight);

    void setSmoothLighting(boolean smoothLighting);

    void configureTerrainCulling(GpuCullingPolicy.Resolution resolution, boolean supportsIndirectParameters);

    void setCullingParameters(float maxDistSq, float fogEndSq, boolean circularEnabled, boolean fogCullEnabled);

    void setHeavyOpLimits(int maxRegionCreatesPerFrame, int maxVboGrowsPerFrame);

    void captureHiZDepth(int sourceFboId, int fbWidth, int fbHeight, CameraState camera);

    void invalidateHiZ();

    GpuCullingPolicy.EffectiveMode getEffectiveTerrainCullingMode();

    boolean hasVisiblePass(RenderPassType pass);

    int getVisibleSectionCount();

    void enforceVramBudget(CameraState camera, LongArrayList evictedSectionKeys);

    void uploadSection(int chunkX, int sectionY, int chunkZ, ChunkRenderBackend.SectionMeshData mesh);

    boolean canAcceptUpload(long vertexBytes);

    void removeSection(int chunkX, int sectionY, int chunkZ);

    void prepareFrame(CameraState camera);

    boolean isFrameOpen();

    long getVramCapacityBytes();

    long getVramBudgetBytes();

    long getVramMutationVersion();

    int getActiveSectionCount();

    long getUsedVramBytes();

    void renderPass(RenderPassType pass, CameraState camera);

    void finishFrame();

    ChunkRenderBackend.BackendStats getDebugStats();

    void destroy();
}
