package com.aureum.engine.backend.gl45;

import com.aureum.engine.EngineConstants;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.engine.backend.RenderPassType;
import com.aureum.engine.meshing.FacingBucket;
import com.aureum.engine.meshing.TranslucentIndexSorter;
import com.aureum.engine.meshing.VertexFormat20B;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL44;

public final class RenderRegion {
    public static final int REGION_SIZE_X = EngineConstants.REGION_SIZE_X;
    public static final int REGION_SIZE_Y = EngineConstants.REGION_SIZE_Y;
    public static final int REGION_SIZE_Z = EngineConstants.REGION_SIZE_Z;
    public static final int MAX_SECTIONS = REGION_SIZE_X * REGION_SIZE_Y * REGION_SIZE_Z;
    public static final int DEFAULT_CAPACITY_VERTICES = 32_768;

    public final int regionX;
    public final int regionY;
    public final int regionZ;

    private final SharedIndexBuffer sharedIbo;
    private final int vaoId;
    private int vboId;
    private final RegionVramAllocator allocator;
    private final Long2ObjectOpenHashMap<SectionSlot> sections = new Long2ObjectOpenHashMap<>(64);

    final SectionSlot[] visibleSlots = new SectionSlot[MAX_SECTIONS];
    final int[] visibleMasks = new int[MAX_SECTIONS];
    final float[] visibleDistSq = new float[MAX_SECTIONS];
    int visibleCount = 0;
    int visiblePassMask = 0;
    float sortDistSq = 0.0f;
    long lastUsedFrame = 0L;

