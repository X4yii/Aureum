package com.aureum.engine.meshing;

import com.aureum.AureumMod;
import com.aureum.config.EngineConfig;
import com.aureum.core.memory.OffHeapArenaManager;
import com.aureum.engine.ChunkLoadScheduler;
import com.aureum.engine.ChunkPriorityContext;
import com.aureum.engine.EngineConstants;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.engine.culling.SectionPosKey;
import com.aureum.engine.culling.SectionVisibility;
import com.aureum.engine.pipeline.CompatibilityFallback;
import it.unimi.dsi.fastutil.longs.Long2IntFunction;
import it.unimi.dsi.fastutil.longs.Long2IntMaps;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongConsumer;
import java.util.function.LongPredicate;

public final class ChunkMeshingPipeline implements AutoCloseable {
    private static final int MAX_SECTION_RETRIES = 3;
    private static final long IDLE_TRIM_DELAY_NS = 5_000_000_000L;
    private static final Comparator<ReadyMeshEntry> READY_DESC_BY_SCORE =
            (a, b) -> Float.compare(b.priorityScore, a.priorityScore);
    private static final float READY_RESCORE_COS_THRESH = (float) Math.cos(Math.toRadians(10.0));

    private final OffHeapArenaManager arenaManager;
    private final CompatibilityFallback fallback;
    private final SectionMeshBuilder meshBuilder;
    private final ChunkPriorityContext priorityContext = new ChunkPriorityContext();
    private final int workerThreads;
    private volatile int maxPendingTasks;
    private volatile int maxCompletedBackpressure;
    private final WorldSlicePool slicePool;
    private final ReentrantLock queueLock = new ReentrantLock();
    private final Condition workAvailable = queueLock.newCondition();
    private final PriorityQueue<MeshTask> taskQueue = new PriorityQueue<>(128, ChunkMeshingPipeline::compareTasks);
    private final AtomicInteger urgentQueuedCount = new AtomicInteger(0);
    private final Thread[] workers;
    private final WorkerSlot[] workerSlots;
    private final ConcurrentLinkedDeque<ChunkRenderBackend.SectionMeshData> completedMeshes = new ConcurrentLinkedDeque<>();
    private final ArrayList<ReadyMeshEntry> readyMeshes = new ArrayList<>(64);
    private final ArrayList<ReadyMeshEntry> readyEntryPool = new ArrayList<>(64);
    private final AtomicInteger pendingTaskCount = new AtomicInteger(0);
    private final AtomicInteger completedQueueSize = new AtomicInteger(0);
    private final AtomicLong builtSectionsTotal = new AtomicLong();
    private final AtomicLong skippedStaleTasks = new AtomicLong();
    private final AtomicLong nextSequence = new AtomicLong();
    private final Long2ObjectOpenHashMap<MeshTask> queuedTasks = new Long2ObjectOpenHashMap<>(256);
    private final Object retryLock = new Object();
    private final Long2IntOpenHashMap sectionRetryCounts = new Long2IntOpenHashMap(32);
    private final AtomicInteger retryTrackedCount = new AtomicInteger(0);
    private final LongArrayFIFOQueue retrySectionKeys = new LongArrayFIFOQueue(32);
    private final LongArrayList purgeKeysScratch = new LongArrayList(64);
    private final ArrayList<MeshTask> purgeTasksScratch = new ArrayList<>(64);
    private final ArrayList<MeshTask> reprioritizeScratch = new ArrayList<>(128);
    private volatile boolean closed = false;
    private boolean lastDrainVisibilityChanged = false;
    private long lastStallCheckNs = 0L;
    private long idleSinceNs = 0L;
    private boolean idleTrimmed = false;
    private int lastReprioritizeSecX = Integer.MIN_VALUE;
    private int lastReprioritizeSecY = Integer.MIN_VALUE;
    private int lastReprioritizeSecZ = Integer.MIN_VALUE;
    private double lastReprioritizeLookX = 0.0;
    private double lastReprioritizeLookY = 0.0;
    private double lastReprioritizeLookZ = 1.0;
    private int lastReadySecX = Integer.MIN_VALUE;
    private int lastReadySecY = Integer.MIN_VALUE;
    private int lastReadySecZ = Integer.MIN_VALUE;
    private float lastReadyLookX = 0.0f;
    private float lastReadyLookY = 0.0f;
    private float lastReadyLookZ = 1.0f;
    private float lastReadyFovBias = Float.NaN;
    private float lastReadyVerticalWeight = Float.NaN;

    private static final class WorkerSlot {
        volatile Thread thread;
        volatile boolean active;
        volatile long sectionKey;
        volatile long startNs;
        volatile MeshTask currentTask;
    }

