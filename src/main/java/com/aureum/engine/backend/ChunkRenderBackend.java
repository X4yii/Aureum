package com.aureum.engine.backend;

import com.aureum.config.EngineConfig;
import com.aureum.core.memory.OffHeapArenaManager;
import com.aureum.engine.culling.SectionVisibility;
import com.aureum.engine.meshing.FacingBucket;
import com.aureum.features.dynamiclights.DynamicLightManager;
import com.aureum.features.dynamiclights.OpacityVolumeGrid;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.client.multiplayer.WorldClient;

public interface ChunkRenderBackend {
    String getName();

    void initialize();

    void setVramBudgetMb(int vramBudgetMb);

    void recordStaleSectionDiscarded();

    long getVisibilityMask(int chunkX, int sectionY, int chunkZ);

    default int[] getSectionAnimatedSpriteIds(int chunkX, int sectionY, int chunkZ) {
        return null;
    }

    void reloadShaders();

    void uploadDynamicLights(DynamicLightManager manager, int camBlockX, int camBlockY, int camBlockZ);

    default void updateDynamicLightVolume(
            WorldClient world,
            DynamicLightManager manager,
            int camBlockX, int camBlockY, int camBlockZ,
            EngineConfig.DynamicLightMode mode
    ) {
    }

    default void markDynamicLightBlockDirty(WorldClient world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
    }

    default void markDynamicLightChunkLoaded(WorldClient world, int chunkX, int chunkZ) {
    }

    default OpacityVolumeGrid getOpacityVolumeGrid() {
        return null;
    }

    default void bindDynamicLightVolume() {
    }

    default void unbindDynamicLightVolume() {
    }

    default boolean bindDynamicLightsUbo() {
        return false;
    }

    default void unbindDynamicLightsUbo() {
    }

    void beginVisibleCollection();

    int[] acceptVisibleSection(int chunkX, int sectionY, int chunkZ, int facingMask);

    void finishVisibleCollection(CameraState camera);

    void setFrameMvp(float[] mvp);

    void setFogState(int fogMode, float fogR, float fogG, float fogB, float fogStart, float fogEnd, float fogDensity);

    default void setCustomFogEnabled(boolean enabled) {
    }

    default void setSkyFogState(
            boolean enabled,
            float skyR, float skyG, float skyB,
            float skyPlaneInvDist,
            float sunriseR, float sunriseG, float sunriseB, float sunriseA,
            float sunDirX, float sunDirY, float sunDirZ
    ) {
    }

    default void setCelestialFogState(
            float celestialAlpha,
            float moonUMin, float moonVMin, float moonUMax, float moonVMax
    ) {
    }

    boolean hasVisiblePass(RenderPassType pass);

    int getVisibleSectionCount();

    void enforceVramBudget(CameraState camera, LongArrayList evictedSectionKeys);

    void uploadSection(int chunkX, int sectionY, int chunkZ, SectionMeshData mesh);

    void removeSection(int chunkX, int sectionY, int chunkZ);

    void prepareFrame(CameraState camera);

    default boolean isFrameOpen() {
        return true;
    }

    default long getVramCapacityBytes() {
        return 0L;
    }

    default long getVramBudgetBytes() {
        return Long.MAX_VALUE;
    }

    void renderPass(RenderPassType pass, CameraState camera);

    void finishFrame();

    BackendStats getDebugStats();

    void destroy();

    record BackendStats(
            int activeSections,
            int activeRegions,
            int visibleSections,
            int lastFrameDrawCalls,
            long usedVramBytes,
            int droppedCommands,
            int failedAllocations,
            int staleSectionsDiscarded
    ) {
        public static final BackendStats EMPTY = new BackendStats(0, 0, 0, 0, 0L, 0, 0, 0);
    }

    final class PassMeshData implements AutoCloseable {
        public final OffHeapArenaManager.Buffer vertexBuffer;
        public final int[] bucketVertexOffsets;
        public final int[] bucketVertexCounts;
        public final int totalVertices;
        public final float[] quadCentroids;

        public PassMeshData(
                OffHeapArenaManager.Buffer vertexBuffer,
                int[] bucketVertexOffsets,
                int[] bucketVertexCounts,
                int totalVertices,
                float[] quadCentroids
        ) {
            this.vertexBuffer = vertexBuffer;
            this.bucketVertexOffsets = bucketVertexOffsets;
            this.bucketVertexCounts = bucketVertexCounts;
            this.totalVertices = totalVertices;
            this.quadCentroids = quadCentroids;
        }

        public boolean isEmpty() {
            return totalVertices <= 0 || vertexBuffer == null;
        }

        @Override
        public void close() {
            if (vertexBuffer != null) {
                vertexBuffer.release();
            }
        }
    }

    final class SectionMeshData implements AutoCloseable {
        public final int chunkX;
        public final int sectionY;
        public final int chunkZ;
        public final PassMeshData[] passes;
        public final long visibilityMask;
        public final int version;
        public final int[] animatedSpriteIds;
        public final boolean empty;

        public SectionMeshData(int chunkX, int sectionY, int chunkZ, PassMeshData[] passes) {
            this(chunkX, sectionY, chunkZ, passes, SectionVisibility.ALL_VISIBLE, 0, null);
        }

        public SectionMeshData(int chunkX, int sectionY, int chunkZ, PassMeshData[] passes, long visibilityMask) {
            this(chunkX, sectionY, chunkZ, passes, visibilityMask, 0, null);
        }

        public SectionMeshData(int chunkX, int sectionY, int chunkZ, PassMeshData[] passes, long visibilityMask, int version) {
            this(chunkX, sectionY, chunkZ, passes, visibilityMask, version, null);
        }

        public SectionMeshData(
                int chunkX, int sectionY, int chunkZ,
                PassMeshData[] passes,
                long visibilityMask,
                int version,
                int[] animatedSpriteIds
        ) {
            this.chunkX = chunkX;
            this.sectionY = sectionY;
            this.chunkZ = chunkZ;
            this.passes = passes;
            this.visibilityMask = visibilityMask;
            this.version = version;
            this.animatedSpriteIds = animatedSpriteIds;
            boolean allEmpty = true;
            if (passes != null) {
                for (PassMeshData p : passes) {
                    if (p != null && !p.isEmpty()) {
                        allEmpty = false;
                        break;
                    }
                }
            }
            this.empty = allEmpty;
        }

        public static PassMeshData emptyPass() {
            return new PassMeshData(null, new int[FacingBucket.COUNT], new int[FacingBucket.COUNT], 0, null);
        }

        @Override
        public void close() {
            if (passes != null) {
                for (PassMeshData p : passes) {
                    if (p != null) {
                        p.close();
                    }
                }
            }
        }
    }
}
