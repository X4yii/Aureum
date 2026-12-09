package com.aureum.engine.meshing;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

public final class AsyncTranslucentSorter {
    private static final int MAX_QUEUED_JOBS = 128;
    private static final AsyncTranslucentSorter INSTANCE = new AsyncTranslucentSorter();

    public record SortResult(int[] indices, int baseVertex, float camX, float camY, float camZ, int generation) {
    }

    private final ThreadPoolExecutor executor;
    private final AtomicInteger threadSeq = new AtomicInteger(1);

    public AsyncTranslucentSorter() {
        int threads = Math.max(1, Math.min(2, Runtime.getRuntime().availableProcessors() / 4));
        this.executor = new ThreadPoolExecutor(
                threads,
                threads,
                30L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(MAX_QUEUED_JOBS),
                r -> {
                    Thread t = new Thread(r, "TranslucentSort-" + threadSeq.getAndIncrement());
                    t.setDaemon(true);
                    t.setPriority(Thread.NORM_PRIORITY - 1);
                    return t;
                },
                new ThreadPoolExecutor.AbortPolicy()
        );
        this.executor.allowCoreThreadTimeOut(true);
    }

    public static AsyncTranslucentSorter getInstance() {
        return INSTANCE;
    }

    public boolean submit(
            float[] centroids,
            float localCamX,
            float localCamY,
            float localCamZ,
            int baseVertex,
            int generation,
            Consumer<SortResult> onComplete,
            Runnable onFinally
    ) {
        if (centroids == null || centroids.length < 6 || onComplete == null) {
            if (onFinally != null) {
                onFinally.run();
            }
            return false;
        }
        int quadCount = centroids.length / 3;
        if (quadCount <= 1) {
            if (onFinally != null) {
                onFinally.run();
            }
            return false;
        }
        SortJob job = new SortJob(
                centroids, quadCount, localCamX, localCamY, localCamZ, baseVertex, generation, onComplete, onFinally
        );
        try {
            executor.execute(job);
            return true;
        } catch (RuntimeException rejected) {
            job.finishOnce();
            return false;
        }
    }

    public void clearPending() {
        ArrayList<Runnable> dropped = new ArrayList<>();
        executor.getQueue().drainTo(dropped);
        finalizeDroppedJobs(dropped);
    }

    public void shutdown() {
        List<Runnable> dropped = executor.shutdownNow();
        finalizeDroppedJobs(dropped);
    }

    private static void finalizeDroppedJobs(List<Runnable> dropped) {
        RuntimeException firstError = null;
        for (int i = 0, n = dropped.size(); i < n; i++) {
            if (dropped.get(i) instanceof SortJob job) {
                try {
                    job.finishOnce();
                } catch (RuntimeException e) {
                    if (firstError == null) {
                        firstError = e;
                    } else {
                        firstError.addSuppressed(e);
                    }
                }
            }
        }
        if (firstError != null) {
            throw firstError;
        }
    }

    private static final class SortJob implements Runnable {
        private final float[] centroids;
        private final int quadCount;
        private final float localCamX;
        private final float localCamY;
        private final float localCamZ;
        private final int baseVertex;
        private final int generation;
        private final Consumer<SortResult> onComplete;
        private final Runnable onFinally;
        private final AtomicBoolean finalized = new AtomicBoolean(false);

        SortJob(
                float[] centroids,
                int quadCount,
                float localCamX,
                float localCamY,
                float localCamZ,
                int baseVertex,
                int generation,
                Consumer<SortResult> onComplete,
                Runnable onFinally
        ) {
            this.centroids = centroids;
            this.quadCount = quadCount;
            this.localCamX = localCamX;
            this.localCamY = localCamY;
            this.localCamZ = localCamZ;
            this.baseVertex = baseVertex;
            this.generation = generation;
            this.onComplete = onComplete;
            this.onFinally = onFinally;
        }

        @Override
        public void run() {
            try {
                int[] out = new int[quadCount * 6];
                int written = TranslucentIndexSorter.sortQuadIndicesInto(
                        centroids, localCamX, localCamY, localCamZ, baseVertex, out);
                if (written == out.length) {
                    onComplete.accept(new SortResult(out, baseVertex, localCamX, localCamY, localCamZ, generation));
                }
            } finally {
                finishOnce();
            }
        }

        void finishOnce() {
            if (finalized.compareAndSet(false, true) && onFinally != null) {
                onFinally.run();
            }
        }
    }
}
