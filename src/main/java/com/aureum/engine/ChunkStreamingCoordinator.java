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

/**
 * Coordinates section scheduling, dirty rebuild queues, radial chunk discovery, and chunk load/unload tracking.
 */
public final class ChunkStreamingCoordinator {
    private final ChunkLoadScheduler loadScheduler = new ChunkLoadScheduler();
    private final LongOpenHashSet scheduledSections = new LongOpenHashSet(4096);
    private final LongOpenHashSet dirtySections = new LongOpenHashSet(512);
    private final LongOpenHashSet neighborDirtySections = new LongOpenHashSet(512);
    private final Long2IntOpenHashMap sectionVersions = new Long2IntOpenHashMap(4096);

    private int globalVersionCounter = 0;
    private int dirtyRetryCooldown = 0;
    private int borderWatchdogCursor = 0;
    private int radialScanCursor = 0;
    private int watchdogFrameCounter = 0;
    private int lastDiscoveredCx = Integer.MIN_VALUE;
    private int lastDiscoveredCz = Integer.MIN_VALUE;
    private int lastDiscoveredRd = -1;
    private boolean radialDiscoveryPending = true;

    public ChunkStreamingCoordinator() {
        sectionVersions.defaultReturnValue(0);
    }

    public void reset() {
        scheduledSections.clear();
        dirtySections.clear();
        neighborDirtySections.clear();
        sectionVersions.clear();
        dirtyRetryCooldown = 0;
        borderWatchdogCursor = 0;
        radialScanCursor = 0;
        watchdogFrameCounter = 0;
        lastDiscoveredCx = Integer.MIN_VALUE;
        lastDiscoveredCz = Integer.MIN_VALUE;
        lastDiscoveredRd = -1;
        radialDiscoveryPending = true;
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
        return key -> sectionVersions.get(key);
    }

