package com.aureum.engine.backend.gl45;

import com.aureum.AureumMod;
import com.aureum.engine.EngineConstants;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.engine.backend.RenderPassType;
import com.aureum.engine.backend.gl45.gpudriven.GpuCullMath;
import com.aureum.engine.backend.gl45.gpudriven.GpuSectionTable;
import com.aureum.engine.meshing.FacingBucket;
import com.aureum.engine.meshing.TranslucentIndexSorter;
import com.aureum.engine.meshing.VertexFormat20B;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL44;
import org.lwjgl.opengl.GL45;
import org.lwjgl.opengl.GLCapabilities;

import java.util.ArrayList;
import java.util.Arrays;

public final class RenderRegion {
    public static final int REGION_SIZE_X = EngineConstants.REGION_SIZE_X;
    public static final int REGION_SIZE_Y = EngineConstants.REGION_SIZE_Y;
    public static final int REGION_SIZE_Z = EngineConstants.REGION_SIZE_Z;
    public static final int MAX_SECTIONS = REGION_SIZE_X * REGION_SIZE_Y * REGION_SIZE_Z;
    public static final int DEFAULT_CAPACITY_VERTICES = 262_144;
    public static final int MAX_CAPACITY_VERTICES = 16_777_216;
    private static final int PASS_COUNT = RenderPassType.values().length;
    private static final int TRANSLUCENT_ORDINAL = RenderPassType.TRANSLUCENT.ordinal();
    private static final int[] SHELL_GAPS = {301, 132, 57, 23, 10, 4, 1};
    private static final boolean DEBUG_GL_ERRORS = Boolean.getBoolean("aureum.debug.glErrors");

    public final int regionX;
    public final int regionY;
    public final int regionZ;

    private final SharedIndexBuffer sharedIbo;
    private final boolean useDsa;
    private int vaoId;
    private int translucentVaoId;
    private int vboId;
    private int metaBufferId;
    private int translucentIboId;
    private final RegionVramAllocator allocator;
    private final Long2ObjectOpenHashMap<SectionSlot> sections = new Long2ObjectOpenHashMap<>(64);
    private final IntArrayList deferredDeleteVbos = new IntArrayList(4);
    private final LongArrayList deferredDeleteFrames = new LongArrayList(4);

    @SuppressWarnings("unchecked")
    final ArrayList<SectionSlot>[] passActiveSlots = new ArrayList[PASS_COUNT];
    int activePassMask = 0;
    private int[] cachedRegionSpriteIds = null;
    private boolean regionSpritesDirty = true;

    final SectionSlot[] visibleSlots = new SectionSlot[MAX_SECTIONS];
    final int[] visibleMasks = new int[MAX_SECTIONS];
    final float[] visibleDistSq = new float[MAX_SECTIONS];
    int visibleCount = 0;
    int visiblePassMask = 0;
    boolean inVisibleList = false;
    float sortDistSq = 0.0f;
    long lastUsedFrame = 0L;

    public static RenderRegion create(
            int regionX, int regionY, int regionZ,
            SharedIndexBuffer sharedIbo,
            int metaBufferId,
            int translucentIboId,
            boolean useDsa
    ) {
        int vao = GL30.glGenVertexArrays();
        if (vao == 0) {
            return null;
        }
        int translucentVao = GL30.glGenVertexArrays();
        if (translucentVao == 0) {
            GL30.glDeleteVertexArrays(vao);
            return null;
        }
        int vbo = createStorageBuffer(useDsa, (long) DEFAULT_CAPACITY_VERTICES * VertexFormat20B.STRIDE);
        if (vbo == 0) {
            GL30.glDeleteVertexArrays(vao);
            GL30.glDeleteVertexArrays(translucentVao);
            return null;
        }
        RenderRegion region = new RenderRegion(
                regionX, regionY, regionZ, sharedIbo, useDsa, vao, translucentVao, vbo, metaBufferId, translucentIboId);
        region.configureAllVaos(vbo);
        return region;
    }

