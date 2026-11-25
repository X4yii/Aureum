package com.aureum.engine;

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
    private final Long2IntOpenHashMap sectionVersions = new Long2IntOpenHashMap(4096);
    private final Long2IntFunction versionLookup = sectionVersions::get;

    private int globalVersionCounter = 0;
    private int dirtyRetryCooldown = 0;
    private int borderWatchdogCursor = 0;
    private int radialScanCursor = 0;
    private int watchdogFrameCounter = 0;
    private int lastDiscoveredCx = Integer.MIN_VALUE;
    private int lastDiscoveredCz = Integer.MIN_VALUE;
    private int lastDiscoveredRd = -1;
    private boolean radialDiscoveryPending = true;
    private boolean vramDiscoveryPaused = false;
    private boolean lastDrainRemovedSection = false;
    private boolean foundUnscheduledFlag = false;
    private boolean sawUninitializedFlag = false;
    private boolean hitCandidateLimitFlag = false;

    public ChunkStreamingCoordinator() {
        sectionVersions.defaultReturnValue(0);
    }

    public void reset() {
        scheduledSections.clear();
        dirtySections.clear();
        neighborDirtySections.clear();
        vramEvictedSections.clear();
        sectionVersions.clear();
        dirtyRetryCooldown = 0;
        borderWatchdogCursor = 0;
        radialScanCursor = 0;
        watchdogFrameCounter = 0;
        lastDiscoveredCx = Integer.MIN_VALUE;
        lastDiscoveredCz = Integer.MIN_VALUE;
        lastDiscoveredRd = -1;
        radialDiscoveryPending = true;
        vramDiscoveryPaused = false;
        lastDrainRemovedSection = false;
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

    public void markBlockRangeDirty(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        int spanX = maxX - minX;
        int spanY = maxY - minY;
        int spanZ = maxZ - minZ;
        if ((minX & 15) == 0 && (minZ & 15) == 0 && spanX >= 15 && spanX <= 16 && spanZ >= 15 && spanZ <= 16 && spanY >= 254) {
            handleFullChunkRangeUpdate(minX, minZ, maxX, maxZ);
            return;
        }

        int minCx = minX >> 4;
        int maxCx = maxX >> 4;
        int minSy = Math.max(0, minY >> 4);
        int maxSy = Math.min(EngineConstants.WORLD_SECTIONS_Y - 1, maxY >> 4);
        int minCz = minZ >> 4;
        int maxCz = maxZ >> 4;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int sy = minSy; sy <= maxSy; sy++) {
                for (int cz = minCz; cz <= maxCz; cz++) {
                    long key = SectionPosKey.packKey(cx, sy, cz);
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
        radialDiscoveryPending = true;
    }

    private void handleFullChunkRangeUpdate(int minX, int minZ, int maxX, int maxZ) {
        int centerCx = (minX + maxX) >> 5;
        int centerCz = (minZ + maxZ) >> 5;
        for (int sy = 0; sy < EngineConstants.WORLD_SECTIONS_Y; sy++) {
            long centerKey = SectionPosKey.packKey(centerCx, sy, centerCz);
            if (scheduledSections.contains(centerKey)) {
                neighborDirtySections.add(centerKey);
            }
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    if (dx == 0 && dz == 0) {
                        continue;
                    }
                    markNeighborSectionIfScheduled(centerCx + dx, sy, centerCz + dz);
                }
            }
        }
        radialDiscoveryPending = true;
    }

    private void markNeighborSectionIfScheduled(int cx, int sy, int cz) {
        long nKey = SectionPosKey.packKey(cx, sy, cz);
        if (scheduledSections.contains(nKey) && !dirtySections.contains(nKey)) {
            neighborDirtySections.add(nKey);
        }
    }

    public void markLightUpdate(int x, int y, int z) {
        int cx = x >> 4;
        int sy = y >> 4;
        int cz = z >> 4;
        if (sy >= 0 && sy < EngineConstants.WORLD_SECTIONS_Y) {
            long key = SectionPosKey.packKey(cx, sy, cz);
            neighborDirtySections.remove(key);
            dirtySections.add(key);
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
        radialDiscoveryPending = true;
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
        radialDiscoveryPending = true;
    }

    public void onChunkLoaded(WorldClient world, int chunkX, int chunkZ) {
        for (int sy = 0; sy < EngineConstants.WORLD_SECTIONS_Y; sy++) {
            long key = SectionPosKey.packKey(chunkX, sy, chunkZ);
            scheduledSections.remove(key);
            vramEvictedSections.remove(key);
        }
        var provider = world.getChunkProvider();
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                int nx = chunkX + dx;
                int nz = chunkZ + dz;
                Chunk neighbor = provider.getLoadedChunk(nx, nz);
                if (neighbor == null || neighbor.isEmpty()) {
                    continue;
                }
                ExtendedBlockStorage[] storages = neighbor.getBlockStorageArray();
                for (int sy = 0; sy < EngineConstants.WORLD_SECTIONS_Y; sy++) {
                    if (storages[sy] != null && !storages[sy].isEmpty()) {
                        markNeighborSectionIfScheduled(nx, sy, nz);
                    }
                }
            }
        }
        dirtyRetryCooldown = 0;
        radialDiscoveryPending = true;
    }

    public void onChunkUnloaded(ChunkMeshingPipeline pipeline, ChunkRenderBackend backend, int chunkX, int chunkZ) {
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
        lastDrainRemovedSection = false;
        boolean dirtyRemain = false;
        if (!dirtySections.isEmpty() && dirtyRetryCooldown <= 0) {
            dirtyRemain = drainSectionQueue(world, pipeline, backend, dirtySections, deadline, camX, camY, camZ, true);
            if (!dirtySections.isEmpty() && !dirtyRemain) {
                dirtyRetryCooldown = 10;
            }
        } else if (dirtyRetryCooldown > 0) {
            dirtyRetryCooldown--;
        }
        if (!dirtyRemain && !neighborDirtySections.isEmpty() && System.nanoTime() < deadline) {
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
        }
        if (cameraChunkMoved) {
            radialDiscoveryPending = true;
            radialScanCursor = 0;
            if (!vramDiscoveryPaused) {
                vramEvictedSections.clear();
            }
        }
        if (vramDiscoveryPaused) {
            return;
        }
        if (!radialDiscoveryPending && ((watchdogFrameCounter++ & 7) == 0)) {
            if (detectUnscheduledLoadedSection(world, realCamera.chunkX(), realCamera.chunkZ(), renderDist)) {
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
        int maxPending = Math.max(32, pipeline.getWorkerThreadCount() * 16);
        if (pipeline.getPendingTaskCount() >= maxPending || System.nanoTime() >= deadline) {
            return true;
        }
        loadScheduler.collectDirtyCandidates(queue, camX, camY, camZ);
        var provider = world.getChunkProvider();
        int scheduled = 0;

        for (int i = 0, n = loadScheduler.size(); i < n; i++) {
            if (System.nanoTime() >= deadline || pipeline.getPendingTaskCount() >= maxPending) {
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
            pipeline.scheduleSection(world, cx, sy, cz, loadScheduler.getSortedScore(i), version, urgent);
            scheduled++;
        }
        return scheduled > 0 && !queue.isEmpty();
    }

    private boolean detectUnscheduledLoadedSection(WorldClient world, int camCx, int camCz, int renderDist) {
        var provider = world.getChunkProvider();
        foundUnscheduledFlag = false;
        borderWatchdogCursor = ChunkLoadScheduler.scanRadialWindow(
                camCx, camCz, renderDist, borderWatchdogCursor, 48, (cx, cz) -> {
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
        return foundUnscheduledFlag;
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
        int maxPending = Math.max(24, pipeline.getWorkerThreadCount() * 12);
        if (pipeline.getPendingTaskCount() >= maxPending) {
            return true;
        }

        double[] look = ChunkLoadScheduler.lookVectorFromAngles(yaw, pitch);
        var provider = world.getChunkProvider();
        loadScheduler.clear();
        int candidateLimit = maxPending * 2;
        sawUninitializedFlag = false;
        hitCandidateLimitFlag = false;

        int maxScanChunks = Math.max(64, (renderDist * 2 + 1) * 4);
        radialScanCursor = ChunkLoadScheduler.scanRadialWindow(camCx, camCz, renderDist, radialScanCursor, maxScanChunks, (cx, cz) -> {
            Chunk c = provider.getLoadedChunk(cx, cz);
            if (c == null || c.isEmpty()) {
                return true;
            }
            ExtendedBlockStorage[] storages = c.getBlockStorageArray();
            boolean anyInitialized = false;
            for (int sy = 0; sy < EngineConstants.WORLD_SECTIONS_Y; sy++) {
                if (storages[sy] != null) {
                    anyInitialized = true;
                    break;
                }
            }
            if (!anyInitialized) {
                sawUninitializedFlag = true;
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
                double score = ChunkLoadScheduler.computePriorityScore(
                        camX, camY, camZ, look[0], look[1], look[2], cx, sy, cz);
                loadScheduler.addCandidate(key, score);
            }
            if (loadScheduler.size() >= candidateLimit) {
                hitCandidateLimitFlag = true;
                return false;
            }
            return true;
        });

        if (loadScheduler.size() == 0) {
            return sawUninitializedFlag || radialScanCursor != 0;
        }
        loadScheduler.sortByScoreAscending();

        for (int i = 0, n = loadScheduler.size(); i < n; i++) {
            if (pipeline.getPendingTaskCount() >= maxPending || System.nanoTime() >= deadline) {
                return true;
            }
            long key = loadScheduler.getSortedKey(i);
            int cx = SectionPosKey.unpackChunkX(key);
            int sy = SectionPosKey.unpackSectionY(key);
            int cz = SectionPosKey.unpackChunkZ(key);
            int version = nextSectionVersion(key);
            scheduledSections.add(key);
            pipeline.scheduleSection(world, cx, sy, cz, loadScheduler.getSortedScore(i), version, false);
        }
        return sawUninitializedFlag || hitCandidateLimitFlag || radialScanCursor != 0;
    }
}
