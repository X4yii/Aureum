package com.aureum.engine.backend.gl45;

import com.aureum.config.EngineConfig;
import com.aureum.engine.EngineConstants;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.engine.backend.gl45.gpudriven.GpuSectionTable;
import com.aureum.engine.culling.FrustumCuller;
import com.aureum.engine.culling.HierarchicalVisibilityCuller;
import com.aureum.engine.culling.SectionPosKey;
import com.aureum.engine.culling.SectionVisibility;
import com.aureum.features.animations.SmartAnimationTracker;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;

import java.util.ArrayList;
import java.util.List;

final class RegionStorageManager {
    private static final float REGION_PROTRUSION_MARGIN = 8.25f;

    private final Long2ObjectOpenHashMap<RenderRegion> regions = new Long2ObjectOpenHashMap<>(64);
    private final Long2LongOpenHashMap sectionVisibilityMasks = new Long2LongOpenHashMap(2048);
    private final List<RenderRegion> visibleRegions = new ArrayList<>(64);
    private final List<RenderRegion> regionsWithDeferredFrees = new ArrayList<>(32);
    private final java.util.Set<RenderRegion> deferredFreeRegionSet =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    private final List<RenderRegion> deferredDestroyRegions = new ArrayList<>(16);
    private final LongArrayList deferredDestroyFrames = new LongArrayList(16);
    private int frameRegionCreateCount = 0;
    private int frameVboGrowCount = 0;
    private int maxRegionCreatesPerFrame = EngineConfig.DEFAULT_REGION_CREATES_PER_FRAME;
    private int maxVboGrowsPerFrame = EngineConfig.DEFAULT_VBO_GROWS_PER_FRAME;
    private long vramMutationVersion = 0L;
    private long cachedRegionKey = Long.MIN_VALUE;
    private RenderRegion cachedRegion = null;
    private long vramBudgetBytes = Long.MAX_VALUE;
    private int visibleSectionCount = 0;
    private int frameVisiblePassMask = 0;
    private int failedAllocationsTotal = 0;
    private boolean gpuDrivenVisibleMode = false;

    RegionStorageManager() {
        sectionVisibilityMasks.defaultReturnValue(SectionVisibility.ALL_VISIBLE);
    }

    void setVramBudgetMb(int vramBudgetMb) {
        this.vramBudgetBytes = vramBudgetMb > 0 ? (long) vramBudgetMb * 1024L * 1024L : Long.MAX_VALUE;
        this.vramMutationVersion++;
    }

    void setHeavyOpLimits(int maxRegionCreates, int maxVboGrows) {
        this.maxRegionCreatesPerFrame = Math.max(EngineConfig.MIN_REGION_CREATES_PER_FRAME,
                Math.min(EngineConfig.MAX_REGION_CREATES_PER_FRAME, maxRegionCreates));
        this.maxVboGrowsPerFrame = Math.max(EngineConfig.MIN_VBO_GROWS_PER_FRAME,
                Math.min(EngineConfig.MAX_VBO_GROWS_PER_FRAME, maxVboGrows));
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

    void beginFrame() {
        frameRegionCreateCount = 0;
        frameVboGrowCount = 0;
    }

    int getFrameHeavyOpCount() {
        return frameRegionCreateCount + frameVboGrowCount;
    }

    int getFrameRegionCreateCount() {
        return frameRegionCreateCount;
    }

    int getFrameVboGrowCount() {
        return frameVboGrowCount;
    }

    boolean canAcceptMoreHeavyOps() {
        return frameRegionCreateCount < maxRegionCreatesPerFrame
                && frameVboGrowCount < maxVboGrowsPerFrame;
    }

    long getVramMutationVersion() {
        return vramMutationVersion;
    }

    void beginVisibleCollection() {
        for (int i = 0, n = visibleRegions.size(); i < n; i++) {
            RenderRegion r = visibleRegions.get(i);
            r.resetVisible();
            r.inVisibleList = false;
        }
        visibleRegions.clear();
        visibleSectionCount = 0;
        frameVisiblePassMask = 0;
        gpuDrivenVisibleMode = false;
    }

    private boolean removeFromVisibleRegions(RenderRegion region) {
        region.inVisibleList = false;
        return visibleRegions.remove(region);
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
        gpuDrivenVisibleMode = false;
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
            region.inVisibleList = true;
            visibleRegions.add(region);
        }
        if (region.visibleCount > prevRegionVis) {
            frameVisiblePassMask |= slot.passMask;
            visibleSectionCount++;
        }
        return slot.animatedSpriteIds;
    }