    private RenderRegion(
            int regionX, int regionY, int regionZ,
            SharedIndexBuffer sharedIbo,
            boolean useDsa,
            int vaoId,
            int translucentVaoId,
            int vboId,
            int metaBufferId,
            int translucentIboId
    ) {
        this.regionX = regionX;
        this.regionY = regionY;
        this.regionZ = regionZ;
        this.sharedIbo = sharedIbo;
        this.useDsa = useDsa;
        this.allocator = new RegionVramAllocator(DEFAULT_CAPACITY_VERTICES);
        this.vaoId = vaoId;
        this.translucentVaoId = translucentVaoId;
        this.vboId = vboId;
        this.metaBufferId = metaBufferId;
        this.translucentIboId = translucentIboId;
        for (int p = 0; p < PASS_COUNT; p++) {
            this.passActiveSlots[p] = new ArrayList<>(16);
        }
    }

    private static int createStorageBuffer(boolean useDsa, long byteSize) {
        if (DEBUG_GL_ERRORS) {
            while (GL11.glGetError() != GL11.GL_NO_ERROR) {
            }
        }
        GLCapabilities caps = GL.getCapabilities();
        boolean supportsStorage = caps != null && (caps.OpenGL44 || caps.GL_ARB_buffer_storage);
        int id;
        if (useDsa && supportsStorage) {
            id = GL45.glCreateBuffers();
            GL45.glNamedBufferStorage(id, byteSize, GL44.GL_DYNAMIC_STORAGE_BIT);
        } else {
            id = GL15.glGenBuffers();
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, id);
            try {
                if (supportsStorage) {
                    GL44.glBufferStorage(GL31.GL_COPY_WRITE_BUFFER, byteSize, GL44.GL_DYNAMIC_STORAGE_BIT);
                } else {
                    GL15.glBufferData(GL31.GL_COPY_WRITE_BUFFER, byteSize, GL15.GL_DYNAMIC_DRAW);
                }
            } finally {
                GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
            }
        }
        if (id == 0) {
            return 0;
        }
        if (DEBUG_GL_ERRORS) {
            int err = GL11.glGetError();
            if (err != GL11.GL_NO_ERROR) {
                GL15.glDeleteBuffers(id);
                return 0;
            }
        }
        return id;
    }

    private void configureAllVaos(int targetVbo) {
        configureVao(vaoId, targetVbo, sharedIbo.getIboId(), metaBufferId);
        configureVao(translucentVaoId, targetVbo, translucentIboId, metaBufferId);
    }

    private void configureVao(int targetVao, int targetVbo, int targetIbo, int targetMetaBuffer) {
        GL30.glBindVertexArray(targetVao);
        try {
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, targetVbo);
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, targetIbo);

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

            if (targetMetaBuffer != 0) {
                GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, targetMetaBuffer);
                GL20.glEnableVertexAttribArray(5);
                GL30.glVertexAttribIPointer(5, 4, GL11.GL_INT, 16, 0L);
                GL33.glVertexAttribDivisor(5, 1);
            }
        } finally {
            GL30.glBindVertexArray(0);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        }
    }

    public void rebindMetaBuffer(int newMetaBufferId) {
        this.metaBufferId = newMetaBufferId;
        if (vboId != 0) {
            configureAllVaos(vboId);
        }
    }

    public void rebindTranslucentIbo(int newTranslucentIboId) {
        this.translucentIboId = newTranslucentIboId;
        if (vboId != 0 && translucentVaoId != 0) {
            configureVao(translucentVaoId, vboId, newTranslucentIboId, metaBufferId);
        }
    }

    private boolean growVbo(int minExtraVertices, long deferFrameId) {
        int oldCapacity = allocator.getCapacityVertices();
        long desired = Math.max((long) oldCapacity * 2L, (long) oldCapacity + minExtraVertices);
        if (desired > MAX_CAPACITY_VERTICES) {
            if ((long) oldCapacity + minExtraVertices > MAX_CAPACITY_VERTICES) {
                AureumMod.LOGGER.warn("Region ({},{},{}) reached max vertex capacity ({}); cannot grow.",
                        regionX, regionY, regionZ, MAX_CAPACITY_VERTICES);
                return false;
            }
            desired = MAX_CAPACITY_VERTICES;
        }
        int newCapacity = (int) desired;
        int newVbo = createStorageBuffer(useDsa, (long) newCapacity * VertexFormat20B.STRIDE);
        if (newVbo == 0) {
            AureumMod.LOGGER.error("GL_OUT_OF_MEMORY growing region ({},{},{}) to {} vertices.",
                    regionX, regionY, regionZ, newCapacity);
            return false;
        }

        long copyBytes = (long) oldCapacity * VertexFormat20B.STRIDE;
        if (useDsa) {
            GL45.glCopyNamedBufferSubData(vboId, newVbo, 0L, 0L, copyBytes);
        } else {
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, vboId);
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, newVbo);
            try {
                GL31.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, 0L, 0L, copyBytes);
            } finally {
                GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
                GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
            }
        }

        int oldVbo = vboId;
        vboId = newVbo;
        configureAllVaos(vboId);
        if (oldVbo != 0) {
            deferredDeleteVbos.add(oldVbo);
            deferredDeleteFrames.add(deferFrameId);
        }
        allocator.grow(newCapacity);
        return true;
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
            long deferFrameId,
            GpuSectionTable gpuTable
    ) {
        if (vboId == 0) {
            return false;
        }
        RegionVramAllocator.Block[] passBlocks = new RegionVramAllocator.Block[PASS_COUNT];
        int[][] bucketOffsets = new int[PASS_COUNT][];
        int[][] bucketCounts = new int[PASS_COUNT][];
        int[] aabbMinPacked = new int[PASS_COUNT];
        int[] aabbMaxPacked = new int[PASS_COUNT];
        int[] maxPassCommands = new int[PASS_COUNT];
        Arrays.fill(aabbMinPacked, GpuCullMath.DEFAULT_AABB_MIN_PACKED);
        Arrays.fill(aabbMaxPacked, GpuCullMath.DEFAULT_AABB_MAX_PACKED);
        float[] translucentCentroids = null;

        for (int p = 0; p < PASS_COUNT; p++) {
            ChunkRenderBackend.PassMeshData pm = mesh.passes != null ? mesh.passes[p] : null;
            if (pm == null || pm.isEmpty()) {
                continue;
            }
            RegionVramAllocator.Block blk = allocator.allocate(pm.totalVertices);
            if (blk == null) {
                if (!growVbo(pm.totalVertices, deferFrameId)) {
                    for (int r = 0; r < p; r++) {
                        allocator.free(passBlocks[r]);
                    }
                    return false;
                }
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
            aabbMinPacked[p] = pm.aabbMinPacked;
            aabbMaxPacked[p] = pm.aabbMaxPacked;
            maxPassCommands[p] = GpuCullMath.computeMaxSectionCommands(bucketCounts[p]);
            if (p == TRANSLUCENT_ORDINAL) {
                translucentCentroids = pm.quadCentroids;
            }

            long dstByteOffset = (long) blk.offset() * VertexFormat20B.STRIDE;
            long byteSize = (long) pm.totalVertices * VertexFormat20B.STRIDE;
            staging.uploadToVbo(vboId, dstByteOffset, pm.vertexBuffer.address(), byteSize);
        }

        removeSection(sectionKey, deferFrameId, gpuTable);

        SectionSlot slot = new SectionSlot(
                mesh.chunkX, mesh.sectionY, mesh.chunkZ,
                passBlocks, bucketOffsets, bucketCounts,
                aabbMinPacked, aabbMaxPacked, maxPassCommands,
                mesh.visibilityMask,
                translucentCentroids,
                mesh.animatedSpriteIds
        );
        sections.put(sectionKey, slot);
        registerSlotInActivePasses(slot, gpuTable);
        regionSpritesDirty = true;
        return true;
    }

    public boolean removeSection(long sectionKey, long deferFrameId, GpuSectionTable gpuTable) {
        SectionSlot prev = sections.remove(sectionKey);
        if (prev != null) {
            unregisterSlotFromActivePasses(prev, gpuTable, deferFrameId);
            evictFromVisibleSlots(prev);
            for (RegionVramAllocator.Block blk : prev.passBlocks) {
                allocator.deferFree(blk, deferFrameId);
            }
            prev.destroy();
            regionSpritesDirty = true;
            return true;
        }
        return false;
    }

    private void registerSlotInActivePasses(SectionSlot slot, GpuSectionTable gpuTable) {
        for (int p = 0; p < PASS_COUNT; p++) {
            RegionVramAllocator.Block blk = slot.passBlocks[p];
            if (blk == null) {
                continue;
            }
            ArrayList<SectionSlot> list = passActiveSlots[p];
            slot.passActiveIndex[p] = list.size();
            list.add(slot);
            activePassMask |= (1 << p);
            if (gpuTable != null && p != TRANSLUCENT_ORDINAL) {
                attachSlotGpuRecord(slot, p, blk, gpuTable);
            }
        }
    }

    private void unregisterSlotFromActivePasses(SectionSlot slot, GpuSectionTable gpuTable, long deferFrameId) {
        for (int p = 0; p < PASS_COUNT; p++) {
            int idx = slot.passActiveIndex[p];
            if (idx >= 0) {
                ArrayList<SectionSlot> list = passActiveSlots[p];
                int lastIdx = list.size() - 1;
                if (idx != lastIdx) {
                    SectionSlot moved = list.get(lastIdx);
                    list.set(idx, moved);
                    moved.passActiveIndex[p] = idx;
                }
                list.remove(lastIdx);
                slot.passActiveIndex[p] = -1;
                if (list.isEmpty()) {
                    activePassMask &= ~(1 << p);
                }
            }
            int recId = slot.gpuRecordIds[p];
            if (recId >= 0) {
                if (gpuTable != null) {
                    gpuTable.freeSlot(recId, deferFrameId);
                }
                slot.gpuRecordIds[p] = -1;
            }
        }
    }

    private static void attachSlotGpuRecord(
            SectionSlot slot,
            int passOrdinal,
            RegionVramAllocator.Block blk,
            GpuSectionTable gpuTable
    ) {
        int recId = gpuTable.allocateSlot();
        if (recId < 0) {
            return;
        }
        slot.gpuRecordIds[passOrdinal] = recId;
        gpuTable.writeRecord(
                recId,
                slot.chunkX << 4,
                slot.sectionY << 4,
                slot.chunkZ << 4,
                blk.offset(),
                slot.aabbMinPacked[passOrdinal],
                slot.aabbMaxPacked[passOrdinal],
                slot.bucketCounts[passOrdinal],
                slot.maxPassCommands[passOrdinal]
        );
    }

    public void syncToGpuSectionTable(GpuSectionTable gpuTable) {
        if (gpuTable == null) {
            return;
        }
        for (int p = 0; p < PASS_COUNT; p++) {
            if (p == TRANSLUCENT_ORDINAL) {
                continue;
            }
            ArrayList<SectionSlot> list = passActiveSlots[p];
            for (int i = 0, n = list.size(); i < n; i++) {
                SectionSlot slot = list.get(i);
                if (slot.gpuRecordIds[p] < 0 && slot.passBlocks[p] != null) {
                    attachSlotGpuRecord(slot, p, slot.passBlocks[p], gpuTable);
                }
            }
        }
    }

    public void freeGpuRecords(GpuSectionTable gpuTable, long deferFrameId) {
        for (int p = 0; p < PASS_COUNT; p++) {
            ArrayList<SectionSlot> list = passActiveSlots[p];
            for (int i = 0, n = list.size(); i < n; i++) {
                SectionSlot slot = list.get(i);
                int recId = slot.gpuRecordIds[p];
                if (recId >= 0) {
                    if (gpuTable != null) {
                        gpuTable.freeSlot(recId, deferFrameId);
                    }
                    slot.gpuRecordIds[p] = -1;
                }
            }
        }
    }

    public void detachGpuSectionTable() {
        freeGpuRecords(null, 0L);
    }

    public int[] getRegionAnimatedSpriteIds() {
        if (!regionSpritesDirty) {
            return cachedRegionSpriteIds;
        }
        regionSpritesDirty = false;
        IntOpenHashSet unique = null;
        for (SectionSlot slot : sections.values()) {
            int[] ids = slot.animatedSpriteIds;
            if (ids != null && ids.length > 0) {
                if (unique == null) {
                    unique = new IntOpenHashSet(16);
                }
                for (int id : ids) {
                    unique.add(id);
                }
            }
        }
        cachedRegionSpriteIds = (unique == null || unique.isEmpty()) ? null : unique.toIntArray();
        return cachedRegionSpriteIds;
    }

    private void evictFromVisibleSlots(SectionSlot removed) {
        int writeIdx = 0;
        int newPassMask = 0;
        for (int i = 0; i < visibleCount; i++) {
            SectionSlot slot = visibleSlots[i];
            if (slot == removed) {
                continue;
            }
            if (writeIdx != i) {
                visibleSlots[writeIdx] = slot;
                visibleMasks[writeIdx] = visibleMasks[i];
                visibleDistSq[writeIdx] = visibleDistSq[i];
            }
            newPassMask |= slot.passMask;
            writeIdx++;
        }
        for (int i = writeIdx; i < visibleCount; i++) {
            visibleSlots[i] = null;
        }
        visibleCount = writeIdx;
        visiblePassMask = newPassMask;
    }

    public void flushDeferredFrees(long completedFrameId) {
        allocator.flushDeferred(completedFrameId);
        if (!deferredDeleteVbos.isEmpty()) {
            int writeIdx = 0;
            for (int i = 0, n = deferredDeleteVbos.size(); i < n; i++) {
                if (deferredDeleteFrames.getLong(i) <= completedFrameId) {
                    GL15.glDeleteBuffers(deferredDeleteVbos.getInt(i));
                } else {
                    if (writeIdx != i) {
                        deferredDeleteVbos.set(writeIdx, deferredDeleteVbos.getInt(i));
                        deferredDeleteFrames.set(writeIdx, deferredDeleteFrames.getLong(i));
                    }
                    writeIdx++;
                }
            }
            if (writeIdx < deferredDeleteVbos.size()) {
                deferredDeleteVbos.size(writeIdx);
                deferredDeleteFrames.size(writeIdx);
            }
        }
    }

    public boolean hasPendingDeferredFrees() {
        return allocator.hasPendingDeferredFrees() || !deferredDeleteVbos.isEmpty();
    }

    public void resetVisible() {
        for (int i = 0; i < visibleCount; i++) {
            visibleSlots[i] = null;
        }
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
        for (int g = 0; g < SHELL_GAPS.length; g++) {
            int gap = SHELL_GAPS[g];
            if (gap >= n) {
                continue;
            }
            for (int i = gap; i < n; i++) {
                float keyDist = visibleDistSq[i];
                SectionSlot keySlot = visibleSlots[i];
                int keyMask = visibleMasks[i];
                int j = i - gap;
                while (j >= 0 && visibleDistSq[j] > keyDist) {
                    visibleDistSq[j + gap] = visibleDistSq[j];
                    visibleSlots[j + gap] = visibleSlots[j];
                    visibleMasks[j + gap] = visibleMasks[j];
                    j -= gap;
                }
                visibleDistSq[j + gap] = keyDist;
                visibleSlots[j + gap] = keySlot;
                visibleMasks[j + gap] = keyMask;
            }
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

    public int getTranslucentVaoId() {
        return translucentVaoId;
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
        for (int p = 0; p < PASS_COUNT; p++) {
            passActiveSlots[p].clear();
        }
        activePassMask = 0;
        cachedRegionSpriteIds = null;
        regionSpritesDirty = true;
        for (SectionSlot slot : sections.values()) {
            slot.destroy();
        }
        sections.clear();
        resetVisible();
        if (vaoId != 0) {
            GL30.glDeleteVertexArrays(vaoId);
            vaoId = 0;
        }
        if (translucentVaoId != 0) {
            GL30.glDeleteVertexArrays(translucentVaoId);
            translucentVaoId = 0;
        }
        if (vboId != 0) {
            GL15.glDeleteBuffers(vboId);
            vboId = 0;
        }
        for (int i = 0, n = deferredDeleteVbos.size(); i < n; i++) {
            GL15.glDeleteBuffers(deferredDeleteVbos.getInt(i));
        }
        deferredDeleteVbos.clear();
        deferredDeleteFrames.clear();
    }

    public static final class SectionSlot {
        public final int chunkX;
        public final int sectionY;
        public final int chunkZ;
        public final RegionVramAllocator.Block[] passBlocks;
        public final int[][] bucketOffsets;
        public final int[][] bucketCounts;
        public final int[] aabbMinPacked;
        public final int[] aabbMaxPacked;
        public final int[] maxPassCommands;
        final int[] gpuRecordIds;
        final int[] passActiveIndex;
        public final int passMask;
        public final long visibilityMask;
        public final float[] translucentCentroids;
        public final int[] animatedSpriteIds;

        private int[] cachedSortedIndices = null;
        private int cachedSortedBaseVertex = -1;
        private float lastSortX = Float.NaN;
        private float lastSortY = Float.NaN;
        private float lastSortZ = Float.NaN;
        private boolean lastCallResorted = false;
        private volatile com.aureum.engine.meshing.AsyncTranslucentSorter.SortResult completedAsyncSort = null;
        private final java.util.concurrent.atomic.AtomicBoolean asyncSortInFlight =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        private volatile int slotGeneration = 0;

        SectionSlot(
                int chunkX, int sectionY, int chunkZ,
                RegionVramAllocator.Block[] passBlocks,
                int[][] bucketOffsets,
                int[][] bucketCounts,
                long visibilityMask,
                float[] translucentCentroids,
                int[] animatedSpriteIds
        ) {
            this(
                    chunkX, sectionY, chunkZ,
                    passBlocks, bucketOffsets, bucketCounts,
                    defaultPackedBounds(passBlocks.length, GpuCullMath.DEFAULT_AABB_MIN_PACKED),
                    defaultPackedBounds(passBlocks.length, GpuCullMath.DEFAULT_AABB_MAX_PACKED),
                    computeAllMaxCommands(bucketCounts),
                    visibilityMask, translucentCentroids, animatedSpriteIds
            );
        }

        SectionSlot(
                int chunkX, int sectionY, int chunkZ,
                RegionVramAllocator.Block[] passBlocks,
                int[][] bucketOffsets,
                int[][] bucketCounts,
                int[] aabbMinPacked,
                int[] aabbMaxPacked,
                int[] maxPassCommands,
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
            this.aabbMinPacked = aabbMinPacked;
            this.aabbMaxPacked = aabbMaxPacked;
            this.maxPassCommands = maxPassCommands;
            this.gpuRecordIds = new int[passBlocks.length];
            this.passActiveIndex = new int[passBlocks.length];
            Arrays.fill(this.gpuRecordIds, -1);
            Arrays.fill(this.passActiveIndex, -1);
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

        private static int[] defaultPackedBounds(int count, int value) {
            int[] arr = new int[count];
            Arrays.fill(arr, value);
            return arr;
        }

        private static int[] computeAllMaxCommands(int[][] bucketCounts) {
            int[] arr = new int[bucketCounts.length];
            for (int p = 0; p < bucketCounts.length; p++) {
                arr[p] = GpuCullMath.computeMaxSectionCommands(bucketCounts[p]);
            }
            return arr;
        }

        public int[] getOrUpdateTranslucentIndices(double camX, double camY, double camZ, int baseVertex) {
            return getOrUpdateTranslucentIndices(camX, camY, camZ, baseVertex, true);
        }

        public int[] getOrUpdateTranslucentIndices(double camX, double camY, double camZ, int baseVertex, boolean allowResort) {
            lastCallResorted = false;
            if (translucentCentroids == null || translucentCentroids.length < 6) {
                return null;
            }
            int quadCount = translucentCentroids.length / 3;
            if (quadCount <= 1) {
                return null;
            }
            int indexCount = quadCount * 6;
            boolean mustSort = false;
            if (cachedSortedIndices == null || cachedSortedIndices.length != indexCount) {
                if (!allowResort) {
                    return null;
                }
                cachedSortedIndices = new int[indexCount];
                lastSortX = Float.NaN;
                mustSort = true;
            }

            float localCamX = (float) (camX - (chunkX << 4));
            float localCamY = (float) (camY - (sectionY << 4));
            float localCamZ = (float) (camZ - (chunkZ << 4));

            if (Float.isNaN(lastSortX) || cachedSortedBaseVertex != baseVertex) {
                mustSort = true;
            }
            boolean needsSort = mustSort;
            if (!needsSort && allowResort) {
                float dx = localCamX - lastSortX;
                float dy = localCamY - lastSortY;
                float dz = localCamZ - lastSortZ;
                float clampedX = Math.max(0.0f, Math.min(16.0f, localCamX));
                float clampedY = Math.max(0.0f, Math.min(16.0f, localCamY));
                float clampedZ = Math.max(0.0f, Math.min(16.0f, localCamZ));
                float ax = localCamX - clampedX;
                float ay = localCamY - clampedY;
                float az = localCamZ - clampedZ;
                float aabbDistSq = ax * ax + ay * ay + az * az;
                float thresholdSq = Math.max(0.0625f, aabbDistSq * 0.008f);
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
                lastCallResorted = true;
            }
            return cachedSortedIndices;
        }

        public int[] getOrRequestAsyncTranslucentIndices(
                double camX,
                double camY,
                double camZ,
                int baseVertex,
                boolean allowDispatch
        ) {
            lastCallResorted = false;
            if (translucentCentroids == null || translucentCentroids.length < 6) {
                return null;
            }
            int quadCount = translucentCentroids.length / 3;
            if (quadCount <= 1) {
                return null;
            }
            int indexCount = quadCount * 6;
            int gen = slotGeneration;
            com.aureum.engine.meshing.AsyncTranslucentSorter.SortResult ready = completedAsyncSort;
            if (ready != null) {
                completedAsyncSort = null;
                if (ready.generation() == gen && ready.baseVertex() == baseVertex && ready.indices().length == indexCount) {
                    cachedSortedIndices = ready.indices();
                    cachedSortedBaseVertex = baseVertex;
                    lastSortX = ready.camX();
                    lastSortY = ready.camY();
                    lastSortZ = ready.camZ();
                }
            }

            float localCamX = (float) (camX - (chunkX << 4));
            float localCamY = (float) (camY - (sectionY << 4));
            float localCamZ = (float) (camZ - (chunkZ << 4));

            boolean hasValidCache = cachedSortedIndices != null
                    && cachedSortedIndices.length == indexCount
                    && cachedSortedBaseVertex == baseVertex
                    && !Float.isNaN(lastSortX);

            boolean needsSort = !hasValidCache;
            if (!needsSort && allowDispatch) {
                float dx = localCamX - lastSortX;
                float dy = localCamY - lastSortY;
                float dz = localCamZ - lastSortZ;
                float clampedX = Math.max(0.0f, Math.min(16.0f, localCamX));
                float clampedY = Math.max(0.0f, Math.min(16.0f, localCamY));
                float clampedZ = Math.max(0.0f, Math.min(16.0f, localCamZ));
                float ax = localCamX - clampedX;
                float ay = localCamY - clampedY;
                float az = localCamZ - clampedZ;
                float aabbDistSq = ax * ax + ay * ay + az * az;
                float thresholdSq = Math.max(0.0625f, aabbDistSq * 0.008f);
                if (dx * dx + dy * dy + dz * dz >= thresholdSq) {
                    needsSort = true;
                }
            }

            if (needsSort && allowDispatch && asyncSortInFlight.compareAndSet(false, true)) {
                boolean submitted = com.aureum.engine.meshing.AsyncTranslucentSorter.getInstance().submit(
                        translucentCentroids,
                        localCamX,
                        localCamY,
                        localCamZ,
                        baseVertex,
                        gen,
                        res -> {
                            if (res.generation() == slotGeneration) {
                                completedAsyncSort = res;
                            }
                        },
                        () -> asyncSortInFlight.set(false)
                );
                if (submitted) {
                    lastCallResorted = true;
                }
            }

            return hasValidCache ? cachedSortedIndices : null;
        }

        public boolean didLastCallResort() {
            return lastCallResorted;
        }

        public int bucketCount(RenderPassType pass, int bucketIdx) {
            int[] counts = bucketCounts[pass.ordinal()];
            return counts != null && bucketIdx < FacingBucket.COUNT ? counts[bucketIdx] : 0;
        }

        void destroy() {
            slotGeneration++;
            completedAsyncSort = null;
            cachedSortedIndices = null;
        }
    }
}
