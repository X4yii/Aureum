package com.aureum.engine;

import com.aureum.debug.ChunkLoadMetrics;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.engine.culling.SectionPosKey;
import com.aureum.engine.meshing.ChunkMeshingPipeline;
import it.unimi.dsi.fastutil.longs.Long2IntFunction;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

public final class ChunkStreamingCoordinator {
    private final ChunkLoadScheduler loadScheduler = new ChunkLoadScheduler();
    private final LongOpenHashSet scheduledSections = new LongOpenHashSet(4096);
    private final LongOpenHashSet dirtySections = new LongOpenHashSet(512);
    private final LongOpenHashSet neighborDirtySections = new LongOpenHashSet(512);
    private final LongOpenHashSet vramEvictedSections = new LongOpenHashSet(256);
    private final LongOpenHashSet loadedFullChunks = new LongOpenHashSet(1024);
    private final Long2IntOpenHashMap sectionVersions = new Long2IntOpenHashMap(4096);
    private final Long2IntFunction versionLookup = sectionVersions::get;

    private int globalVersionCounter = 0;
    private int dirtyRetryCooldown = 0;
    private int minPendingRing = 0;
    private int watchdogFrameCounter = 0;
    private int chunkPacketDepth = 0;
    private int lastDiscoveredCx = Integer.MIN_VALUE;
    private int lastDiscoveredCz = Integer.MIN_VALUE;
    private int lastDiscoveredRd = -1;
    private boolean radialDiscoveryPending = true;
    private boolean vramDiscoveryPaused = false;
    private boolean lastDrainRemovedSection = false;
    private boolean foundUnscheduledFlag = false;
    private boolean sawUninitializedFlag = false;

    public ChunkStreamingCoordinator() {
        sectionVersions.defaultReturnValue(0);
    }

    private static long packChunkCol(int cx, int cz) {
        return (((long) cx) << 32) | (cz & 0xFFFFFFFFL);
    }

    public static boolean isFullChunkRange(int minX, int minZ, int spanX, int spanY, int spanZ) {
        if (spanY < 254 || spanY > 258) {
            return false;
        }
        boolean exact = (minX & 15) == 0 && (minZ & 15) == 0
                && spanX >= 15 && spanX <= 16
                && spanZ >= 15 && spanZ <= 16;
        if (exact) {
            return true;
        }
        return (minX & 15) == 15 && (minZ & 15) == 15 && spanX == 17 && spanZ == 17;
    }

    public void reset() {
        scheduledSections.clear();
        dirtySections.clear();
        neighborDirtySections.clear();
        vramEvictedSections.clear();
        loadedFullChunks.clear();
        sectionVersions.clear();
        dirtyRetryCooldown = 0;
        minPendingRing = 0;
        watchdogFrameCounter = 0;
        chunkPacketDepth = 0;
        lastDiscoveredCx = Integer.MIN_VALUE;
        lastDiscoveredCz = Integer.MIN_VALUE;
        lastDiscoveredRd = -1;
        radialDiscoveryPending = true;
        vramDiscoveryPaused = false;
        lastDrainRemovedSection = false;
    }

    public void beginChunkPacketScope() {
        chunkPacketDepth++;
    }

    public void endChunkPacketScope() {
        if (chunkPacketDepth > 0) {
            chunkPacketDepth--;
        }
    }

    public boolean isInChunkPacketScope() {
        return chunkPacketDepth > 0;
    }

    public static boolean isSectionChunkLoaded(WorldClient world, long key) {
        if (world == null) {
            return false;
        }
        int cx = SectionPosKey.unpackChunkX(key);
        int cz = SectionPosKey.unpackChunkZ(key);
        Chunk c = world.getChunkProvider().getLoadedChunk(cx, cz);
        return c != null && !c.isEmpty();
    }

    public Long2IntFunction getSectionVersions() {
        return versionLookup;
    }

    public boolean didLastDrainRemoveSection() {
        return lastDrainRemovedSection;
    }

    public boolean hasPendingWork() {
        return !dirtySections.isEmpty()
                || !neighborDirtySections.isEmpty()
                || (radialDiscoveryPending && !vramDiscoveryPaused);
    }

    public boolean isRadialDiscoveryPending() {
        return radialDiscoveryPending;
    }

    public boolean isVramDiscoveryPaused() {
        return vramDiscoveryPaused;
    }

