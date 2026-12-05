package com.aureum.engine.meshing;

import com.aureum.AureumMod;
import com.aureum.core.memory.OffHeapArenaManager;
import com.aureum.engine.ChunkLoadScheduler;
import com.aureum.engine.EngineConstants;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.engine.culling.SectionPosKey;
import com.aureum.engine.culling.SectionVisibility;
import com.aureum.engine.pipeline.CompatibilityFallback;
import it.unimi.dsi.fastutil.longs.Long2IntFunction;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongConsumer;
import java.util.function.LongPredicate;

public final class ChunkMeshingPipeline implements AutoCloseable {
    private static final int MAX_SECTION_RETRIES = 3;

    private final CompatibilityFallback fallback;
    private final SectionMeshBuilder meshBuilder;
    private final int workerThreads;
    private final WorldSlice.Pool slicePool;
    private final ThreadPoolExecutor workerPool;
    private final ConcurrentLinkedQueue<ChunkRenderBackend.SectionMeshData> completedMeshes = new ConcurrentLinkedQueue<>();
    private final AtomicInteger pendingTaskCount = new AtomicInteger(0);
    private final AtomicLong builtSectionsTotal = new AtomicLong();
    private final AtomicLong skippedStaleTasks = new AtomicLong();
    private final AtomicLong nextSequence = new AtomicLong();
    private final ConcurrentHashMap<Long, AtomicInteger> latestScheduledVersion = new ConcurrentHashMap<>(4096);
    private final ConcurrentHashMap<Long, MeshTask> queuedTasks = new ConcurrentHashMap<>(256);
    private final ConcurrentHashMap<Long, Integer> sectionRetryCounts = new ConcurrentHashMap<>();
    private final ConcurrentLinkedQueue<Long> retrySectionKeys = new ConcurrentLinkedQueue<>();
    private final ConcurrentHashMap<Thread, ActiveWorkerTask> activeTasks = new ConcurrentHashMap<>();
    private volatile boolean closed = false;
    private boolean lastDrainVisibilityChanged = false;
    private long lastStallCheckNs = 0L;

    private record ActiveWorkerTask(long sectionKey, long startNs) {
    }

    public ChunkMeshingPipeline(OffHeapArenaManager arenaManager, CompatibilityFallback fallback, int workerThreads) {
        this.fallback = fallback;
        this.meshBuilder = new SectionMeshBuilder(arenaManager, fallback);
        int threads = Math.max(1, workerThreads);
        this.workerThreads = threads;
        this.slicePool = new WorldSlice.Pool(computeMaxPendingTasks(threads) + threads);

        AtomicInteger threadId = new AtomicInteger(1);
        ThreadFactory factory = r -> {
            Thread t = new Thread(r, "ChunkMesher-" + threadId.getAndIncrement());
            t.setDaemon(true);
            t.setPriority(Thread.NORM_PRIORITY);
            return t;
        };
        this.workerPool = new ThreadPoolExecutor(
                threads,
                threads,
                0L,
                TimeUnit.MILLISECONDS,
                new PriorityBlockingQueue<>(),
                factory
        );
    }

    public void scheduleSection(World world, int chunkX, int sectionY, int chunkZ, double distSqToCamera, int version) {
        scheduleSection(world, chunkX, sectionY, chunkZ, distSqToCamera, version, false);
    }

    public void scheduleSection(
            World world,
            int chunkX, int sectionY, int chunkZ,
            double distSqToCamera,
            int version,
            boolean urgent
    ) {
        if (closed || world == null || sectionY < 0 || sectionY >= EngineConstants.WORLD_SECTIONS_Y) {
            return;
        }
        long key = SectionPosKey.packKey(chunkX, sectionY, chunkZ);
        latestScheduledVersion.computeIfAbsent(key, k -> new AtomicInteger()).set(version);
        cancelQueuedTask(queuedTasks.remove(key));

        WorldSlice slice = slicePool.acquire();
        slice.capture(world, chunkX, sectionY, chunkZ, fallback);
        if (slice.isEmpty()) {
            slicePool.release(slice);
            if (!closed) {
                completedMeshes.offer(new ChunkRenderBackend.SectionMeshData(
                        chunkX, sectionY, chunkZ, null, SectionVisibility.ALL_VISIBLE, version));
            }
            return;
        }
        MeshTask task = new MeshTask(slice, key, distSqToCamera, version, urgent, nextSequence.getAndIncrement());
        cancelQueuedTask(queuedTasks.put(key, task));
        pendingTaskCount.incrementAndGet();
        try {
            workerPool.execute(task);
        } catch (RejectedExecutionException ignored) {
            queuedTasks.remove(key, task);
            if (task.tryClaimRelease()) {
                pendingTaskCount.decrementAndGet();
                slicePool.release(slice);
            }
        }
    }

