package com.aureum.engine.backend.gl45;

import com.aureum.engine.EngineConstants;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.engine.culling.SectionPosKey;
import com.aureum.engine.culling.SectionVisibility;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;

import java.util.ArrayList;
import java.util.List;

final class RegionStorageManager {
    private final Long2ObjectOpenHashMap<RenderRegion> regions = new Long2ObjectOpenHashMap<>(64);
    private final Long2LongOpenHashMap sectionVisibilityMasks = new Long2LongOpenHashMap(2048);
    private final List<RenderRegion> visibleRegions = new ArrayList<>(64);
    private long cachedRegionKey = Long.MIN_VALUE;
    private RenderRegion cachedRegion = null;
    private long vramBudgetBytes = Long.MAX_VALUE;
    private int visibleSectionCount = 0;
    private int frameVisiblePassMask = 0;
    private int failedAllocationsTotal = 0;

    RegionStorageManager() {
        sectionVisibilityMasks.defaultReturnValue(SectionVisibility.ALL_VISIBLE);
    }

    void setVramBudgetMb(int vramBudgetMb) {
        this.vramBudgetBytes = vramBudgetMb > 0 ? (long) vramBudgetMb * 1024L * 1024L : Long.MAX_VALUE;
    }

    RenderRegion getRegionCached(long regionKey) {
        if (regionKey == cachedRegionKey && cachedRegion != null) {
            return cachedRegion;
        }
        RenderRegion region = regions.get(regionKey);
        if (region != null) {
            cachedRegionKey = regionKey;
            cachedRegion = region;
        }
        return region;
    }

    long getVisibilityMask(int chunkX, int sectionY, int chunkZ) {
        return sectionVisibilityMasks.get(SectionPosKey.packKey(chunkX, sectionY, chunkZ));
    }

    void beginVisibleCollection() {
        for (int i = 0, n = visibleRegions.size(); i < n; i++) {
            visibleRegions.get(i).resetVisible();
        }
        visibleRegions.clear();
        visibleSectionCount = 0;
        frameVisiblePassMask = 0;
    }

    int[] getSectionAnimatedSpriteIds(int chunkX, int sectionY, int chunkZ) {
        RenderRegion region = getRegionCached(RenderRegion.packRegionKey(chunkX, sectionY, chunkZ));
        if (region == null) {
            return null;
        }
        RenderRegion.SectionSlot slot = region.getSection(SectionPosKey.packKey(chunkX, sectionY, chunkZ));
        return slot != null ? slot.animatedSpriteIds : null;
    }

    int[] acceptVisibleSection(int chunkX, int sectionY, int chunkZ, int facingMask, long frameNumber) {
        RenderRegion region = getRegionCached(RenderRegion.packRegionKey(chunkX, sectionY, chunkZ));
        if (region == null) {
            return null;
        }
        RenderRegion.SectionSlot slot = region.getSection(SectionPosKey.packKey(chunkX, sectionY, chunkZ));
        if (slot == null) {
            return null;
        }
        int prevRegionVis = region.visibleCount;
        if (region.addVisibleSlot(slot, facingMask, frameNumber)) {
            visibleRegions.add(region);
        }
        if (region.visibleCount > prevRegionVis) {
            frameVisiblePassMask |= slot.passMask;
            visibleSectionCount++;
        }
        return slot.animatedSpriteIds;
    }

    void finishVisibleCollection(CameraState camera) {
        int rCount = visibleRegions.size();
        if (rCount == 0) {
            return;
        }
        double camX = camera.x();
        double camY = camera.y();
        double camZ = camera.z();
        for (int i = 0; i < rCount; i++) {
            RenderRegion r = visibleRegions.get(i);
            double minX = r.regionX * EngineConstants.REGION_BLOCKS_X;
            double minY = r.regionY * EngineConstants.REGION_BLOCKS_Y;
            double minZ = r.regionZ * EngineConstants.REGION_BLOCKS_Z;
            double cx = camX < minX ? minX : (camX > minX + EngineConstants.REGION_BLOCKS_X ? minX + EngineConstants.REGION_BLOCKS_X : camX);
            double cy = camY < minY ? minY : (camY > minY + EngineConstants.REGION_BLOCKS_Y ? minY + EngineConstants.REGION_BLOCKS_Y : camY);
            double cz = camZ < minZ ? minZ : (camZ > minZ + EngineConstants.REGION_BLOCKS_Z ? minZ + EngineConstants.REGION_BLOCKS_Z : camZ);
            float dx = (float) (camX - cx);
            float dy = (float) (camY - cy);
            float dz = (float) (camZ - cz);
            r.sortDistSq = dx * dx + dy * dy + dz * dz;
            r.sortVisibleSlots(camX, camY, camZ);
        }
        for (int i = 1; i < rCount; i++) {
            RenderRegion key = visibleRegions.get(i);
            float keyDist = key.sortDistSq;
            int j = i - 1;
            while (j >= 0 && visibleRegions.get(j).sortDistSq > keyDist) {
                visibleRegions.set(j + 1, visibleRegions.get(j));
                j--;
            }
            visibleRegions.set(j + 1, key);
        }
    }