    private static final class ReadyMeshEntry {
        ChunkRenderBackend.SectionMeshData mesh;
        long key;
        float priorityScore;

        void set(ChunkRenderBackend.SectionMeshData mesh, long key, float priorityScore) {
            this.mesh = mesh;
            this.key = key;
            this.priorityScore = priorityScore;
        }

        void clear() {
            this.mesh = null;
            this.key = 0L;
            this.priorityScore = 0.0f;
        }
    }

    private ReadyMeshEntry acquireReadyEntry(ChunkRenderBackend.SectionMeshData mesh, long key, float score) {
        int poolSize = readyEntryPool.size();
        ReadyMeshEntry entry = poolSize > 0 ? readyEntryPool.remove(poolSize - 1) : new ReadyMeshEntry();
        entry.set(mesh, key, score);
        return entry;
    }

    private void releaseReadyEntry(ReadyMeshEntry entry) {
        entry.clear();
        if (readyEntryPool.size() < 256) {
            readyEntryPool.add(entry);
        }
    }

    public ChunkMeshingPipeline(OffHeapArenaManager arenaManager, CompatibilityFallback fallback, int workerThreads) {
        this.arenaManager = arenaManager;
        this.fallback = fallback;
        this.meshBuilder = new SectionMeshBuilder(arenaManager, fallback);
        int threads = Math.max(1, workerThreads);
        this.workerThreads = threads;
        this.maxPendingTasks = computeMaxPendingTasks(threads);
        this.maxCompletedBackpressure = computeMaxCompletedBackpressure(threads);
        this.slicePool = new WorldSlicePool(this.maxPendingTasks + threads);
        this.sectionRetryCounts.defaultReturnValue(0);
        this.workers = new Thread[threads];
        this.workerSlots = new WorkerSlot[threads];

        int priority = Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 2);
        for (int i = 0; i < threads; i++) {
            WorkerSlot slot = new WorkerSlot();
            this.workerSlots[i] = slot;
            Thread t = new Thread(() -> workerLoop(slot), "MeshWorker-" + (i + 1));
            t.setDaemon(true);
            t.setPriority(priority);
            slot.thread = t;
            this.workers[i] = t;
            t.start();
        }
    }

    public void updateLimits(int pendingLimit, int completedBackpressureLimit) {
        int clampedPending = Math.max(EngineConfig.MIN_PENDING_MESH_TASKS,
                Math.min(EngineConfig.MAX_PENDING_MESH_TASKS, pendingLimit));
        int clampedCompleted = Math.max(EngineConfig.MIN_COMPLETED_MESH_BACKPRESSURE,
                Math.min(EngineConfig.MAX_COMPLETED_MESH_BACKPRESSURE, completedBackpressureLimit));
        this.maxPendingTasks = clampedPending;
        this.slicePool.setMaxPooled(clampedPending + workerThreads);
        boolean raisedBackpressure = clampedCompleted > this.maxCompletedBackpressure;
        this.maxCompletedBackpressure = clampedCompleted;
        if (raisedBackpressure && completedQueueSize.get() < clampedCompleted) {
            signalAllWorkers();
        }
    }

    public boolean isOffHeapBackpressured() {
        return arenaManager != null && arenaManager.isUnderMemoryPressure();
    }

    public void trimIdleMemoryIfNeeded(long nowNs) {
        if (closed) {
            return;
        }
        boolean idle = pendingTaskCount.get() == 0
                && completedQueueSize.get() == 0
                && readyMeshes.isEmpty();
        if (!idle) {
            idleSinceNs = 0L;
            idleTrimmed = false;
            return;
        }
        if (idleSinceNs == 0L) {
            idleSinceNs = nowNs;
            return;
        }
        if (!idleTrimmed && nowNs - idleSinceNs >= IDLE_TRIM_DELAY_NS) {
            slicePool.trimTo(workerThreads * 2);
            if (arenaManager != null) {
                arenaManager.trimToTarget(arenaManager.getMaxRetainedBytes() / 4L);
            }
            idleTrimmed = true;
        }
    }

    private void workerLoop(WorkerSlot slot) {
        while (!closed) {
            MeshTask task = takeNextTask(slot);
            if (task == null) {
                continue;
            }
            executeTask(task, slot);
        }
    }

    private MeshTask takeNextTask(WorkerSlot slot) {
        queueLock.lock();
        try {
            while (!closed) {
                boolean backpressured = completedQueueSize.get() >= maxCompletedBackpressure
                        || isOffHeapBackpressured();
                MeshTask task = pollNextTaskLocked(backpressured, slot);
                if (task != null) {
                    return task;
                }
                workAvailable.await();
            }
            return null;
        } catch (InterruptedException ignored) {
            return null;
        } finally {
            queueLock.unlock();
        }
    }

    private MeshTask pollNextTaskLocked(boolean urgentOnly, WorkerSlot slot) {
        while (!taskQueue.isEmpty()) {
            MeshTask head = taskQueue.peek();
            if (head.isCancelled()) {
                taskQueue.poll();
                head.decrementUrgentIfCounted();
                continue;
            }
            if (urgentOnly && !head.urgent) {
                return null;
            }
            taskQueue.poll();
            head.decrementUrgentIfCounted();
            if (slot != null) {
                slot.currentTask = head;
            }
            return head;
        }
        return null;
    }

    private void signalAllWorkers() {
        queueLock.lock();
        try {
            workAvailable.signalAll();
        } finally {
            queueLock.unlock();
        }
    }

    public void scheduleSection(World world, int chunkX, int sectionY, int chunkZ, double distSqToCamera, int version) {
        scheduleSection(world, chunkX, sectionY, chunkZ, (float) distSqToCamera, version, false);
    }

    public void scheduleSection(
            World world,
            int chunkX, int sectionY, int chunkZ,
            float priorityScore,
            int version,
            boolean urgent
    ) {
        if (closed || world == null || sectionY < 0 || sectionY >= EngineConstants.WORLD_SECTIONS_Y) {
            return;
        }
        long key = SectionPosKey.packKey(chunkX, sectionY, chunkZ);
        MeshTask prevQueued = queuedTasks.remove(key);
        cancelQueuedTask(prevQueued);

        WorldSlice slice = slicePool.acquire();
        slice.capture(world, chunkX, sectionY, chunkZ, fallback);
        if (slice.isEmpty()) {
            slicePool.release(slice);
            if (!closed) {
                completedMeshes.offerLast(new ChunkRenderBackend.SectionMeshData(
                        chunkX, sectionY, chunkZ, null, SectionVisibility.ALL_VISIBLE, version));
                completedQueueSize.incrementAndGet();
            }
            return;
        }
        float safeScore = Float.isFinite(priorityScore) ? priorityScore : Float.MAX_VALUE;
        boolean neighbor = safeScore >= ChunkLoadScheduler.NEIGHBOR_SCORE_PENALTY * 0.5f;
        MeshTask task = new MeshTask(slice, key, safeScore, version, urgent, neighbor, nextSequence.getAndIncrement());
        MeshTask replaced = queuedTasks.put(key, task);
        cancelQueuedTask(replaced);
        pendingTaskCount.incrementAndGet();
        if (urgent) {
            urgentQueuedCount.incrementAndGet();
        }
        queueLock.lock();
        try {
            taskQueue.offer(task);
            if (taskQueue.size() > Math.max(128, pendingTaskCount.get() * 2 + 32)) {
                compactTaskQueueLocked();
            }
            workAvailable.signal();
        } finally {
            queueLock.unlock();
        }
    }

    public void reprioritizeQueuedTasks(
            double camX, double camY, double camZ,
            double lookX, double lookY, double lookZ,
            double fovBias,
            double verticalWeight,
            float angleThresholdDeg
    ) {
        if (closed || pendingTaskCount.get() <= 1) {
            return;
        }
        if (!Double.isFinite(camX) || !Double.isFinite(camY) || !Double.isFinite(camZ)) {
            return;
        }
        int secX = ((int) Math.floor(camX)) >> 4;
        int secY = ((int) Math.floor(camY)) >> 4;
        int secZ = ((int) Math.floor(camZ)) >> 4;
        boolean sectionMoved = secX != lastReprioritizeSecX
                || secY != lastReprioritizeSecY
                || secZ != lastReprioritizeSecZ;

        boolean validLook = false;
        double normLookX = 0.0;
        double normLookY = 0.0;
        double normLookZ = 0.0;
        if (Double.isFinite(lookX) && Double.isFinite(lookY) && Double.isFinite(lookZ)) {
            double lookLenSq = lookX * lookX + lookY * lookY + lookZ * lookZ;
            double lookLen = Double.isFinite(lookLenSq)
                    ? Math.sqrt(lookLenSq)
                    : Math.hypot(Math.hypot(lookX, lookY), lookZ);
            if (Double.isFinite(lookLen) && lookLen >= 1e-4) {
                double nx = lookX / lookLen;
                double ny = lookY / lookLen;
                double nz = lookZ / lookLen;
                if (Double.isFinite(nx) && Double.isFinite(ny) && Double.isFinite(nz)) {
                    normLookX = nx;
                    normLookY = ny;
                    normLookZ = nz;
                    validLook = true;
                }
            }
        }

        boolean angleTurned = false;
        if (!sectionMoved && validLook) {
            if (!Double.isFinite(lastReprioritizeLookX)
                    || !Double.isFinite(lastReprioritizeLookY)
                    || !Double.isFinite(lastReprioritizeLookZ)) {
                angleTurned = true;
            } else {
                double dot = normLookX * lastReprioritizeLookX
                        + normLookY * lastReprioritizeLookY
                        + normLookZ * lastReprioritizeLookZ;
                float safeAngleDeg = Float.isFinite(angleThresholdDeg) ? Math.max(1.0f, angleThresholdDeg) : 1.0f;
                double cosThresh = Math.cos(Math.toRadians(safeAngleDeg));
                angleTurned = dot < cosThresh;
            }
        }
        if (!sectionMoved && !angleTurned) {
            return;
        }
        lastReprioritizeSecX = secX;
        lastReprioritizeSecY = secY;
        lastReprioritizeSecZ = secZ;
        if (validLook) {
            lastReprioritizeLookX = normLookX;
            lastReprioritizeLookY = normLookY;
            lastReprioritizeLookZ = normLookZ;
        }

        double effLookX = validLook ? normLookX : 0.0;
        double effLookY = validLook ? normLookY : 0.0;
        double effLookZ = validLook ? normLookZ : 0.0;
        priorityContext.configure(camX, camY, camZ, effLookX, effLookY, effLookZ, fovBias, verticalWeight);

        queueLock.lock();
        try {
            int n = taskQueue.size();
            if (n <= 1) {
                return;
            }
            reprioritizeScratch.clear();
            while (!taskQueue.isEmpty()) {
                MeshTask task = taskQueue.poll();
                if (task.isCancelled()) {
                    task.decrementUrgentIfCounted();
                    continue;
                }
                int cx = SectionPosKey.unpackChunkX(task.sectionKey);
                int sy = SectionPosKey.unpackSectionY(task.sectionKey);
                int cz = SectionPosKey.unpackChunkZ(task.sectionKey);
                float baseScore = priorityContext.scoreSection(cx, sy, cz);
                task.priorityScore = task.neighbor
                        ? baseScore + ChunkLoadScheduler.NEIGHBOR_SCORE_PENALTY
                        : baseScore;
                reprioritizeScratch.add(task);
            }
            for (int i = 0, m = reprioritizeScratch.size(); i < m; i++) {
                taskQueue.offer(reprioritizeScratch.get(i));
            }
            reprioritizeScratch.clear();
        } finally {
            queueLock.unlock();
        }
    }

    private void compactTaskQueueLocked() {
        reprioritizeScratch.clear();
        while (!taskQueue.isEmpty()) {
            MeshTask task = taskQueue.poll();
            if (task.isCancelled()) {
                task.decrementUrgentIfCounted();
            } else {
                reprioritizeScratch.add(task);
            }
        }
        for (int i = 0, m = reprioritizeScratch.size(); i < m; i++) {
            taskQueue.offer(reprioritizeScratch.get(i));
        }
        reprioritizeScratch.clear();
    }

    public void invalidateSection(long sectionKey) {
        MeshTask prev = queuedTasks.remove(sectionKey);
        cancelQueuedTask(prev);
        if (retryTrackedCount.get() > 0) {
            synchronized (retryLock) {
                if (!sectionRetryCounts.isEmpty()) {
                    sectionRetryCounts.remove(sectionKey);
                    retryTrackedCount.set(sectionRetryCounts.size());
                }
            }
        }
    }

    public int purgeOutOfRangeTasks(int camCx, int camCz, int maxRing) {
        return purgeOutOfRangeTasks(camCx, camCz, maxRing, null);
    }

    public int purgeOutOfRangeTasks(int camCx, int camCz, int maxRing, LongConsumer onPurged) {
        if (retryTrackedCount.get() > 0) {
            synchronized (retryLock) {
                if (!sectionRetryCounts.isEmpty()) {
                    var retryIt = Long2IntMaps.fastIterator(sectionRetryCounts);
                    while (retryIt.hasNext()) {
                        long rKey = retryIt.next().getLongKey();
                        int rCx = SectionPosKey.unpackChunkX(rKey);
                        int rCz = SectionPosKey.unpackChunkZ(rKey);
                        if (ChunkLoadScheduler.chunkRing(rCx, rCz, camCx, camCz) > maxRing) {
                            retryIt.remove();
                        }
                    }
                    retryTrackedCount.set(sectionRetryCounts.size());
                }
            }
        }
        purgeKeysScratch.clear();
        purgeTasksScratch.clear();
        if (queuedTasks.isEmpty()) {
            return 0;
        }
        var it = Long2ObjectMaps.fastIterator(queuedTasks);
        while (it.hasNext()) {
            var entry = it.next();
            long key = entry.getLongKey();
            MeshTask task = entry.getValue();
            if (task == null || task.isFinishedOrCancelled()) {
                it.remove();
                continue;
            }
            int cx = SectionPosKey.unpackChunkX(key);
            int cz = SectionPosKey.unpackChunkZ(key);
            if (ChunkLoadScheduler.chunkRing(cx, cz, camCx, camCz) > maxRing) {
                purgeKeysScratch.add(key);
                purgeTasksScratch.add(task);
                it.remove();
            }
        }
        int purged = 0;
        if (!purgeTasksScratch.isEmpty()) {
            for (int i = 0, n = purgeTasksScratch.size(); i < n; i++) {
                MeshTask task = purgeTasksScratch.get(i);
                if (task != null) {
                    task.cancel();
                }
                if (onPurged != null) {
                    onPurged.accept(purgeKeysScratch.getLong(i));
                }
                purged++;
            }
        }
        purgeKeysScratch.clear();
        purgeTasksScratch.clear();
        return purged;
    }

    private void cancelQueuedTask(MeshTask task) {
        if (task != null) {
            task.cancel();
        }
    }

    public int drainCompletedToBackend(
            ChunkRenderBackend backend,
            long maxNanosBudget,
            Long2IntFunction currentVersionLookup,
            LongPredicate isSectionValid
    ) {
        return drainCompletedToBackend(
                backend,
                maxNanosBudget,
                currentVersionLookup,
                isSectionValid,
                Double.NaN, Double.NaN, Double.NaN,
                0.0, 0.0, 1.0,
                0.0, ChunkLoadScheduler.DEFAULT_VERTICAL_WEIGHT);
    }

    public int drainCompletedToBackend(
            ChunkRenderBackend backend,
            long maxNanosBudget,
            Long2IntFunction currentVersionLookup,
            LongPredicate isSectionValid,
            double camX, double camY, double camZ,
            double lookX, double lookY, double lookZ,
            double fovBias,
            double verticalWeight
    ) {
        long deadline = System.nanoTime() + Math.max(0L, maxNanosBudget);
        int uploaded = 0;
        int staleDropped = 0;
        lastDrainVisibilityChanged = false;

        boolean prioritize = Double.isFinite(camX) && Double.isFinite(camY) && Double.isFinite(camZ);
        boolean addedNewReady = false;
        if (prioritize) {
            priorityContext.configure(camX, camY, camZ, lookX, lookY, lookZ, fovBias, verticalWeight);
        }

        ChunkRenderBackend.SectionMeshData incoming;
        while ((incoming = completedMeshes.pollFirst()) != null) {
            long key = SectionPosKey.packKey(incoming.chunkX, incoming.sectionY, incoming.chunkZ);
            MeshTask tracked = queuedTasks.get(key);
            if (tracked != null && (tracked.isFinishedOrCancelled() || tracked.version <= incoming.version)) {
                queuedTasks.remove(key);
            }
            if (!isSectionValid.test(key) || currentVersionLookup.get(key) != incoming.version || incoming.version <= 0) {
                completedQueueSize.decrementAndGet();
                incoming.close();
                backend.recordStaleSectionDiscarded();
                staleDropped++;
                continue;
            }
            float score = prioritize
                    ? priorityContext.scoreSection(incoming.chunkX, incoming.sectionY, incoming.chunkZ)
                    : 0.0f;
            readyMeshes.add(acquireReadyEntry(incoming, key, score));
            addedNewReady = true;
        }

        if (prioritize && readyMeshes.size() > 1) {
            int secX = priorityContext.getCamChunkX();
            int secY = priorityContext.getCamSectionY();
            int secZ = priorityContext.getCamChunkZ();
            boolean paramsChanged = secX != lastReadySecX
                    || secY != lastReadySecY
                    || secZ != lastReadySecZ
                    || Float.compare(priorityContext.getFovBias(), lastReadyFovBias) != 0
                    || Float.compare(priorityContext.getVerticalWeight(), lastReadyVerticalWeight) != 0;
            if (!paramsChanged && priorityContext.hasValidLook()) {
                float dot = priorityContext.getLookX() * lastReadyLookX
                        + priorityContext.getLookY() * lastReadyLookY
                        + priorityContext.getLookZ() * lastReadyLookZ;
                if (dot < READY_RESCORE_COS_THRESH) {
                    paramsChanged = true;
                }
            }
            if (paramsChanged) {
                for (int i = 0, n = readyMeshes.size(); i < n; i++) {
                    ReadyMeshEntry entry = readyMeshes.get(i);
                    entry.priorityScore = priorityContext.scoreSection(
                            entry.mesh.chunkX, entry.mesh.sectionY, entry.mesh.chunkZ);
                }
                lastReadySecX = secX;
                lastReadySecY = secY;
                lastReadySecZ = secZ;
                lastReadyFovBias = priorityContext.getFovBias();
                lastReadyVerticalWeight = priorityContext.getVerticalWeight();
                if (priorityContext.hasValidLook()) {
                    lastReadyLookX = priorityContext.getLookX();
                    lastReadyLookY = priorityContext.getLookY();
                    lastReadyLookZ = priorityContext.getLookZ();
                }
                readyMeshes.sort(READY_DESC_BY_SCORE);
            } else if (addedNewReady) {
                readyMeshes.sort(READY_DESC_BY_SCORE);
            }
        }

        while (!readyMeshes.isEmpty()) {
            if (uploaded > 0 && System.nanoTime() >= deadline) {
                break;
            }
            if (staleDropped >= 64 && System.nanoTime() >= deadline) {
                break;
            }
            ReadyMeshEntry entry = prioritize
                    ? readyMeshes.remove(readyMeshes.size() - 1)
                    : readyMeshes.remove(0);
            completedQueueSize.decrementAndGet();
            ChunkRenderBackend.SectionMeshData mesh = entry.mesh;
            long key = entry.key;

            if (!isSectionValid.test(key) || currentVersionLookup.get(key) != mesh.version || mesh.version <= 0) {
                releaseReadyEntry(entry);
                mesh.close();
                backend.recordStaleSectionDiscarded();
                staleDropped++;
                continue;
            }
            long meshBytes = computeMeshVertexBytes(mesh);
            if (uploaded > 0 && meshBytes > 0L && !backend.canAcceptUpload(meshBytes)) {
                if (prioritize) {
                    readyMeshes.add(entry);
                } else {
                    readyMeshes.add(0, entry);
                }
                completedQueueSize.incrementAndGet();
                break;
            }
            releaseReadyEntry(entry);
            try (ChunkRenderBackend.SectionMeshData toUpload = mesh) {
                if (toUpload.passes == null) {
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
        }
        if ((uploaded > 0 || staleDropped > 0)
                && completedQueueSize.get() < maxCompletedBackpressure
                && !isOffHeapBackpressured()) {
            signalAllWorkers();
        }
        return uploaded;
    }

    private static long computeMeshVertexBytes(ChunkRenderBackend.SectionMeshData mesh) {
        if (mesh == null || mesh.passes == null) {
            return 0L;
        }
        long total = 0L;
        for (int i = 0; i < mesh.passes.length; i++) {
            ChunkRenderBackend.PassMeshData p = mesh.passes[i];
            if (p != null && p.vertexBuffer != null) {
                total += (long) p.totalVertices * VertexFormat20B.STRIDE;
            }
        }
        return total;
    }

    public boolean didLastDrainChangeVisibility() {
        return lastDrainVisibilityChanged;
    }

    public void clearPending() {
        for (MeshTask tracked : queuedTasks.values()) {
            if (tracked != null) {
                tracked.cancel();
            }
        }
        queuedTasks.clear();
        synchronized (retryLock) {
            sectionRetryCounts.clear();
            retryTrackedCount.set(0);
            retrySectionKeys.clear();
        }
        meshBuilder.clearWarnings();
        ArrayList<MeshTask> drained;
        queueLock.lock();
        try {
            drained = new ArrayList<>(taskQueue);
            taskQueue.clear();
            for (int i = 0; i < workerSlots.length; i++) {
                MeshTask running = workerSlots[i].currentTask;
                if (running != null) {
                    drained.add(running);
                }
            }
        } finally {
            queueLock.unlock();
        }
        for (int i = 0, n = drained.size(); i < n; i++) {
            drained.get(i).cancel();
        }
        for (int i = 0, n = readyMeshes.size(); i < n; i++) {
            completedQueueSize.decrementAndGet();
            ReadyMeshEntry entry = readyMeshes.get(i);
            entry.mesh.close();
            releaseReadyEntry(entry);
        }
        readyMeshes.clear();
        ChunkRenderBackend.SectionMeshData mesh;
        while ((mesh = completedMeshes.pollFirst()) != null) {
            completedQueueSize.decrementAndGet();
            mesh.close();
        }
        lastReprioritizeSecX = Integer.MIN_VALUE;
        lastReprioritizeSecY = Integer.MIN_VALUE;
        lastReprioritizeSecZ = Integer.MIN_VALUE;
        lastReadySecX = Integer.MIN_VALUE;
        lastReadySecY = Integer.MIN_VALUE;
        lastReadySecZ = Integer.MIN_VALUE;
        lastReadyFovBias = Float.NaN;
        lastReadyVerticalWeight = Float.NaN;
        signalAllWorkers();
    }

    public void drainRetrySectionKeys(LongConsumer consumer) {
        drainRetrySectionKeys(consumer, Integer.MAX_VALUE);
    }

    public int drainRetrySectionKeys(LongConsumer consumer, int maxCount) {
        int drained = 0;
        while (drained < maxCount) {
            long key;
            synchronized (retryLock) {
                if (retrySectionKeys.isEmpty()) {
                    return drained;
                }
                key = retrySectionKeys.dequeueLong();
            }
            consumer.accept(key);
            drained++;
        }
        return drained;
    }

    private void enqueueRetryKey(long sectionKey) {
        synchronized (retryLock) {
            retrySectionKeys.enqueue(sectionKey);
        }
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
        return Math.max(0, completedQueueSize.get());
    }

    public int getTotalInFlightCount() {
        return getPendingTaskCount() + getCompletedQueueSize();
    }

    public int getWorkerThreadCount() {
        return workerThreads;
    }

    public int getMaxCompletedBackpressure() {
        return maxCompletedBackpressure;
    }

    public static int computeMaxCompletedBackpressure(int threads) {
        return Math.max(24, Math.max(1, threads) * 8);
    }

    public int getMaxPendingTasks() {
        return maxPendingTasks;
    }

    public static int computeMaxPendingTasks(int threads) {
        return Math.max(48, Math.max(1, threads) * 16);
    }

    public void checkStalledWorkers(long thresholdNs) {
        long now = System.nanoTime();
        if (now - lastStallCheckNs < thresholdNs) {
            return;
        }
        lastStallCheckNs = now;
        for (int i = 0; i < workerSlots.length; i++) {
            WorkerSlot slot = workerSlots[i];
            if (!slot.active) {
                continue;
            }
            long elapsedNs = now - slot.startNs;
            if (elapsedNs >= thresholdNs) {
                long key = slot.sectionKey;
                int cx = SectionPosKey.unpackChunkX(key);
                int sy = SectionPosKey.unpackSectionY(key);
                int cz = SectionPosKey.unpackChunkZ(key);
                Thread thread = slot.thread;
                if (thread == null) {
                    continue;
                }
                StackTraceElement[] stack = thread.getStackTrace();
                StringBuilder sb = new StringBuilder();
                for (int j = 0; j < Math.min(8, stack.length); j++) {
                    sb.append("\n  at ").append(stack[j]);
                }
                AureumMod.LOGGER.warn("Mesher thread {} stalled {} ms on section ({}, {}, {}){}",
                        thread.getName(), elapsedNs / 1_000_000L, cx, sy, cz, sb);
            }
        }
    }

    private void executeTask(MeshTask task, WorkerSlot slot) {
        try {
            if (task.isCancelled() || closed) {
                if (task.tryClaimRelease()) {
                    pendingTaskCount.decrementAndGet();
                    slicePool.release(task.slice);
                }
                if (task.isCancelled()) {
                    skippedStaleTasks.incrementAndGet();
                }
                return;
            }
            if (!task.tryClaimExecution()) {
                return;
            }
            slot.currentTask = task;
            slot.sectionKey = task.sectionKey;
            slot.startNs = System.nanoTime();
            slot.active = true;
            try {
                if (closed || task.isCancelled()) {
                    skippedStaleTasks.incrementAndGet();
                    return;
                }
                executeBuild(task);
            } catch (OutOfMemoryError oom) {
                AureumMod.LOGGER.error("OutOfMemoryError while meshing section ({}, {}, {})",
                        task.slice.getChunkX(), task.slice.getSectionY(), task.slice.getChunkZ(), oom);
                if (arenaManager != null) {
                    arenaManager.trim();
                }
            } catch (Throwable t) {
                AureumMod.LOGGER.error("Meshing task failed for section ({}, {}, {})",
                        task.slice.getChunkX(), task.slice.getSectionY(), task.slice.getChunkZ(), t);
                if (!closed && !task.isCancelled()) {
                    int retries;
                    synchronized (retryLock) {
                        retries = sectionRetryCounts.get(task.sectionKey) + 1;
                        sectionRetryCounts.put(task.sectionKey, retries);
                        retryTrackedCount.set(sectionRetryCounts.size());
                    }
                    if (retries <= MAX_SECTION_RETRIES) {
                        enqueueRetryKey(task.sectionKey);
                    }
                }
            } finally {
                slot.active = false;
                task.markFinished();
                if (task.tryClaimRelease()) {
                    pendingTaskCount.decrementAndGet();
                    slicePool.release(task.slice);
                }
            }
        } finally {
            slot.currentTask = null;
        }
    }

    private void executeBuild(MeshTask task) {
        WorldSlice slice = task.slice;
        long sectionKey = task.sectionKey;
        int version = task.version;
        if (closed || task.isCancelled()) {
            skippedStaleTasks.incrementAndGet();
            return;
        }
        slice.unpackIfNeeded();
        if (closed || task.isCancelled()) {
            skippedStaleTasks.incrementAndGet();
            return;
        }
        SectionMeshBuilder.BuildResult result = meshBuilder.build(slice, version);
        ChunkRenderBackend.SectionMeshData mesh = result.mesh();
        if (closed || task.isCancelled()) {
            mesh.close();
            if (task.isCancelled()) {
                skippedStaleTasks.incrementAndGet();
            }
            return;
        }
        if (retryTrackedCount.get() > 0) {
            synchronized (retryLock) {
                if (!sectionRetryCounts.isEmpty()) {
                    sectionRetryCounts.remove(sectionKey);
                    retryTrackedCount.set(sectionRetryCounts.size());
                }
            }
        }
        completedMeshes.offerLast(mesh);
        completedQueueSize.incrementAndGet();
        if (closed || task.isCancelled()) {
            if (completedMeshes.removeFirstOccurrence(mesh)) {
                completedQueueSize.decrementAndGet();
                mesh.close();
            }
            if (closed) {
                ChunkRenderBackend.SectionMeshData leftover;
                while ((leftover = completedMeshes.pollFirst()) != null) {
                    completedQueueSize.decrementAndGet();
                    leftover.close();
                }
            } else {
                skippedStaleTasks.incrementAndGet();
            }
            return;
        }
        builtSectionsTotal.incrementAndGet();
        if (result.needsMainThreadRetry() && !closed) {
            enqueueRetryKey(sectionKey);
        }
    }

    @Override
    public void close() {
        closed = true;
        clearPending();
        signalAllWorkers();
        for (int i = 0; i < workers.length; i++) {
            workers[i].interrupt();
        }
        long deadline = System.nanoTime() + 500_000_000L;
        for (int i = 0; i < workers.length; i++) {
            long remMs = (deadline - System.nanoTime()) / 1_000_000L;
            if (remMs <= 0L) {
                break;
            }
            try {
                workers[i].join(remMs);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        clearPending();
    }

    private static int compareTasks(MeshTask a, MeshTask b) {
        return compareTaskPriority(a.urgent, a.priorityScore, a.sequenceId, b.urgent, b.priorityScore, b.sequenceId);
    }

    static int compareTaskPriority(boolean urgentA, float scoreA, long seqA, boolean urgentB, float scoreB, long seqB) {
        if (urgentA != urgentB) {
            return urgentA ? -1 : 1;
        }
        int cmp = Float.compare(scoreA, scoreB);
        return cmp != 0 ? cmp : Long.compare(seqA, seqB);
    }

    private final class MeshTask {
        private static final int STATE_QUEUED = 0;
        private static final int STATE_RUNNING = 1;
        private static final int STATE_CANCELLED = 2;
        private static final int STATE_FINISHED = 3;

        private final WorldSlice slice;
        private final long sectionKey;
        private float priorityScore;
        private final int version;
        private final boolean urgent;
        private final boolean neighbor;
        private final long sequenceId;
        private final AtomicInteger state = new AtomicInteger(STATE_QUEUED);
        private final AtomicBoolean released = new AtomicBoolean(false);
        private final AtomicBoolean urgentCounted;
        private volatile boolean cancelled = false;

        MeshTask(WorldSlice slice, long sectionKey, float priorityScore, int version, boolean urgent, boolean neighbor, long sequenceId) {
            this.slice = slice;
            this.sectionKey = sectionKey;
            this.priorityScore = priorityScore;
            this.version = version;
            this.urgent = urgent;
            this.neighbor = neighbor;
            this.sequenceId = sequenceId;
            this.urgentCounted = new AtomicBoolean(urgent);
        }

        void decrementUrgentIfCounted() {
            if (urgentCounted.compareAndSet(true, false)) {
                urgentQueuedCount.decrementAndGet();
            }
        }

        boolean tryClaimExecution() {
            return !cancelled && state.compareAndSet(STATE_QUEUED, STATE_RUNNING);
        }

        void markFinished() {
            state.set(STATE_FINISHED);
        }

        boolean isCancelled() {
            return cancelled || state.get() == STATE_CANCELLED;
        }

        boolean isFinishedOrCancelled() {
            int s = state.get();
            return cancelled || s == STATE_CANCELLED || s == STATE_FINISHED;
        }

        boolean tryClaimRelease() {
            return released.compareAndSet(false, true);
        }

        void cancel() {
            cancelled = true;
            decrementUrgentIfCounted();
            if (state.compareAndSet(STATE_QUEUED, STATE_CANCELLED)) {
                if (tryClaimRelease()) {
                    pendingTaskCount.decrementAndGet();
                    slicePool.release(slice);
                }
            }
        }
    }
}