    public void markBlockRangeDirty(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        int minCx = minX >> 4;
        int maxCx = maxX >> 4;
        int minSy = Math.max(0, minY >> 4);
        int maxSy = Math.min(15, maxY >> 4);
        int minCz = minZ >> 4;
        int maxCz = maxZ >> 4;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int sy = minSy; sy <= maxSy; sy++) {
                for (int cz = minCz; cz <= maxCz; cz++) {
                    long key = SectionPosKey.packKey(cx, sy, cz);
                    scheduledSections.remove(key);
                    neighborDirtySections.remove(key);
                    dirtySections.add(key);
                }
            }
        }
        if ((minX & 15) == 0) {
            markNeighborColumnRangeDirty(minCx - 1, minSy, maxSy, minCz, maxCz);
        }
        if ((maxX & 15) == 15) {
            markNeighborColumnRangeDirty(maxCx + 1, minSy, maxSy, minCz, maxCz);
        }
        if ((minZ & 15) == 0) {
            markNeighborRowRangeDirty(minCx, maxCx, minSy, maxSy, minCz - 1);
        }
        if ((maxZ & 15) == 15) {
            markNeighborRowRangeDirty(minCx, maxCx, minSy, maxSy, maxCz + 1);
        }
        if ((minY & 15) == 0 && minSy > 0) {
            markNeighborSliceRangeDirty(minCx, maxCx, minSy - 1, minCz, maxCz);
        }
        if ((maxY & 15) == 15 && maxSy < 15) {
            markNeighborSliceRangeDirty(minCx, maxCx, maxSy + 1, minCz, maxCz);
        }
        dirtyRetryCooldown = 0;
        radialScanCursor = 0;
        radialDiscoveryPending = true;
    }

    private void markNeighborColumnRangeDirty(int cx, int minSy, int maxSy, int minCz, int maxCz) {
        for (int sy = minSy; sy <= maxSy; sy++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                markNeighborSectionIfScheduled(cx, sy, cz);
            }
        }
    }

    private void markNeighborRowRangeDirty(int minCx, int maxCx, int minSy, int maxSy, int cz) {
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int sy = minSy; sy <= maxSy; sy++) {
                markNeighborSectionIfScheduled(cx, sy, cz);
            }
        }
    }

    private void markNeighborSliceRangeDirty(int minCx, int maxCx, int sy, int minCz, int maxCz) {
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                markNeighborSectionIfScheduled(cx, sy, cz);
            }
        }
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
        if (sy >= 0 && sy < 16) {
            long key = SectionPosKey.packKey(cx, sy, cz);
            neighborDirtySections.remove(key);
            dirtySections.add(key);
        }
        int lx = x & 15;
        int ly = y & 15;
        int lz = z & 15;
        if (lx == 0) markSectionDirty(cx - 1, sy, cz);
        else if (lx == 15) markSectionDirty(cx + 1, sy, cz);
        if (ly == 0 && sy > 0) markSectionDirty(cx, sy - 1, cz);
        else if (ly == 15 && sy < 15) markSectionDirty(cx, sy + 1, cz);
        if (lz == 0) markSectionDirty(cx, sy, cz - 1);
        else if (lz == 15) markSectionDirty(cx, sy, cz + 1);
        dirtyRetryCooldown = 0;
        radialScanCursor = 0;
        radialDiscoveryPending = true;
    }

    public void markSectionDirty(int chunkX, int sectionY, int chunkZ) {
        if (sectionY < 0 || sectionY >= 16) {
            return;
        }
        long key = SectionPosKey.packKey(chunkX, sectionY, chunkZ);
        neighborDirtySections.remove(key);
        dirtySections.add(key);
        dirtyRetryCooldown = 0;
        radialScanCursor = 0;
        radialDiscoveryPending = true;
    }

    public void onChunkLoaded(WorldClient world, int chunkX, int chunkZ) {
        for (int sy = 0; sy < 16; sy++) {
            scheduledSections.remove(SectionPosKey.packKey(chunkX, sy, chunkZ));
        }
        var provider = world.getChunkProvider();
        Chunk loaded = provider.getLoadedChunk(chunkX, chunkZ);
        ExtendedBlockStorage[] loadedStorages = (loaded != null && !loaded.isEmpty())
                ? loaded.getBlockStorageArray()
                : null;
        if (loadedStorages != null) {
            int[] dx = {-1, 1, 0, 0};
            int[] dz = {0, 0, -1, 1};
            for (int i = 0; i < 4; i++) {
                int nx = chunkX + dx[i];
                int nz = chunkZ + dz[i];
                Chunk neighbor = provider.getLoadedChunk(nx, nz);
                if (neighbor == null || neighbor.isEmpty()) {
                    continue;
                }
                ExtendedBlockStorage[] storages = neighbor.getBlockStorageArray();
                for (int sy = 0; sy < 16; sy++) {
                    if (loadedStorages[sy] != null && !loadedStorages[sy].isEmpty()
                            && storages[sy] != null && !storages[sy].isEmpty()) {
                        long nKey = SectionPosKey.packKey(nx, sy, nz);
                        if (scheduledSections.contains(nKey) && !dirtySections.contains(nKey)) {
                            neighborDirtySections.add(nKey);
                        }
                    }
                }
            }
        }
        dirtyRetryCooldown = 0;
        radialScanCursor = 0;
        radialDiscoveryPending = true;
    }

    public void onChunkUnloaded(ChunkMeshingPipeline pipeline, ChunkRenderBackend backend, int chunkX, int chunkZ) {
        for (int sy = 0; sy < 16; sy++) {
            long key = SectionPosKey.packKey(chunkX, sy, chunkZ);
            scheduledSections.remove(key);
            dirtySections.remove(key);
            neighborDirtySections.remove(key);
            sectionVersions.remove(key);
            pipeline.invalidateSection(key);
            backend.removeSection(chunkX, sy, chunkZ);
        }
    }

    public void onEvictedKeys(ChunkMeshingPipeline pipeline, LongArrayList evictedKeys) {
        for (int i = 0, n = evictedKeys.size(); i < n; i++) {
            long k = evictedKeys.getLong(i);
            scheduledSections.remove(k);
            sectionVersions.remove(k);
            pipeline.invalidateSection(k);
        }
        radialDiscoveryPending = true;
    }

    public void drainDirty(WorldClient world, ChunkMeshingPipeline pipeline, ChunkRenderBackend backend,
                           long deadline, double camX, double camY, double camZ) {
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
            long deadline
    ) {
        if (realCamera.chunkX() != lastDiscoveredCx
                || realCamera.chunkZ() != lastDiscoveredCz
                || renderDist != lastDiscoveredRd) {
            radialDiscoveryPending = true;
            radialScanCursor = 0;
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
        loadScheduler.collectDirtyCandidates(queue, camX, camY, camZ);
        var provider = world.getChunkProvider();
        int maxPending = Math.max(32, pipeline.getWorkerThreadCount() * 16);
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
            if (c == null || c.isEmpty()) {
                continue;
            }
            queue.remove(key);
            ExtendedBlockStorage ebs = (sy >= 0 && sy < 16) ? c.getBlockStorageArray()[sy] : null;
            if (ebs == null || ebs.isEmpty()) {
                scheduledSections.remove(key);
                sectionVersions.remove(key);
                pipeline.invalidateSection(key);
                backend.removeSection(cx, sy, cz);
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
        boolean[] found = {false};
        borderWatchdogCursor = ChunkLoadScheduler.scanRadialWindow(
                camCx, camCz, renderDist, borderWatchdogCursor, 48, (cx, cz) -> {
                    Chunk c = provider.getLoadedChunk(cx, cz);
                    if (c == null || c.isEmpty()) {
                        return true;
                    }
                    ExtendedBlockStorage[] storages = c.getBlockStorageArray();
                    for (int sy = 0; sy < 16; sy++) {
                        ExtendedBlockStorage ebs = storages[sy];
                        if (ebs != null && !ebs.isEmpty()) {
                            if (!scheduledSections.contains(SectionPosKey.packKey(cx, sy, cz))) {
                                found[0] = true;
                                return false;
                            }
                        }
                    }
                    return true;
                });
        return found[0];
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
        boolean[] sawUninitializedChunk = {false};
        boolean[] hitCandidateLimit = {false};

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
                sawUninitializedChunk[0] = true;
                return true;
            }
            for (int sy = 0; sy < EngineConstants.WORLD_SECTIONS_Y; sy++) {
                ExtendedBlockStorage ebs = storages[sy];
                if (ebs == null || ebs.isEmpty()) {
                    continue;
                }
                long key = SectionPosKey.packKey(cx, sy, cz);
                if (scheduledSections.contains(key)) {
                    continue;
                }
                double score = ChunkLoadScheduler.computePriorityScore(
                        camX, camY, camZ, look[0], look[1], look[2], cx, sy, cz);
                loadScheduler.addCandidate(key, score);
            }
            if (loadScheduler.size() >= candidateLimit) {
                hitCandidateLimit[0] = true;
                return false;
            }
            return true;
        });

        if (loadScheduler.size() == 0) {
            return sawUninitializedChunk[0] || radialScanCursor != 0;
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
        return sawUninitializedChunk[0] || hitCandidateLimit[0] || radialScanCursor != 0;
    }
}