    public RenderRegion(int regionX, int regionY, int regionZ, SharedIndexBuffer sharedIbo) {
        this.regionX = regionX;
        this.regionY = regionY;
        this.regionZ = regionZ;
        this.sharedIbo = sharedIbo;
        this.allocator = new RegionVramAllocator(DEFAULT_CAPACITY_VERTICES);

        this.vaoId = GL30.glGenVertexArrays();
        this.vboId = GL15.glGenBuffers();

        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId);
        GL44.glBufferStorage(
                GL15.GL_ARRAY_BUFFER,
                (long) DEFAULT_CAPACITY_VERTICES * VertexFormat20B.STRIDE,
                GL44.GL_DYNAMIC_STORAGE_BIT
        );
        configureVao(vboId);
    }

    private void configureVao(int targetVbo) {
        GL30.glBindVertexArray(vaoId);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, targetVbo);
        GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, sharedIbo.getIboId());

        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 3, GL11.GL_UNSIGNED_SHORT, false, VertexFormat20B.STRIDE, VertexFormat20B.OFFSET_POS);

        GL20.glEnableVertexAttribArray(1);
        GL20.glVertexAttribPointer(1, 2, GL11.GL_UNSIGNED_BYTE, true, VertexFormat20B.STRIDE, VertexFormat20B.OFFSET_LIGHT);

        GL20.glEnableVertexAttribArray(2);
        GL20.glVertexAttribPointer(2, 4, GL11.GL_UNSIGNED_BYTE, true, VertexFormat20B.STRIDE, VertexFormat20B.OFFSET_COLOR);

        GL20.glEnableVertexAttribArray(3);
        GL20.glVertexAttribPointer(3, 2, GL11.GL_UNSIGNED_SHORT, true, VertexFormat20B.STRIDE, VertexFormat20B.OFFSET_UV);

        GL20.glEnableVertexAttribArray(4);
        GL20.glVertexAttribPointer(4, 4, GL11.GL_BYTE, true, VertexFormat20B.STRIDE, VertexFormat20B.OFFSET_NORMAL_FLAGS);

        GL30.glBindVertexArray(0);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
    }

    private void growVbo(int minExtraVertices) {
        int oldCapacity = allocator.getCapacityVertices();
        int newCapacity = Math.max(oldCapacity * 2, oldCapacity + minExtraVertices);

        int newVbo = GL15.glGenBuffers();
        GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, newVbo);
        GL44.glBufferStorage(
                GL31.GL_COPY_WRITE_BUFFER,
                (long) newCapacity * VertexFormat20B.STRIDE,
                GL44.GL_DYNAMIC_STORAGE_BIT
        );
        GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, vboId);
        GL31.glCopyBufferSubData(
                GL31.GL_COPY_READ_BUFFER,
                GL31.GL_COPY_WRITE_BUFFER,
                0L,
                0L,
                (long) oldCapacity * VertexFormat20B.STRIDE
        );
        GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
        GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);

        int oldVbo = vboId;
        vboId = newVbo;
        configureVao(vboId);
        GL15.glDeleteBuffers(oldVbo);
        allocator.grow(newCapacity);
    }

    public static long packRegionKey(int chunkX, int sectionY, int chunkZ) {
        int rx = Math.floorDiv(chunkX, REGION_SIZE_X);
        int ry = Math.floorDiv(sectionY, REGION_SIZE_Y);
        int rz = Math.floorDiv(chunkZ, REGION_SIZE_Z);
        return packRegionKeyFromRegionCoords(rx, ry, rz);
    }

    public static long packRegionKeyFromRegionCoords(int regionX, int regionY, int regionZ) {
        return (((long) regionX & 0x3FFFFFFL) << 38)
                | (((long) regionZ & 0x3FFFFFFL) << 12)
                | ((long) regionY & 0xFFFL);
    }

    public boolean uploadSection(
            long sectionKey,
            ChunkRenderBackend.SectionMeshData mesh,
            StagingUploadBuffer staging,
            int frameSlot
    ) {
        int passCount = RenderPassType.values().length;
        RegionVramAllocator.Block[] passBlocks = new RegionVramAllocator.Block[passCount];
        int[][] bucketOffsets = new int[passCount][];
        int[][] bucketCounts = new int[passCount][];
        float[] translucentCentroids = null;

        for (int p = 0; p < passCount; p++) {
            ChunkRenderBackend.PassMeshData pm = mesh.passes != null ? mesh.passes[p] : null;
            if (pm == null || pm.isEmpty()) {
                continue;
            }
            RegionVramAllocator.Block blk = allocator.allocate(pm.totalVertices);
            if (blk == null) {
                growVbo(pm.totalVertices);
                blk = allocator.allocate(pm.totalVertices);
                if (blk == null) {
                    for (int r = 0; r < p; r++) {
                        allocator.free(passBlocks[r]);
                    }
                    return false;
                }
            }
            passBlocks[p] = blk;
            bucketOffsets[p] = pm.bucketVertexOffsets.clone();
            bucketCounts[p] = pm.bucketVertexCounts.clone();
            if (p == RenderPassType.TRANSLUCENT.ordinal()) {
                translucentCentroids = pm.quadCentroids;
            }

            long dstByteOffset = (long) blk.offset() * VertexFormat20B.STRIDE;
            long byteSize = (long) pm.totalVertices * VertexFormat20B.STRIDE;
            staging.uploadToVbo(vboId, dstByteOffset, pm.vertexBuffer.address(), byteSize);
        }

        // Remove previous section only after all new VRAM blocks are allocated and queued.
        removeSection(sectionKey, frameSlot);

        sections.put(sectionKey, new SectionSlot(
                mesh.chunkX, mesh.sectionY, mesh.chunkZ,
                passBlocks, bucketOffsets, bucketCounts,
                mesh.visibilityMask,
                translucentCentroids,
                mesh.animatedSpriteIds
        ));
        return true;
    }

    public void removeSection(long sectionKey, int frameSlot) {
        SectionSlot prev = sections.remove(sectionKey);
        if (prev != null) {
            for (RegionVramAllocator.Block blk : prev.passBlocks) {
                allocator.deferFree(blk, frameSlot);
            }
            prev.destroy();
        }
    }

    public void flushDeferredFrees(int frameSlot) {
        allocator.flushDeferred(frameSlot);
    }

    public void resetVisible() {
        visibleCount = 0;
        visiblePassMask = 0;
    }

    public boolean addVisibleSlot(SectionSlot slot, int facingMask, long frameNumber) {
        if (visibleCount >= MAX_SECTIONS) {
            return false;
        }
        this.lastUsedFrame = frameNumber;
        boolean first = (visibleCount == 0);
        visibleSlots[visibleCount] = slot;
        visibleMasks[visibleCount] = facingMask;
        visiblePassMask |= slot.passMask;
        visibleCount++;
        return first;
    }

    /**
     * Sorts visible slots ascending by squared distance from camera to section center.
     * Ascending order gives optimal front-to-back Early-Z for opaque passes; reverse iteration gives back-to-front for translucent.
     */
    public void sortVisibleSlots(double camX, double camY, double camZ) {
        int n = visibleCount;
        if (n <= 1) {
            return;
        }
        for (int i = 0; i < n; i++) {
            SectionSlot slot = visibleSlots[i];
            float dx = (float) (((slot.chunkX << 4) + 8.0) - camX);
            float dy = (float) (((slot.sectionY << 4) + 8.0) - camY);
            float dz = (float) (((slot.chunkZ << 4) + 8.0) - camZ);
            visibleDistSq[i] = dx * dx + dy * dy + dz * dz;
        }
        for (int i = 1; i < n; i++) {
            float keyDist = visibleDistSq[i];
            SectionSlot keySlot = visibleSlots[i];
            int keyMask = visibleMasks[i];
            int j = i - 1;
            while (j >= 0 && visibleDistSq[j] > keyDist) {
                visibleDistSq[j + 1] = visibleDistSq[j];
                visibleSlots[j + 1] = visibleSlots[j];
                visibleMasks[j + 1] = visibleMasks[j];
                j--;
            }
            visibleDistSq[j + 1] = keyDist;
            visibleSlots[j + 1] = keySlot;
            visibleMasks[j + 1] = keyMask;
        }
    }

    public SectionSlot getSection(long sectionKey) {
        return sections.get(sectionKey);
    }

    public void collectSectionKeys(LongArrayList outKeys) {
        var it = sections.keySet().iterator();
        while (it.hasNext()) {
            outKeys.add(it.nextLong());
        }
    }

    public int getVaoId() {
        return vaoId;
    }

    public int getActiveSectionCount() {
        return sections.size();
    }

    public long getUsedVramBytes() {
        return (long) allocator.getUsedVertices() * VertexFormat20B.STRIDE;
    }

    public long getCapacityVramBytes() {
        return (long) allocator.getCapacityVertices() * VertexFormat20B.STRIDE;
    }

    public boolean isEmpty() {
        return sections.isEmpty();
    }

    public void destroy() {
        for (SectionSlot slot : sections.values()) {
            slot.destroy();
        }
        sections.clear();
        visibleCount = 0;
        GL30.glDeleteVertexArrays(vaoId);
        GL15.glDeleteBuffers(vboId);
    }

    public static final class SectionSlot {
        public final int chunkX;
        public final int sectionY;
        public final int chunkZ;
        public final RegionVramAllocator.Block[] passBlocks;
        public final int[][] bucketOffsets;
        public final int[][] bucketCounts;
        public final int passMask;
        public final long visibilityMask;
        public final float[] translucentCentroids;
        public final int[] animatedSpriteIds;

        private int[] cachedSortedIndices = null;
        private int cachedSortedBaseVertex = -1;
        private float lastSortX = Float.NaN;
        private float lastSortY = Float.NaN;
        private float lastSortZ = Float.NaN;

        SectionSlot(
                int chunkX, int sectionY, int chunkZ,
                RegionVramAllocator.Block[] passBlocks,
                int[][] bucketOffsets,
                int[][] bucketCounts,
                long visibilityMask,
                float[] translucentCentroids,
                int[] animatedSpriteIds
        ) {
            this.chunkX = chunkX;
            this.sectionY = sectionY;
            this.chunkZ = chunkZ;
            this.passBlocks = passBlocks;
            this.bucketOffsets = bucketOffsets;
            this.bucketCounts = bucketCounts;
            int mask = 0;
            for (int p = 0; p < passBlocks.length; p++) {
                if (passBlocks[p] != null) {
                    mask |= (1 << p);
                }
            }
            this.passMask = mask;
            this.visibilityMask = visibilityMask;
            this.translucentCentroids = translucentCentroids;
            this.animatedSpriteIds = animatedSpriteIds;
        }

        public int[] getOrUpdateTranslucentIndices(double camX, double camY, double camZ, int baseVertex) {
            if (translucentCentroids == null || translucentCentroids.length < 3) {
                return null;
            }
            int quadCount = translucentCentroids.length / 3;
            if (quadCount <= 0) {
                return null;
            }
            int indexCount = quadCount * 6;
            if (cachedSortedIndices == null || cachedSortedIndices.length != indexCount) {
                cachedSortedIndices = new int[indexCount];
                lastSortX = Float.NaN;
            }

            float localCamX = (float) (camX - (chunkX << 4));
            float localCamY = (float) (camY - (sectionY << 4));
            float localCamZ = (float) (camZ - (chunkZ << 4));

            boolean needsSort = Float.isNaN(lastSortX) || cachedSortedBaseVertex != baseVertex;
            if (!needsSort && quadCount > 1) {
                float dx = localCamX - lastSortX;
                float dy = localCamY - lastSortY;
                float dz = localCamZ - lastSortZ;
                float cx = localCamX - 8.0f;
                float cy = localCamY - 8.0f;
                float cz = localCamZ - 8.0f;
                float distSqToSection = cx * cx + cy * cy + cz * cz;
                float thresholdSq = Math.max(0.25f, distSqToSection * 0.002f);
                if (dx * dx + dy * dy + dz * dz >= thresholdSq) {
                    needsSort = true;
                }
            }

            if (needsSort) {
                TranslucentIndexSorter.sortQuadIndicesInto(
                        translucentCentroids, localCamX, localCamY, localCamZ, baseVertex, cachedSortedIndices);
                cachedSortedBaseVertex = baseVertex;
                lastSortX = localCamX;
                lastSortY = localCamY;
                lastSortZ = localCamZ;
            }
            return cachedSortedIndices;
        }

        public int bucketCount(RenderPassType pass, int bucketIdx) {
            int[] counts = bucketCounts[pass.ordinal()];
            return counts != null && bucketIdx < FacingBucket.COUNT ? counts[bucketIdx] : 0;
        }

        void destroy() {
            cachedSortedIndices = null;
        }
    }
}
