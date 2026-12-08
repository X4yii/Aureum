package com.aureum.engine.backend;

import com.aureum.core.memory.OffHeapArenaManager;
import com.aureum.engine.backend.gl45.gpudriven.GpuCullMath;
import com.aureum.engine.culling.SectionVisibility;
import com.aureum.engine.meshing.FacingBucket;

public interface ChunkRenderBackend extends ChunkGeometryBackend, DynamicLightBackend, AtmosphereUniformSink {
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
        public final int aabbMinPacked;
        public final int aabbMaxPacked;

        public PassMeshData(
                OffHeapArenaManager.Buffer vertexBuffer,
                int[] bucketVertexOffsets,
                int[] bucketVertexCounts,
                int totalVertices,
                float[] quadCentroids
        ) {
            this(
                    vertexBuffer,
                    bucketVertexOffsets,
                    bucketVertexCounts,
                    totalVertices,
                    quadCentroids,
                    GpuCullMath.DEFAULT_AABB_MIN_PACKED,
                    GpuCullMath.DEFAULT_AABB_MAX_PACKED
            );
        }

        public PassMeshData(
                OffHeapArenaManager.Buffer vertexBuffer,
                int[] bucketVertexOffsets,
                int[] bucketVertexCounts,
                int totalVertices,
                float[] quadCentroids,
                int aabbMinPacked,
                int aabbMaxPacked
        ) {
            this.vertexBuffer = vertexBuffer;
            this.bucketVertexOffsets = bucketVertexOffsets;
            this.bucketVertexCounts = bucketVertexCounts;
            this.totalVertices = totalVertices;
            this.quadCentroids = quadCentroids;
            this.aabbMinPacked = aabbMinPacked;
            this.aabbMaxPacked = aabbMaxPacked;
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