    void uploadSection(
            int chunkX, int sectionY, int chunkZ,
            ChunkRenderBackend.SectionMeshData mesh,
            SharedIndexBuffer sharedIbo,
            StagingUploadBuffer stagingBuffer,
            int metaBufferId,
            int translucentIboId,
            long deferFrameId,
            boolean useDsa
    ) {
        long regionKey = RenderRegion.packRegionKey(chunkX, sectionY, chunkZ);
        long sectionKey = SectionPosKey.packKey(chunkX, sectionY, chunkZ);
        if (mesh.visibilityMask == SectionVisibility.ALL_VISIBLE) {
            sectionVisibilityMasks.remove(sectionKey);
        } else {
            sectionVisibilityMasks.put(sectionKey, mesh.visibilityMask);
        }

        int totalVerts = 0;
        if (mesh.passes != null) {
            for (ChunkRenderBackend.PassMeshData pm : mesh.passes) {
                if (pm != null && pm.totalVertices > 0) {
                    totalVerts += pm.totalVertices;
                    sharedIbo.ensureCapacity(pm.totalVertices / 4);
                }
            }
        }

        RenderRegion region = regions.get(regionKey);
        if (totalVerts == 0) {
            if (region != null) {
                removeSectionGeometryOnly(regionKey, region, sectionKey, deferFrameId);
            }
            return;
        }
        if (region == null) {
            region = RenderRegion.create(
                    Math.floorDiv(chunkX, EngineConstants.REGION_SIZE_X),
                    Math.floorDiv(sectionY, EngineConstants.REGION_SIZE_Y),
                    Math.floorDiv(chunkZ, EngineConstants.REGION_SIZE_Z),
                    sharedIbo,
                    metaBufferId,
                    translucentIboId,
                    useDsa
            );
            if (region == null) {
                failedAllocationsTotal++;
                return;
            }
            regions.put(regionKey, region);
        }
        int prevVisible = region.visibleCount;
        if (!region.uploadSection(sectionKey, mesh, stagingBuffer, deferFrameId)) {
            failedAllocationsTotal++;
            if (region.isEmpty()) {
                regions.remove(regionKey);
                visibleRegions.remove(region);
                if (cachedRegion == region) {
                    cachedRegion = null;
                    cachedRegionKey = Long.MIN_VALUE;
                }
                region.destroy();
                recomputeVisibleStats();
            }
            return;
        }
        if (region.visibleCount != prevVisible) {
            if (region.visibleCount == 0) {
                visibleRegions.remove(region);
            }
            recomputeVisibleStats();
        }
    }

    void removeSection(int chunkX, int sectionY, int chunkZ, long deferFrameId) {
        long sectionKey = SectionPosKey.packKey(chunkX, sectionY, chunkZ);
        sectionVisibilityMasks.remove(sectionKey);
        long regionKey = RenderRegion.packRegionKey(chunkX, sectionY, chunkZ);
        RenderRegion region = regions.get(regionKey);
        if (region == null) {
            return;
        }
        removeSectionGeometryOnly(regionKey, region, sectionKey, deferFrameId);
    }

    private void removeSectionGeometryOnly(long regionKey, RenderRegion region, long sectionKey, long deferFrameId) {
        int prevVisible = region.visibleCount;
        boolean removed = region.removeSection(sectionKey, deferFrameId);
        if (removed && region.visibleCount != prevVisible) {
            if (region.visibleCount == 0) {
                visibleRegions.remove(region);
            }
            recomputeVisibleStats();
        }
        if (region.isEmpty()) {
            regions.remove(regionKey);
            if (visibleRegions.remove(region)) {
                recomputeVisibleStats();
            }
            if (cachedRegion == region) {
                cachedRegion = null;
                cachedRegionKey = Long.MIN_VALUE;
            }
            region.destroy();
        }
    }

    private void recomputeVisibleStats() {
        int count = 0;
        int mask = 0;
        for (int i = 0, n = visibleRegions.size(); i < n; i++) {
            RenderRegion r = visibleRegions.get(i);
            count += r.visibleCount;
            mask |= r.visiblePassMask;
        }
        visibleSectionCount = count;
        frameVisiblePassMask = mask;
    }

