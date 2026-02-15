package com.aureum.engine.culling;

import com.aureum.api.spi.AureumSpiRegistry;
import com.aureum.api.spi.IOcclusionHintProvider;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.meshing.FacingBucket;

public final class GraphVisibilityCuller {
    @FunctionalInterface
    public interface VisibilityLookup {
        long getVisibilityMask(int chunkX, int sectionY, int chunkZ);
    }

    @FunctionalInterface
    public interface SectionConsumer {
        void accept(int chunkX, int sectionY, int chunkZ, int facingMask);
    }

    private static final int[] DX = {0, 0, -1, 1, 0, 0};
    private static final int[] DY = {0, 0, 0, 0, -1, 1};
    private static final int[] DZ = {-1, 1, 0, 0, 0, 0};

    private static final int MAX_DIAMETER = 67;
    private static final int GRID_Y = 16;
    private static final int GRID_SIZE = MAX_DIAMETER * MAX_DIAMETER * GRID_Y;

    private final int[] visitedStamp = new int[GRID_SIZE];
    private final int[] queueX = new int[GRID_SIZE];
    private final int[] queueY = new int[GRID_SIZE];
    private final int[] queueZ = new int[GRID_SIZE];
    private final byte[] queueInFace = new byte[GRID_SIZE];
    private int currentStamp = 0;

    private final int[] bfsResultX = new int[GRID_SIZE];
    private final int[] bfsResultY = new int[GRID_SIZE];
    private final int[] bfsResultZ = new int[GRID_SIZE];
    private int bfsResultCount = 0;
    private int cachedStartCx = Integer.MIN_VALUE;
    private int cachedStartSy = Integer.MIN_VALUE;
    private int cachedStartCz = Integer.MIN_VALUE;
    private int cachedRadius = -1;

    public void invalidateCache() {
        cachedRadius = -1;
    }

    @FunctionalInterface
    public interface BfsSectionConsumer {
        void accept(int chunkX, int sectionY, int chunkZ);
    }

    public void forEachBfsSection(BfsSectionConsumer consumer) {
        for (int i = 0; i < bfsResultCount; i++) {
            consumer.accept(bfsResultX[i], bfsResultY[i], bfsResultZ[i]);
        }
    }

    public int collectVisibleSections(
            CameraState camera,
            FrustumCuller frustum,
            int renderDistanceChunks,
            VisibilityLookup visibilityLookup,
            SectionConsumer consumer
    ) {
        return collectVisibleSections(camera, frustum, renderDistanceChunks, visibilityLookup, consumer, true);
    }

    public int collectVisibleSections(
            CameraState camera,
            FrustumCuller frustum,
            int renderDistanceChunks,
            VisibilityLookup visibilityLookup,
            SectionConsumer consumer,
            boolean rebuildBfs
    ) {
        int radius = Math.max(1, Math.min(32, renderDistanceChunks));
        int startCx = camera.chunkX();
        int startSy = Math.max(0, Math.min(15, camera.sectionY()));
        int startCz = camera.chunkZ();

        boolean needBfs = rebuildBfs
                || radius != cachedRadius
                || startCx != cachedStartCx
                || startSy != cachedStartSy
                || startCz != cachedStartCz;

        if (needBfs) {
            runBfs(startCx, startSy, startCz, radius, visibilityLookup);
        }

        double camX = camera.x();
        double camY = camera.y();
        double camZ = camera.z();
        int visibleCount = 0;

        for (int i = 0; i < bfsResultCount; i++) {
            int cx = bfsResultX[i];
            int sy = bfsResultY[i];
            int cz = bfsResultZ[i];
            if (i > 0 && frustum != null) {
                float minX = (float) ((cx << 4) - camX);
                float minY = (float) ((sy << 4) - camY);
                float minZ = (float) ((cz << 4) - camZ);
                if (!frustum.isBoxVisible(minX, minY, minZ, minX + 16f, minY + 16f, minZ + 16f)) {
                    continue;
                }
            }
            int facingMask = FacingBucket.computeVisibleMask(camX, camY, camZ, cx, sy, cz);
            consumer.accept(cx, sy, cz, facingMask);
            visibleCount++;
        }
        return visibleCount;
    }

    private void runBfs(
            int startCx,
            int startSy,
            int startCz,
            int radius,
            VisibilityLookup visibilityLookup
    ) {
        int diameter = radius * 2 + 1;
        int minCx = startCx - radius;
        int minCz = startCz - radius;

        currentStamp++;
        if (currentStamp == Integer.MAX_VALUE) {
            java.util.Arrays.fill(visitedStamp, 0);
            currentStamp = 1;
        }
        int stamp = currentStamp;

        IOcclusionHintProvider hints = AureumSpiRegistry.getOcclusionHintProvider();

        int head = 0;
        int tail = 0;
        int startIdx = ((startSy * diameter) + (startCz - minCz)) * diameter + (startCx - minCx);
        visitedStamp[startIdx] = stamp;
        queueX[tail] = startCx;
        queueY[tail] = startSy;
        queueZ[tail] = startCz;
        queueInFace[tail] = -1;
        tail++;

        int resultCount = 0;

        while (head < tail) {
            int cx = queueX[head];
            int sy = queueY[head];
            int cz = queueZ[head];
            int inFace = queueInFace[head];
            head++;

            if (hints.isSectionKnownOccludedOrEmpty(cx, sy, cz)) {
                continue;
            }

            bfsResultX[resultCount] = cx;
            bfsResultY[resultCount] = sy;
            bfsResultZ[resultCount] = cz;
            resultCount++;

            long visMask = visibilityLookup != null
                    ? visibilityLookup.getVisibilityMask(cx, sy, cz)
                    : SectionVisibility.ALL_VISIBLE;
            if (inFace >= 0 && visMask == SectionVisibility.NONE_VISIBLE) {
                continue;
            }

            for (int outFace = 0; outFace < 6; outFace++) {
                if (inFace >= 0) {
                    if (outFace == inFace) {
                        continue;
                    }
                    if (!SectionVisibility.isVisible(visMask, inFace, outFace)) {
                        continue;
                    }
                }

                int nx = cx + DX[outFace];
                int ny = sy + DY[outFace];
                int nz = cz + DZ[outFace];
                if (ny < 0 || ny >= 16) {
                    continue;
                }
                int rx = nx - minCx;
                int rz = nz - minCz;
                if (rx < 0 || rx >= diameter || rz < 0 || rz >= diameter) {
                    continue;
                }
                int nIdx = ((ny * diameter) + rz) * diameter + rx;
                if (visitedStamp[nIdx] == stamp) {
                    continue;
                }
                visitedStamp[nIdx] = stamp;
                queueX[tail] = nx;
                queueY[tail] = ny;
                queueZ[tail] = nz;
                queueInFace[tail] = (byte) SectionVisibility.opposite(outFace);
                tail++;
            }
        }

        this.bfsResultCount = resultCount;
        this.cachedStartCx = startCx;
        this.cachedStartSy = startSy;
        this.cachedStartCz = startCz;
        this.cachedRadius = radius;
    }

    public static long packKey(int chunkX, int sectionY, int chunkZ) {
        return (((long) chunkX & 0x3FFFFFFL) << 38)
                | (((long) chunkZ & 0x3FFFFFFL) << 12)
                | ((long) sectionY & 0xFFFL);
    }

    public static int unpackChunkX(long key) {
        return (int) (key >> 38);
    }

    public static int unpackChunkZ(long key) {
        return (int) ((key << 26) >> 38);
    }

    public static int unpackSectionY(long key) {
        return (int) (key & 0xFFFL);
    }
}