    void finishVisibleCollection(CameraState camera) {
        finishVisibleCollection(camera, true);
    }

    void finishVisibleCollection(CameraState camera, boolean sortSlots) {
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
            if (sortSlots) {
                r.sortVisibleSlots(camX, camY, camZ);
            }
        }
        if (rCount > 1) {
            visibleRegions.sort(REGION_DIST_COMPARATOR);
        }
    }

    void collectGpuDrivenVisibleRegions(
            FrustumCuller frustum,
            CameraState realCamera,
            CameraState originCamera,
            int renderDist,
            boolean circularEnabled,
            float effectiveFogEnd,
            long frameNumber
    ) {
        beginVisibleCollection();
        gpuDrivenVisibleMode = true;
        SmartAnimationTracker.beginVisibleCollection();
        if (regions.isEmpty() || frustum == null || realCamera == null || originCamera == null) {
            return;
        }
        double ox = originCamera.x();
        double oy = originCamera.y();
        double oz = originCamera.z();
        double rx = realCamera.x();
        double ry = realCamera.y();
        double rz = realCamera.z();

        int clampedDist = Math.max(1, Math.min(EngineConstants.MAX_RENDER_DISTANCE, renderDist));
        float maxDistBlocks = (clampedDist + 0.5f) * EngineConstants.SECTION_SIZE;
        float maxDistSq = maxDistBlocks * maxDistBlocks;
        boolean fogActive = Float.isFinite(effectiveFogEnd) && effectiveFogEnd > 0.0f;
        float fogMaxDist = fogActive ? (effectiveFogEnd + HierarchicalVisibilityCuller.FOG_CULL_PADDING) : Float.POSITIVE_INFINITY;
        float fogMaxDistSq = fogActive ? fogMaxDist * fogMaxDist : Float.POSITIVE_INFINITY;

        for (RenderRegion r : regions.values()) {
            int passMask = r.activePassMask;
            if (passMask == 0) {
                continue;
            }
            double minX = r.regionX * EngineConstants.REGION_BLOCKS_X;
            double minY = r.regionY * EngineConstants.REGION_BLOCKS_Y;
            double minZ = r.regionZ * EngineConstants.REGION_BLOCKS_Z;
            double maxX = minX + EngineConstants.REGION_BLOCKS_X;
            double maxY = minY + EngineConstants.REGION_BLOCKS_Y;
            double maxZ = minZ + EngineConstants.REGION_BLOCKS_Z;

            float fMinX = (float) (minX - ox) - REGION_PROTRUSION_MARGIN;
            float fMinY = (float) (minY - oy) - REGION_PROTRUSION_MARGIN;
            float fMinZ = (float) (minZ - oz) - REGION_PROTRUSION_MARGIN;
            float fMaxX = (float) (maxX - ox) + REGION_PROTRUSION_MARGIN;
            float fMaxY = (float) (maxY - oy) + REGION_PROTRUSION_MARGIN;
            float fMaxZ = (float) (maxZ - oz) + REGION_PROTRUSION_MARGIN;
            if (!frustum.isBoxVisible(fMinX, fMinY, fMinZ, fMaxX, fMaxY, fMaxZ)) {
                continue;
            }

            if (circularEnabled || fogActive) {
                double exMinX = minX - REGION_PROTRUSION_MARGIN;
                double exMinY = minY - REGION_PROTRUSION_MARGIN;
                double exMinZ = minZ - REGION_PROTRUSION_MARGIN;
                double exMaxX = maxX + REGION_PROTRUSION_MARGIN;
                double exMaxY = maxY + REGION_PROTRUSION_MARGIN;
                double exMaxZ = maxZ + REGION_PROTRUSION_MARGIN;
                double ecx = rx < exMinX ? exMinX : (rx > exMaxX ? exMaxX : rx);
                double ecy = ry < exMinY ? exMinY : (ry > exMaxY ? exMaxY : ry);
                double ecz = rz < exMinZ ? exMinZ : (rz > exMaxZ ? exMaxZ : rz);
                float edx = (float) (rx - ecx);
                float edy = (float) (ry - ecy);
                float edz = (float) (rz - ecz);
                if (circularEnabled && (edx * edx + edz * edz) > maxDistSq) {
                    continue;
                }
                if (fogActive && (edx * edx + edy * edy + edz * edz) > fogMaxDistSq) {
                    continue;
                }
            }

            double cx = rx < minX ? minX : (rx > maxX ? maxX : rx);
            double cy = ry < minY ? minY : (ry > maxY ? maxY : ry);
            double cz = rz < minZ ? minZ : (rz > maxZ ? maxZ : rz);
            float dx = (float) (rx - cx);
            float dy = (float) (ry - cy);
            float dz = (float) (rz - cz);
            r.sortDistSq = dx * dx + dy * dy + dz * dz;
            r.lastUsedFrame = frameNumber;
            r.inVisibleList = true;
            r.visiblePassMask = passMask;
            visibleRegions.add(r);
            frameVisiblePassMask |= passMask;
            visibleSectionCount += r.getActiveSectionCount();

            int[] spriteIds = r.getRegionAnimatedSpriteIds();
            if (spriteIds != null) {
                SmartAnimationTracker.markVisible(spriteIds);
            }
        }
        if (visibleRegions.size() > 1) {
            visibleRegions.sort(REGION_DIST_COMPARATOR);
        }
    }

    void syncAllToGpuSectionTable(GpuSectionTable gpuTable) {
        if (gpuTable == null) {
            return;
        }
        for (RenderRegion region : regions.values()) {
            region.syncToGpuSectionTable(gpuTable);
        }
    }

    void detachAllFromGpuSectionTable() {
        for (RenderRegion region : regions.values()) {
            region.detachGpuSectionTable();
        }
    }

    private static final java.util.Comparator<RenderRegion> REGION_DIST_COMPARATOR =
            (a, b) -> Float.compare(a.sortDistSq, b.sortDistSq);

    void uploadSection(
            int chunkX, int sectionY, int chunkZ,
            ChunkRenderBackend.SectionMeshData mesh,
            SharedIndexBuffer sharedIbo,
            StagingUploadBuffer stagingBuffer,
            int metaBufferId,
            int translucentIboId,
            long deferFrameId,
            boolean useDsa,
            GpuSectionTable gpuTable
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
                removeSectionGeometryOnly(regionKey, region, sectionKey, deferFrameId, gpuTable);
            }
            return;
        }
        if (region == null) {
            frameRegionCreateCount++;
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
            vramMutationVersion++;
        }
        long prevCap = region.getCapacityVramBytes();
        int prevVisible = region.visibleCount;
        if (!region.uploadSection(sectionKey, mesh, stagingBuffer, deferFrameId, gpuTable)) {
            failedAllocationsTotal++;
            if (region.isEmpty()) {
                regions.remove(regionKey);
                removeFromVisibleRegions(region);
                if (cachedRegion == region) {
                    cachedRegion = null;
                    cachedRegionKey = Long.MIN_VALUE;
                }
                deferDestroyRegion(region, deferFrameId);
                vramMutationVersion++;
                recomputeVisibleStats();
            } else if (region.hasPendingDeferredFrees()) {
                markDeferredFreeCandidate(region);
            }
            return;
        }
        region.lastUsedFrame = Math.max(region.lastUsedFrame, deferFrameId);
        if (region.getCapacityVramBytes() > prevCap) {
            frameVboGrowCount++;
            vramMutationVersion++;
        }
        if (region.hasPendingDeferredFrees()) {
            markDeferredFreeCandidate(region);
        }
        if (gpuDrivenVisibleMode && region.inVisibleList) {
            region.visiblePassMask = region.activePassMask;
            if (region.activePassMask == 0) {
                removeFromVisibleRegions(region);
            }
            recomputeVisibleStats();
        } else if (!gpuDrivenVisibleMode && region.visibleCount != prevVisible) {
            if (region.visibleCount == 0) {
                removeFromVisibleRegions(region);
            }
            recomputeVisibleStats();
        }
    }

    void removeSection(int chunkX, int sectionY, int chunkZ, long deferFrameId, GpuSectionTable gpuTable) {
        long sectionKey = SectionPosKey.packKey(chunkX, sectionY, chunkZ);
        sectionVisibilityMasks.remove(sectionKey);
        long regionKey = RenderRegion.packRegionKey(chunkX, sectionY, chunkZ);
        RenderRegion region = regions.get(regionKey);
        if (region == null) {
            return;
        }
        removeSectionGeometryOnly(regionKey, region, sectionKey, deferFrameId, gpuTable);
    }

    private void removeSectionGeometryOnly(
            long regionKey,
            RenderRegion region,
            long sectionKey,
            long deferFrameId,
            GpuSectionTable gpuTable
    ) {
        int prevVisible = region.visibleCount;
        boolean removed = region.removeSection(sectionKey, deferFrameId, gpuTable);
        if (removed && region.hasPendingDeferredFrees()) {
            markDeferredFreeCandidate(region);
        }
        if (removed) {
            vramMutationVersion++;
            if (gpuDrivenVisibleMode && region.inVisibleList) {
                region.visiblePassMask = region.activePassMask;
                if (region.activePassMask == 0) {
                    removeFromVisibleRegions(region);
                }
                recomputeVisibleStats();
            } else if (!gpuDrivenVisibleMode && region.visibleCount != prevVisible) {
                if (region.visibleCount == 0) {
                    removeFromVisibleRegions(region);
                }
                recomputeVisibleStats();
            }
        }
        if (region.isEmpty()) {
            regions.remove(regionKey);
            if (removeFromVisibleRegions(region)) {
                recomputeVisibleStats();
            }
            if (cachedRegion == region) {
                cachedRegion = null;
                cachedRegionKey = Long.MIN_VALUE;
            }
            deferDestroyRegion(region, deferFrameId);
            vramMutationVersion++;
        }
    }

    private void deferDestroyRegion(RenderRegion region, long deferFrameId) {
        deferredFreeRegionSet.remove(region);
        deferredDestroyRegions.add(region);
        deferredDestroyFrames.add(deferFrameId);
    }

    private void markDeferredFreeCandidate(RenderRegion region) {
        if (deferredFreeRegionSet.add(region)) {
            regionsWithDeferredFrees.add(region);
        }
    }

    private void recomputeVisibleStats() {
        int count = 0;
        int mask = 0;
        for (int i = 0, n = visibleRegions.size(); i < n; i++) {
            RenderRegion r = visibleRegions.get(i);
            count += gpuDrivenVisibleMode ? r.getActiveSectionCount() : r.visibleCount;
            mask |= r.visiblePassMask;
        }
        visibleSectionCount = count;
        frameVisiblePassMask = mask;
    }

    void flushDeferredFrees(long completedFrameId) {
        if (!deferredDestroyRegions.isEmpty()) {
            int writeIdx = 0;
            for (int i = 0, n = deferredDestroyRegions.size(); i < n; i++) {
                RenderRegion region = deferredDestroyRegions.get(i);
                long targetFrame = deferredDestroyFrames.getLong(i);
                if (targetFrame <= completedFrameId) {
                    region.destroy();
                    vramMutationVersion++;
                } else {
                    if (writeIdx != i) {
                        deferredDestroyRegions.set(writeIdx, region);
                        deferredDestroyFrames.set(writeIdx, targetFrame);
                    }
                    writeIdx++;
                }
            }
            if (writeIdx < deferredDestroyRegions.size()) {
                deferredDestroyRegions.subList(writeIdx, deferredDestroyRegions.size()).clear();
                deferredDestroyFrames.size(writeIdx);
            }
        }
        if (regionsWithDeferredFrees.isEmpty()) {
            return;
        }
        int writeIdx = 0;
        for (int i = 0, n = regionsWithDeferredFrees.size(); i < n; i++) {
            RenderRegion region = regionsWithDeferredFrees.get(i);
            if (!deferredFreeRegionSet.contains(region)) {
                continue;
            }
            region.flushDeferredFrees(completedFrameId);
            if (region.hasPendingDeferredFrees()) {
                regionsWithDeferredFrees.set(writeIdx++, region);
            } else {
                deferredFreeRegionSet.remove(region);
            }
        }
        if (writeIdx < regionsWithDeferredFrees.size()) {
            regionsWithDeferredFrees.subList(writeIdx, regionsWithDeferredFrees.size()).clear();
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

    void enforceVramBudget(
            CameraState camera,
            long frameNumber,
            LongArrayList evictedSectionKeys,
            GpuSectionTable gpuTable
    ) {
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
            int frameCmp = Long.compare(a.lastUsedFrame, b.lastUsedFrame);
            if (frameCmp != 0) {
                return frameCmp;
            }
            long dxA = (long) a.regionX - camRx;
            long dzA = (long) a.regionZ - camRz;
            long dxB = (long) b.regionX - camRx;
            long dzB = (long) b.regionZ - camRz;
            long da = dxA * dxA + dzA * dzA;
            long db = dxB * dxB + dzB * dzB;
            return Long.compare(db, da);
        });

        for (int pass = 0; pass < 2; pass++) {
            boolean skipRecent = (pass == 0);
            for (RenderRegion r : candidates) {
                if (totalUsed <= vramBudgetBytes && totalCapacity <= lowWater) {
                    return;
                }
                if (r.inVisibleList && (gpuDrivenVisibleMode ? r.activePassMask != 0 : r.visibleCount > 0)) {
                    continue;
                }
                if (skipRecent && r.lastUsedFrame >= frameNumber - 2) {
                    continue;
                }
                long key = RenderRegion.packRegionKeyFromRegionCoords(r.regionX, r.regionY, r.regionZ);
                if (regions.get(key) != r) {
                    continue;
                }
                totalUsed -= r.getUsedVramBytes();
                totalCapacity -= r.getCapacityVramBytes();
                int beforeEvict = evictedSectionKeys.size();
                r.collectSectionKeys(evictedSectionKeys);
                for (int k = beforeEvict, end = evictedSectionKeys.size(); k < end; k++) {
                    sectionVisibilityMasks.remove(evictedSectionKeys.getLong(k));
                }
                r.freeGpuRecords(gpuTable, frameNumber);
                regions.remove(key);
                removeFromVisibleRegions(r);
                if (cachedRegion == r) {
                    cachedRegion = null;
                    cachedRegionKey = Long.MIN_VALUE;
                }
                deferDestroyRegion(r, frameNumber);
                vramMutationVersion++;
            }
            if (totalUsed <= vramBudgetBytes && totalCapacity < highWater) {
                return;
            }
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
        for (int i = 0, n = visibleRegions.size(); i < n; i++) {
            visibleRegions.get(i).inVisibleList = false;
        }
        visibleRegions.clear();
        visibleSectionCount = 0;
        frameVisiblePassMask = 0;
        gpuDrivenVisibleMode = false;
        sectionVisibilityMasks.clear();
        for (RenderRegion r : regions.values()) {
            r.destroy();
        }
        regions.clear();
        for (int i = 0, n = deferredDestroyRegions.size(); i < n; i++) {
            deferredDestroyRegions.get(i).destroy();
        }
        deferredDestroyRegions.clear();
        deferredDestroyFrames.clear();
        regionsWithDeferredFrees.clear();
        deferredFreeRegionSet.clear();
        vramMutationVersion++;
    }
}