    public void invalidateSection(long sectionKey) {
        latestScheduledVersion.remove(sectionKey);
        sectionRetryCounts.remove(sectionKey);
        cancelQueuedTask(queuedTasks.remove(sectionKey));
    }

    public int purgeOutOfRangeTasks(int camCx, int camCz, int maxRing) {
        return purgeOutOfRangeTasks(camCx, camCz, maxRing, null);
    }

    public int purgeOutOfRangeTasks(int camCx, int camCz, int maxRing, LongConsumer onPurged) {
        if (queuedTasks.isEmpty()) {
            return 0;
        }
        int purged = 0;
        var it = queuedTasks.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            long key = entry.getKey();
            int cx = SectionPosKey.unpackChunkX(key);
            int cz = SectionPosKey.unpackChunkZ(key);
            if (ChunkLoadScheduler.chunkRing(cx, cz, camCx, camCz) > maxRing) {
                MeshTask task = entry.getValue();
                if (queuedTasks.remove(key, task) && cancelQueuedTask(task)) {
                    latestScheduledVersion.remove(key);
                    if (onPurged != null) {
                        onPurged.accept(key);
                    }
                    purged++;
                }
            }
        }
        return purged;
    }

    private boolean cancelQueuedTask(MeshTask task) {
        if (task == null) {
            return false;
        }
        if (workerPool.remove(task)) {
            if (task.tryClaimRelease()) {
                pendingTaskCount.decrementAndGet();
                slicePool.release(task.slice);
            }
            return true;
        }
        return false;
    }

    public int drainCompletedToBackend(
            ChunkRenderBackend backend,
            long maxNanosBudget,
            Long2IntFunction currentVersionLookup,
            LongPredicate isSectionValid
    ) {
        long deadline = System.nanoTime() + maxNanosBudget;
        int uploaded = 0;
        lastDrainVisibilityChanged = false;
        ChunkRenderBackend.SectionMeshData mesh;
        while ((mesh = completedMeshes.poll()) != null) {
            try (ChunkRenderBackend.SectionMeshData toUpload = mesh) {
                long key = SectionPosKey.packKey(toUpload.chunkX, toUpload.sectionY, toUpload.chunkZ);
                if (!isSectionValid.test(key) || currentVersionLookup.get(key) != toUpload.version || toUpload.version <= 0) {
                    backend.recordStaleSectionDiscarded();
                } else if (toUpload.passes == null) {
                    if (backend.getVisibilityMask(toUpload.chunkX, toUpload.sectionY, toUpload.chunkZ) != SectionVisibility.ALL_VISIBLE) {
                        lastDrainVisibilityChanged = true;
                    }
                    backend.removeSection(toUpload.chunkX, toUpload.sectionY, toUpload.chunkZ);
                    uploaded++;
                } else {
                    long prevVis = backend.getVisibilityMask(toUpload.chunkX, toUpload.sectionY, toUpload.chunkZ);
                    backend.uploadSection(toUpload.chunkX, toUpload.sectionY, toUpload.chunkZ, toUpload);
                    if (prevVis != toUpload.visibilityMask) {
                        lastDrainVisibilityChanged = true;
                    }
                    uploaded++;
                }
            }
            if (System.nanoTime() >= deadline) {
                break;
            }
        }
        return uploaded;
    }

    public boolean didLastDrainChangeVisibility() {
        return lastDrainVisibilityChanged;
    }

    public void clearPending() {
        latestScheduledVersion.clear();
        queuedTasks.clear();
        sectionRetryCounts.clear();
        retrySectionKeys.clear();
        meshBuilder.clearWarnings();
        ArrayList<Runnable> drained = new ArrayList<>();
        workerPool.getQueue().drainTo(drained);
        for (int i = 0, n = drained.size(); i < n; i++) {
            if (drained.get(i) instanceof MeshTask task && task.tryClaimRelease()) {
                pendingTaskCount.decrementAndGet();
                slicePool.release(task.slice);
            }
        }
        ChunkRenderBackend.SectionMeshData mesh;
        while ((mesh = completedMeshes.poll()) != null) {
            mesh.close();
        }
    }

    public Long pollRetrySectionKey() {
        return retrySectionKeys.poll();
    }

    public long getBuiltSectionsTotal() {
        return builtSectionsTotal.get();
    }

    public long getSkippedStaleTasks() {
        return skippedStaleTasks.get();
    }

    public int getPendingTaskCount() {
        return Math.max(0, pendingTaskCount.get());
    }

    public int getCompletedQueueSize() {
        return completedMeshes.size();
    }

    public int getWorkerThreadCount() {
        return workerThreads;
    }

    public int getMaxPendingTasks() {
        return computeMaxPendingTasks(workerThreads);
    }

    public static int computeMaxPendingTasks(int threads) {
        return Math.max(48, Math.max(1, threads) * 16);
    }

    public void checkStalledWorkers(long thresholdNs) {
        if (activeTasks.isEmpty()) {
            return;
        }
        long now = System.nanoTime();
        if (now - lastStallCheckNs < thresholdNs) {
            return;
        }
        lastStallCheckNs = now;
        activeTasks.forEach((thread, info) -> {
            long elapsedNs = now - info.startNs();
            if (elapsedNs >= thresholdNs) {
                int cx = SectionPosKey.unpackChunkX(info.sectionKey());
                int sy = SectionPosKey.unpackSectionY(info.sectionKey());
                int cz = SectionPosKey.unpackChunkZ(info.sectionKey());
                StackTraceElement[] stack = thread.getStackTrace();
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < Math.min(8, stack.length); i++) {
                    sb.append("\n  at ").append(stack[i]);
                }
                AureumMod.LOGGER.warn("Mesher thread {} stalled {} ms on section ({}, {}, {}){}",
                        thread.getName(), elapsedNs / 1_000_000L, cx, sy, cz, sb);
            }
        });
    }

    private void executeBuild(WorldSlice slice, long sectionKey, int version) {
        SectionMeshBuilder.BuildResult result = meshBuilder.build(slice, version);
        ChunkRenderBackend.SectionMeshData mesh = result.mesh();
        if (closed) {
            mesh.close();
            return;
        }
        if (!sectionRetryCounts.isEmpty()) {
            sectionRetryCounts.remove(sectionKey);
        }
        completedMeshes.offer(mesh);
        if (closed) {
            ChunkRenderBackend.SectionMeshData leftover;
            while ((leftover = completedMeshes.poll()) != null) {
                leftover.close();
            }
            return;
        }
        builtSectionsTotal.incrementAndGet();
        if (result.needsMainThreadRetry() && !closed) {
            retrySectionKeys.offer(sectionKey);
        }
    }

    @Override
    public void close() {
        closed = true;
        clearPending();
        workerPool.shutdownNow();
        try {
            workerPool.awaitTermination(500, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        clearPending();
    }

    static int compareTaskPriority(boolean urgentA, double distSqA, long seqA, boolean urgentB, double distSqB, long seqB) {
        if (urgentA != urgentB) {
            return urgentA ? -1 : 1;
        }
        int cmp = Double.compare(distSqA, distSqB);
        return cmp != 0 ? cmp : Long.compare(seqA, seqB);
    }

    private final class MeshTask implements Runnable, Comparable<MeshTask> {
        private final WorldSlice slice;
        private final long sectionKey;
        private final double distSq;
        private final int version;
        private final boolean urgent;
        private final long sequenceId;
        private final AtomicBoolean released = new AtomicBoolean(false);

        MeshTask(WorldSlice slice, long sectionKey, double distSq, int version, boolean urgent, long sequenceId) {
            this.slice = slice;
            this.sectionKey = sectionKey;
            this.distSq = distSq;
            this.version = version;
            this.urgent = urgent;
            this.sequenceId = sequenceId;
        }

        boolean tryClaimRelease() {
            return released.compareAndSet(false, true);
        }

        @Override
        public void run() {
            queuedTasks.remove(sectionKey, this);
            Thread current = Thread.currentThread();
            activeTasks.put(current, new ActiveWorkerTask(sectionKey, System.nanoTime()));
            try {
                if (closed) {
                    return;
                }
                AtomicInteger latest = latestScheduledVersion.get(sectionKey);
                if (latest == null || latest.get() != version) {
                    skippedStaleTasks.incrementAndGet();
                    return;
                }
                executeBuild(slice, sectionKey, version);
            } catch (OutOfMemoryError oom) {
                throw oom;
            } catch (Throwable t) {
                AureumMod.LOGGER.error("Meshing task failed for section ({}, {}, {})",
                        slice.getChunkX(), slice.getSectionY(), slice.getChunkZ(), t);
                if (!closed) {
                    int retries = sectionRetryCounts.merge(sectionKey, 1, Integer::sum);
                    if (retries <= MAX_SECTION_RETRIES) {
                        retrySectionKeys.offer(sectionKey);
                    }
                }
            } finally {
                activeTasks.remove(current);
                if (tryClaimRelease()) {
                    pendingTaskCount.decrementAndGet();
                    slicePool.release(slice);
                }
            }
        }

        @Override
        public int compareTo(MeshTask other) {
            return compareTaskPriority(this.urgent, this.distSq, this.sequenceId, other.urgent, other.distSq, other.sequenceId);
        }
    }
}