    void flushDeferredFrees(long completedFrameId) {
        for (RenderRegion region : regions.values()) {
            region.flushDeferredFrees(completedFrameId);
        }
    }

    void rebindAllMetaBuffers(int newMetaBufferId) {
        for (RenderRegion region : regions.values()) {
            region.rebindMetaBuffer(newMetaBufferId);
        }
    }

    void rebindAllTranslucentIbos(int newTranslucentIboId) {
        for (RenderRegion region : regions.values()) {
            region.rebindTranslucentIbo(newTranslucentIboId);
        }
    }

    void enforceVramBudget(CameraState camera, long frameNumber, LongArrayList evictedSectionKeys) {
        if (vramBudgetBytes == Long.MAX_VALUE || regions.isEmpty()) {
            return;
        }
        long totalUsed = 0L;
        long totalCapacity = 0L;
        for (RenderRegion r : regions.values()) {
            totalUsed += r.getUsedVramBytes();
            totalCapacity += r.getCapacityVramBytes();
        }
        long highWater = (vramBudgetBytes * 9L) / 10L;
        long lowWater = (vramBudgetBytes * 8L) / 10L;
        if (totalUsed <= vramBudgetBytes && totalCapacity < highWater) {
            return;
        }

        List<RenderRegion> candidates = new ArrayList<>(regions.values());
        int camRx = Math.floorDiv(camera.chunkX(), EngineConstants.REGION_SIZE_X);
        int camRz = Math.floorDiv(camera.chunkZ(), EngineConstants.REGION_SIZE_Z);
        candidates.sort((a, b) -> {
            long frameCmp = Long.compare(a.lastUsedFrame, b.lastUsedFrame);
            if (frameCmp != 0) {
                return Long.compare(a.lastUsedFrame, b.lastUsedFrame);
            }
            long dxA = (long) a.regionX - camRx;
            long dzA = (long) a.regionZ - camRz;
            long dxB = (long) b.regionX - camRx;
            long dzB = (long) b.regionZ - camRz;
            long da = dxA * dxA + dzA * dzA;
            long db = dxB * dxB + dzB * dzB;
            return Long.compare(db, da);
        });

        for (RenderRegion r : candidates) {
            if (totalUsed <= vramBudgetBytes && totalCapacity <= lowWater) {
                break;
            }
            if (r.lastUsedFrame >= frameNumber - 2 || visibleRegions.contains(r)) {
                continue;
            }
            totalUsed -= r.getUsedVramBytes();
            totalCapacity -= r.getCapacityVramBytes();
            int beforeEvict = evictedSectionKeys.size();
            r.collectSectionKeys(evictedSectionKeys);
            for (int k = beforeEvict, end = evictedSectionKeys.size(); k < end; k++) {
                sectionVisibilityMasks.remove(evictedSectionKeys.getLong(k));
            }
            long key = RenderRegion.packRegionKeyFromRegionCoords(r.regionX, r.regionY, r.regionZ);
            regions.remove(key);
            visibleRegions.remove(r);
            if (cachedRegion == r) {
                cachedRegion = null;
                cachedRegionKey = Long.MIN_VALUE;
            }
            r.destroy();
        }
    }

    List<RenderRegion> getVisibleRegions() {
        return visibleRegions;
    }

    int getVisibleSectionCount() {
        return visibleSectionCount;
    }

    int getFrameVisiblePassMask() {
        return frameVisiblePassMask;
    }

    int getFailedAllocationsTotal() {
        return failedAllocationsTotal;
    }

    int getActiveRegionCount() {
        return regions.size();
    }

    int computeActiveSectionCount() {
        int activeSections = 0;
        for (RenderRegion r : regions.values()) {
            activeSections += r.getActiveSectionCount();
        }
        return activeSections;
    }

    long computeUsedVramBytes() {
        long vram = 0L;
        for (RenderRegion r : regions.values()) {
            vram += r.getUsedVramBytes();
        }
        return vram;
    }

    long computeCapacityVramBytes() {
        long vram = 0L;
        for (RenderRegion r : regions.values()) {
            vram += r.getCapacityVramBytes();
        }
        return vram;
    }

    long getVramBudgetBytes() {
        return vramBudgetBytes;
    }

    void destroy() {
        cachedRegion = null;
        cachedRegionKey = Long.MIN_VALUE;
        visibleRegions.clear();
        visibleSectionCount = 0;
        frameVisiblePassMask = 0;
        sectionVisibilityMasks.clear();
        for (RenderRegion r : regions.values()) {
            r.destroy();
        }
        regions.clear();
    }
}
