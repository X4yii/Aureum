package com.aureum.engine.backend.gl45;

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
import org.lwjgl.system.MemoryUtil;

import java.nio.IntBuffer;

public final class RenderRegion {
    public static final int REGION_SIZE_X = 8;
    public static final int REGION_SIZE_Y = 4;
    public static final int REGION_SIZE_Z = 8;
    public static final int MAX_SECTIONS = REGION_SIZE_X * REGION_SIZE_Y * REGION_SIZE_Z;
    public static final int DEFAULT_CAPACITY_VERTICES = 131_072;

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
    int visibleCount = 0;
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
        return (((long) rx & 0x3FFFFFFL) << 38) | (((long) rz & 0x3FFFFFFL) << 12) | ((long) ry & 0xFFFL);
    }

    public boolean uploadSection(
            long sectionKey,
            ChunkRenderBackend.SectionMeshData mesh,
            StagingUploadBuffer staging,
            int frameSlot
    ) {
        removeSection(sectionKey, frameSlot);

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

        sections.put(sectionKey, new SectionSlot(
                mesh.chunkX, mesh.sectionY, mesh.chunkZ,
                passBlocks, bucketOffsets, bucketCounts,
                mesh.visibilityMask,
                translucentCentroids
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
    }

    public boolean addVisibleSlot(SectionSlot slot, int facingMask, long frameNumber) {
        if (visibleCount >= MAX_SECTIONS) {
            return false;
        }
        this.lastUsedFrame = frameNumber;
        boolean first = (visibleCount == 0);
        visibleSlots[visibleCount] = slot;
        visibleMasks[visibleCount] = facingMask;
        visibleCount++;
        return first;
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
        public final long visibilityMask;
        public final float[] translucentCentroids;

        private int translucentIboId = 0;
        private float lastSortX = Float.NaN;
        private float lastSortY = Float.NaN;
        private float lastSortZ = Float.NaN;

        SectionSlot(
                int chunkX, int sectionY, int chunkZ,
                RegionVramAllocator.Block[] passBlocks,
                int[][] bucketOffsets,
                int[][] bucketCounts,
                long visibilityMask,
                float[] translucentCentroids
        ) {
            this.chunkX = chunkX;
            this.sectionY = sectionY;
            this.chunkZ = chunkZ;
            this.passBlocks = passBlocks;
            this.bucketOffsets = bucketOffsets;
            this.bucketCounts = bucketCounts;
            this.visibilityMask = visibilityMask;
            this.translucentCentroids = translucentCentroids;
        }

        public int getOrUpdateTranslucentIbo(double camX, double camY, double camZ, int baseVertex) {
            if (translucentCentroids == null || translucentCentroids.length < 3) {
                return 0;
            }
            float localCamX = (float) (camX - (chunkX << 4));
            float localCamY = (float) (camY - (sectionY << 4));
            float localCamZ = (float) (camZ - (chunkZ << 4));

            boolean needsSort = (translucentIboId == 0) || Float.isNaN(lastSortX);
            if (!needsSort) {
                float dx = localCamX - lastSortX;
                float dy = localCamY - lastSortY;
                float dz = localCamZ - lastSortZ;
                if (dx * dx + dy * dy + dz * dz >= 0.25f) {
                    needsSort = true;
                }
            }

            if (needsSort) {
                int[] sorted = TranslucentIndexSorter.sortQuadIndices(
                        translucentCentroids, localCamX, localCamY, localCamZ, baseVertex);
                if (sorted.length == 0) {
                    return 0;
                }
                if (translucentIboId == 0) {
                    translucentIboId = GL15.glGenBuffers();
                }
                IntBuffer buf = MemoryUtil.memAllocInt(sorted.length);
                try {
                    buf.put(sorted).flip();
                    // Use GL_COPY_WRITE_BUFFER so we never mutate the EBO binding of any active VAO.
                    GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, translucentIboId);
                    GL15.glBufferData(GL31.GL_COPY_WRITE_BUFFER, buf, GL15.GL_DYNAMIC_DRAW);
                    GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
                } finally {
                    MemoryUtil.memFree(buf);
                }
                lastSortX = localCamX;
                lastSortY = localCamY;
                lastSortZ = localCamZ;
            }
            return translucentIboId;
        }

        public int bucketCount(RenderPassType pass, int bucketIdx) {
            int[] counts = bucketCounts[pass.ordinal()];
            return counts != null && bucketIdx < FacingBucket.COUNT ? counts[bucketIdx] : 0;
        }

        void destroy() {
            if (translucentIboId != 0) {
                GL15.glDeleteBuffers(translucentIboId);
                translucentIboId = 0;
            }
        }
    }
}