    public boolean shouldDeferNeighborDirty() {
        return radialDiscoveryPending && !vramDiscoveryPaused;
    }

    public int getDirtyQueueSize() {
        return dirtySections.size();
    }

    public int getNeighborDirtyQueueSize() {
        return neighborDirtySections.size();
    }

    public void markBlockRangeDirty(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        markBlockRangeDirty(null, minX, minY, minZ, maxX, maxY, maxZ);
    }

    public void markBlockRangeDirty(WorldClient world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        if (minX > maxX || minY > maxY || minZ > maxZ) {
            return;
        }
        long spanX = (long) maxX - (long) minX;
        long spanY = (long) maxY - (long) minY;
        long spanZ = (long) maxZ - (long) minZ;
        if (spanX <= 17L && spanY <= 258L && spanZ <= 17L
                && isFullChunkRange(minX, minZ, (int) spanX, (int) spanY, (int) spanZ)) {
            if (chunkPacketDepth > 0) {
                return;
            }
            handleFullChunkRangeUpdate(world, minX, minZ, (int) spanX, (int) spanZ);
            return;
        }

        int minCx = minX >> 4;
        int maxCx = maxX >> 4;
        int minSy = Math.max(0, minY >> 4);
        int maxSy = Math.min(EngineConstants.WORLD_SECTIONS_Y - 1, maxY >> 4);
        int minCz = minZ >> 4;
        int maxCz = maxZ >> 4;
        var provider = world != null ? world.getChunkProvider() : null;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                Chunk c = null;
                ExtendedBlockStorage[] storages = null;
                if (provider != null) {
                    c = provider.getLoadedChunk(cx, cz);
                    if (c == null || c.isEmpty()) {
                        continue;
                    }
                    storages = c.getBlockStorageArray();
                }
                for (int sy = minSy; sy <= maxSy; sy++) {
                    long key = SectionPosKey.packKey(cx, sy, cz);
                    boolean wasScheduled = scheduledSections.contains(key);
                    if (storages != null && !wasScheduled) {
                        ExtendedBlockStorage ebs = storages[sy];
                        if (ebs == null || ebs.isEmpty()) {
                            continue;
                        }
                    }
                    scheduledSections.remove(key);
                    neighborDirtySections.remove(key);
                    vramEvictedSections.remove(key);
                    dirtySections.add(key);
                }
            }
        }

        int nMinCx = (minX - 1) >> 4;
        int nMaxCx = (maxX + 1) >> 4;
        int nMinSy = Math.max(0, (minY - 1) >> 4);
        int nMaxSy = Math.min(EngineConstants.WORLD_SECTIONS_Y - 1, (maxY + 1) >> 4);
        int nMinCz = (minZ - 1) >> 4;
        int nMaxCz = (maxZ + 1) >> 4;
        for (int cx = nMinCx; cx <= nMaxCx; cx++) {
            for (int sy = nMinSy; sy <= nMaxSy; sy++) {
                for (int cz = nMinCz; cz <= nMaxCz; cz++) {
                    if (cx >= minCx && cx <= maxCx && sy >= minSy && sy <= maxSy && cz >= minCz && cz <= maxCz) {
                        continue;
                    }
                    markNeighborSectionIfScheduled(cx, sy, cz);
                }
            }
        }

        dirtyRetryCooldown = 0;
    }

    private void handleFullChunkRangeUpdate(WorldClient world, int minX, int minZ, int spanX, int spanZ) {
        int centerCx = spanX == 17 ? ((minX + 1) >> 4) : (minX >> 4);
        int centerCz = spanZ == 17 ? ((minZ + 1) >> 4) : (minZ >> 4);
        ExtendedBlockStorage[] centerStorages = null;
        if (world != null) {
            Chunk c = world.getChunkProvider().getLoadedChunk(centerCx, centerCz);
            if (c != null && !c.isEmpty()) {
                centerStorages = c.getBlockStorageArray();
            }
        }
        for (int sy = 0; sy < EngineConstants.WORLD_SECTIONS_Y; sy++) {
            long centerKey = SectionPosKey.packKey(centerCx, sy, centerCz);
            boolean wasCenterScheduled = scheduledSections.contains(centerKey);
            boolean centerHasBlocks = centerStorages != null && centerStorages[sy] != null && !centerStorages[sy].isEmpty();
            if (!wasCenterScheduled && centerHasBlocks) {
                vramEvictedSections.remove(centerKey);
                neighborDirtySections.remove(centerKey);
                dirtySections.add(centerKey);
            } else if (wasCenterScheduled && !dirtySections.contains(centerKey)) {
                neighborDirtySections.add(centerKey);
            }
            if (centerStorages != null && !wasCenterScheduled && !hasNonEmptyNear(centerStorages, sy)) {
                continue;
            }
            markNeighborSectionIfScheduled(centerCx - 1, sy, centerCz);
            markNeighborSectionIfScheduled(centerCx + 1, sy, centerCz);
            markNeighborSectionIfScheduled(centerCx, sy, centerCz - 1);
            markNeighborSectionIfScheduled(centerCx, sy, centerCz + 1);
        }
    }

    private static boolean hasNonEmptyNear(ExtendedBlockStorage[] storages, int sy) {
        ExtendedBlockStorage ebs = storages[sy];
        if (ebs != null && !ebs.isEmpty()) {
            return true;
        }
        if (sy > 0 && storages[sy - 1] != null && !storages[sy - 1].isEmpty()) {
            return true;
        }
        return sy + 1 < EngineConstants.WORLD_SECTIONS_Y
                && storages[sy + 1] != null && !storages[sy + 1].isEmpty();
    }

    private void markNeighborSectionIfScheduled(int cx, int sy, int cz) {
        long nKey = SectionPosKey.packKey(cx, sy, cz);
        if (scheduledSections.contains(nKey) && !dirtySections.contains(nKey)) {
            neighborDirtySections.add(nKey);
        }
    }

    public void markLightUpdate(int x, int y, int z) {
        markLightUpdate(null, x, y, z);
    }

    public void markLightUpdate(WorldClient world, int x, int y, int z) {
        int cx = x >> 4;
        int sy = y >> 4;
        int cz = z >> 4;
        if (sy >= 0 && sy < EngineConstants.WORLD_SECTIONS_Y) {
            long key = SectionPosKey.packKey(cx, sy, cz);
            if ((world == null || scheduledSections.contains(key)) && !dirtySections.contains(key)) {
                neighborDirtySections.add(key);
            }
        }
        int lx = x & 15;
        int ly = y & 15;
        int lz = z & 15;
        int minDx = lx == 0 ? -1 : 0;
        int maxDx = lx == 15 ? 1 : 0;
        int minDy = ly == 0 ? -1 : 0;
        int maxDy = ly == 15 ? 1 : 0;
        int minDz = lz == 0 ? -1 : 0;
        int maxDz = lz == 15 ? 1 : 0;
        for (int dy = minDy; dy <= maxDy; dy++) {
            int nsy = sy + dy;
            if (nsy < 0 || nsy >= EngineConstants.WORLD_SECTIONS_Y) {
                continue;
            }
            for (int dz = minDz; dz <= maxDz; dz++) {
                for (int dx = minDx; dx <= maxDx; dx++) {
                    if (dx == 0 && dy == 0 && dz == 0) {
                        continue;
                    }
                    markNeighborSectionIfScheduled(cx + dx, nsy, cz + dz);
                }
            }
        }
        dirtyRetryCooldown = 0;
    }

    public void markSectionDirty(int chunkX, int sectionY, int chunkZ) {
        if (sectionY < 0 || sectionY >= EngineConstants.WORLD_SECTIONS_Y) {
            return;
        }
        long key = SectionPosKey.packKey(chunkX, sectionY, chunkZ);
        neighborDirtySections.remove(key);
        vramEvictedSections.remove(key);
        dirtySections.add(key);
        dirtyRetryCooldown = 0;
    }

    public void onChunkLoaded(WorldClient world, int chunkX, int chunkZ) {
        onChunkLoaded(world, null, null, chunkX, chunkZ, true);
    }

    public void onChunkLoaded(WorldClient world, int chunkX, int chunkZ, boolean fullChunk) {
        onChunkLoaded(world, null, null, chunkX, chunkZ, fullChunk);
    }

    public boolean onChunkLoaded(
            WorldClient world,
            ChunkMeshingPipeline pipeline,
            ChunkRenderBackend backend,
            int chunkX,
            int chunkZ,
            boolean fullChunk
    ) {
        ExtendedBlockStorage[] storages = null;
        if (world != null) {
            Chunk c = world.getChunkProvider().getLoadedChunk(chunkX, chunkZ);
            if (c != null && !c.isEmpty()) {
                storages = c.getBlockStorageArray();
            }
        }

        boolean removedAnyGeometry = false;
        if (fullChunk) {
            loadedFullChunks.add(packChunkCol(chunkX, chunkZ));
            for (int sy = 0; sy < EngineConstants.WORLD_SECTIONS_Y; sy++) {
                long key = SectionPosKey.packKey(chunkX, sy, chunkZ);
                boolean wasScheduled = scheduledSections.remove(key);
                neighborDirtySections.remove(key);
                vramEvictedSections.remove(key);
                boolean isEmpty = storages != null && (storages[sy] == null || storages[sy].isEmpty());
                if (isEmpty) {
                    dirtySections.remove(key);
                    sectionVersions.remove(key);
                    if (wasScheduled) {
                        if (pipeline != null) {
                            pipeline.invalidateSection(key);
                        }
                        if (backend != null) {
                            backend.removeSection(chunkX, sy, chunkZ);
                        }
                        removedAnyGeometry = true;
                    }
                }
                if (storages == null || wasScheduled || hasNonEmptyNear(storages, sy)) {
                    markNeighborSectionIfScheduled(chunkX - 1, sy, chunkZ);
                    markNeighborSectionIfScheduled(chunkX + 1, sy, chunkZ);
                    markNeighborSectionIfScheduled(chunkX, sy, chunkZ - 1);
                    markNeighborSectionIfScheduled(chunkX, sy, chunkZ + 1);
                }
            }
        } else {
            for (int sy = 0; sy < EngineConstants.WORLD_SECTIONS_Y; sy++) {
                long key = SectionPosKey.packKey(chunkX, sy, chunkZ);
                boolean wasScheduled = scheduledSections.contains(key);
                boolean isEmpty = storages != null && (storages[sy] == null || storages[sy].isEmpty());
                if (isEmpty) {
                    if (wasScheduled) {
                        scheduledSections.remove(key);
                        dirtySections.remove(key);
                        neighborDirtySections.remove(key);
                        sectionVersions.remove(key);
                        if (pipeline != null) {
                            pipeline.invalidateSection(key);
                        }
                        if (backend != null) {
                            backend.removeSection(chunkX, sy, chunkZ);
                        }
                        removedAnyGeometry = true;
                    }
                } else {
                    vramEvictedSections.remove(key);
                    if (!wasScheduled) {
                        neighborDirtySections.remove(key);
                        dirtySections.add(key);
                    } else if (!dirtySections.contains(key)) {
                        neighborDirtySections.add(key);
                    }
                }
                if (storages == null || wasScheduled || hasNonEmptyNear(storages, sy)) {
                    markNeighborSectionIfScheduled(chunkX - 1, sy, chunkZ);
                    markNeighborSectionIfScheduled(chunkX + 1, sy, chunkZ);
                    markNeighborSectionIfScheduled(chunkX, sy, chunkZ - 1);
                    markNeighborSectionIfScheduled(chunkX, sy, chunkZ + 1);
                }
            }
        }

        dirtyRetryCooldown = 0;
        if (lastDiscoveredCx != Integer.MIN_VALUE) {
            int ring = ChunkLoadScheduler.chunkRing(chunkX, chunkZ, lastDiscoveredCx, lastDiscoveredCz);
            int wakeRing = Math.max(0, ring - 1);
            if (wakeRing < minPendingRing) {
                minPendingRing = wakeRing;
            }
        }
        if (fullChunk) {
            radialDiscoveryPending = true;
        }
        return removedAnyGeometry;
    }

    public void onChunkUnloaded(ChunkMeshingPipeline pipeline, ChunkRenderBackend backend, int chunkX, int chunkZ) {
        loadedFullChunks.remove(packChunkCol(chunkX, chunkZ));
        for (int sy = 0; sy < EngineConstants.WORLD_SECTIONS_Y; sy++) {
            long key = SectionPosKey.packKey(chunkX, sy, chunkZ);
            scheduledSections.remove(key);
            dirtySections.remove(key);
            neighborDirtySections.remove(key);
            vramEvictedSections.remove(key);
            sectionVersions.remove(key);
            pipeline.invalidateSection(key);
            backend.removeSection(chunkX, sy, chunkZ);
        }
    }

    public void onEvictedKeys(ChunkMeshingPipeline pipeline, LongArrayList evictedKeys) {
        for (int i = 0, n = evictedKeys.size(); i < n; i++) {
            long k = evictedKeys.getLong(i);
            scheduledSections.remove(k);
            dirtySections.remove(k);
            neighborDirtySections.remove(k);
            sectionVersions.remove(k);
            vramEvictedSections.add(k);
            pipeline.invalidateSection(k);
        }
        vramDiscoveryPaused = true;
    }

    public void drainDirty(WorldClient world, ChunkMeshingPipeline pipeline, ChunkRenderBackend backend,
                           long deadline, double camX, double camY, double camZ) {
        boolean dirtyRemain = drainUrgentDirty(world, pipeline, backend, deadline, camX, camY, camZ);
        if (!dirtyRemain && System.nanoTime() < deadline) {
            drainNeighborDirty(world, pipeline, backend, deadline, camX, camY, camZ);
        }
    }

    public boolean drainUrgentDirty(WorldClient world, ChunkMeshingPipeline pipeline, ChunkRenderBackend backend,
                                    long deadline, double camX, double camY, double camZ) {
        lastDrainRemovedSection = false;
        if (!dirtySections.isEmpty() && dirtyRetryCooldown <= 0) {
            boolean dirtyRemain = drainSectionQueue(world, pipeline, backend, dirtySections, deadline, camX, camY, camZ, true);
            if (!dirtySections.isEmpty() && !dirtyRemain) {
                dirtyRetryCooldown = 10;
            }
            return dirtyRemain;
        } else if (dirtyRetryCooldown > 0) {
            dirtyRetryCooldown--;
        }
        return false;
    }

    public void drainNeighborDirty(WorldClient world, ChunkMeshingPipeline pipeline, ChunkRenderBackend backend,
                                   long deadline, double camX, double camY, double camZ) {
        if (!neighborDirtySections.isEmpty()) {
            drainSectionQueue(world, pipeline, backend, neighborDirtySections, deadline, camX, camY, camZ, false);
        }
    }

    public void discoverRadialSections(
            WorldClient world,
            ChunkMeshingPipeline pipeline,
            CameraState realCamera,
            int renderDist,
            long deadline,
            long vramCapacityBytes,
            long vramBudgetBytes
    ) {
        boolean cameraChunkMoved = realCamera.chunkX() != lastDiscoveredCx
                || realCamera.chunkZ() != lastDiscoveredCz
                || renderDist != lastDiscoveredRd;
        if (vramBudgetBytes > 0L && vramBudgetBytes < Long.MAX_VALUE) {
            long highWater = (vramBudgetBytes * 9L) / 10L;
            long lowWater = (vramBudgetBytes * 8L) / 10L;
            if (vramCapacityBytes >= highWater) {
                vramDiscoveryPaused = true;
            } else if (vramDiscoveryPaused && vramCapacityBytes <= lowWater) {
                vramDiscoveryPaused = false;
                vramEvictedSections.clear();
                radialDiscoveryPending = true;
            }
        } else if (vramDiscoveryPaused) {
            vramDiscoveryPaused = false;
            vramEvictedSections.clear();
            radialDiscoveryPending = true;
        }
        if (cameraChunkMoved) {
            radialDiscoveryPending = true;
            minPendingRing = 0;
            pipeline.purgeOutOfRangeTasks(realCamera.chunkX(), realCamera.chunkZ(), renderDist + 1, key -> {
                scheduledSections.remove(key);
                sectionVersions.remove(key);
            });
            if (!vramDiscoveryPaused) {
                vramEvictedSections.clear();
            }
        }
        if (vramDiscoveryPaused) {
            return;
        }
        if (!radialDiscoveryPending && ((watchdogFrameCounter++ & 15) == 0)) {
            int missingRing = findLowestUnscheduledRing(world, realCamera.chunkX(), realCamera.chunkZ(), renderDist);
            if (missingRing >= 0) {
                minPendingRing = Math.min(minPendingRing, missingRing);
                radialDiscoveryPending = true;
            }
        }
        if (radialDiscoveryPending) {
            lastDiscoveredCx = realCamera.chunkX();
            lastDiscoveredCz = realCamera.chunkZ();
            lastDiscoveredRd = renderDist;
            radialDiscoveryPending = scheduleRadialSections(
                    world, pipeline, deadline,
                    realCamera.chunkX(), realCamera.chunkZ(), renderDist,
                    realCamera.x(), realCamera.y(), realCamera.z(),
                    realCamera.yaw(), realCamera.pitch());
        }
    }

    private int nextSectionVersion(long key) {
        int next = ++globalVersionCounter;
        if (next <= 0) {
            globalVersionCounter = 1;
            next = 1;
        }
        sectionVersions.put(key, next);
        return next;
    }

    private boolean drainSectionQueue(
            WorldClient world,
            ChunkMeshingPipeline pipeline,
            ChunkRenderBackend backend,
            LongOpenHashSet queue,
            long deadline,
            double camX, double camY, double camZ,
            boolean urgent
    ) {
        if (queue.isEmpty()) {
            return false;
        }
        int maxPending = pipeline.getMaxPendingTasks();
        if (pipeline.getPendingTaskCount() >= maxPending) {
            return true;
        }
        var provider = world.getChunkProvider();
        int camCx = ((int) Math.floor(camX)) >> 4;
        int camCz = ((int) Math.floor(camZ)) >> 4;
        loadScheduler.clear();
        var it = queue.iterator();
        while (it.hasNext()) {
            long key = it.nextLong();
            int cx = SectionPosKey.unpackChunkX(key);
            int cz = SectionPosKey.unpackChunkZ(key);
            Chunk c = provider.getLoadedChunk(cx, cz);
            if (c == null || c.isEmpty()) {
                it.remove();
                continue;
            }
            int sy = SectionPosKey.unpackSectionY(key);
            int r = ChunkLoadScheduler.chunkRing(cx, cz, camCx, camCz);
            double dx = ((cx << 4) + 8.0) - camX;
            double dy = ((sy << 4) + 8.0) - camY;
            double dz = ((cz << 4) + 8.0) - camZ;
            loadScheduler.addCandidate(key, ChunkLoadScheduler.computeRingDistanceScore(r, dx * dx + dy * dy + dz * dz));
        }
        if (loadScheduler.size() == 0) {
            return false;
        }
        loadScheduler.sortByScoreAscending();
        int scheduled = 0;

        for (int i = 0, n = loadScheduler.size(); i < n; i++) {
            if ((i > 0 && System.nanoTime() >= deadline) || pipeline.getPendingTaskCount() >= maxPending) {
                return true;
            }
            long key = loadScheduler.getSortedKey(i);
            int cx = SectionPosKey.unpackChunkX(key);
            int sy = SectionPosKey.unpackSectionY(key);
            int cz = SectionPosKey.unpackChunkZ(key);
            Chunk c = provider.getLoadedChunk(cx, cz);
            queue.remove(key);
            if (c == null || c.isEmpty()) {
                continue;
            }
            ExtendedBlockStorage ebs = (sy >= 0 && sy < EngineConstants.WORLD_SECTIONS_Y) ? c.getBlockStorageArray()[sy] : null;
            if (ebs == null || ebs.isEmpty()) {
                scheduledSections.remove(key);
                sectionVersions.remove(key);
                pipeline.invalidateSection(key);
                backend.removeSection(cx, sy, cz);
                lastDrainRemovedSection = true;
                continue;
            }
            int version = nextSectionVersion(key);
            scheduledSections.add(key);
            boolean localUrgent = urgent && ChunkLoadScheduler.chunkRing(cx, cz, camCx, camCz) <= 2;
            double taskScore = urgent
                    ? loadScheduler.getSortedScore(i)
                    : (loadScheduler.getSortedScore(i) + ChunkLoadScheduler.NEIGHBOR_SCORE_PENALTY);
            pipeline.scheduleSection(world, cx, sy, cz, taskScore, version, localUrgent);
            ChunkLoadMetrics.getInstance().recordSectionScheduled();
            scheduled++;
        }
        return scheduled > 0 && !queue.isEmpty();
    }

    private int findLowestUnscheduledRing(WorldClient world, int camCx, int camCz, int renderDist) {
        var provider = world.getChunkProvider();
        for (int r = 0; r <= renderDist; r++) {
            foundUnscheduledFlag = false;
            ChunkLoadScheduler.forEachRingChunk(camCx, camCz, r, (cx, cz) -> {
                Chunk c = provider.getLoadedChunk(cx, cz);
                if (c == null || c.isEmpty()) {
                    return true;
                }
                ExtendedBlockStorage[] storages = c.getBlockStorageArray();
                for (int sy = 0; sy < EngineConstants.WORLD_SECTIONS_Y; sy++) {
                    ExtendedBlockStorage ebs = storages[sy];
                    if (ebs != null && !ebs.isEmpty()) {
                        long key = SectionPosKey.packKey(cx, sy, cz);
                        if (!scheduledSections.contains(key) && !vramEvictedSections.contains(key)) {
                            foundUnscheduledFlag = true;
                            return false;
                        }
                    }
                }
                return true;
            });
            if (foundUnscheduledFlag) {
                return r;
            }
        }
        return -1;
    }

    private boolean scheduleRadialSections(
            WorldClient world,
            ChunkMeshingPipeline pipeline,
            long deadline,
            int camCx, int camCz,
            int renderDist,
            double camX, double camY, double camZ,
            float yaw, float pitch
    ) {
        int maxPending = pipeline.getMaxPendingTasks();
        if (pipeline.getPendingTaskCount() >= maxPending) {
            return true;
        }

        double[] look = ChunkLoadScheduler.lookVectorFromAngles(yaw, pitch);
        var provider = world.getChunkProvider();
        int startRing = Math.max(0, Math.min(renderDist, minPendingRing));
        boolean anyUninitialized = false;

        for (int r = startRing; r <= renderDist; r++) {
            final int ring = r;
            loadScheduler.clear();
            sawUninitializedFlag = false;
            ChunkLoadScheduler.forEachRingChunk(camCx, camCz, ring, (cx, cz) -> {
                Chunk c = provider.getLoadedChunk(cx, cz);
                if (c == null || c.isEmpty()) {
                    return true;
                }
                ExtendedBlockStorage[] storages = c.getBlockStorageArray();
                boolean anyInit = false;
                for (int sy = 0; sy < EngineConstants.WORLD_SECTIONS_Y; sy++) {
                    if (storages[sy] != null) {
                        anyInit = true;
                        break;
                    }
                }
                if (!anyInit) {
                    if (!loadedFullChunks.contains(packChunkCol(cx, cz))) {
                        sawUninitializedFlag = true;
                    }
                    return true;
                }
                for (int sy = 0; sy < EngineConstants.WORLD_SECTIONS_Y; sy++) {
                    ExtendedBlockStorage ebs = storages[sy];
                    if (ebs == null || ebs.isEmpty()) {
                        continue;
                    }
                    long key = SectionPosKey.packKey(cx, sy, cz);
                    if (scheduledSections.contains(key) || vramEvictedSections.contains(key)) {
                        continue;
                    }
                    double score = ChunkLoadScheduler.computeRingPriorityScore(
                            ring, camX, camY, camZ, look[0], look[1], look[2], cx, sy, cz);
                    loadScheduler.addCandidate(key, score);
                }
                return true;
            });

            if (sawUninitializedFlag) {
                anyUninitialized = true;
            }
            if (loadScheduler.size() == 0) {
                if (!sawUninitializedFlag) {
                    minPendingRing = ring + 1;
                }
                continue;
            }
            loadScheduler.sortByScoreAscending();

            for (int i = 0, n = loadScheduler.size(); i < n; i++) {
                if (pipeline.getPendingTaskCount() >= maxPending || (i > 0 && System.nanoTime() >= deadline)) {
                    minPendingRing = ring;
                    return true;
                }
                long key = loadScheduler.getSortedKey(i);
                int cx = SectionPosKey.unpackChunkX(key);
                int sy = SectionPosKey.unpackSectionY(key);
                int cz = SectionPosKey.unpackChunkZ(key);
                int version = nextSectionVersion(key);
                scheduledSections.add(key);
                neighborDirtySections.remove(key);
                pipeline.scheduleSection(world, cx, sy, cz, loadScheduler.getSortedScore(i), version, false);
                ChunkLoadMetrics.getInstance().recordSectionScheduled();
            }
            if (!sawUninitializedFlag) {
                minPendingRing = ring + 1;
            }
        }
        return anyUninitialized;
    }
}
