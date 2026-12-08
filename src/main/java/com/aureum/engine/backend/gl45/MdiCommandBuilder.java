package com.aureum.engine.backend.gl45;

import com.aureum.AureumMod;
import com.aureum.config.GpuCullingPolicy;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.backend.RenderPassType;
import com.aureum.engine.backend.gl45.gpudriven.GpuCullMath;
import com.aureum.engine.backend.gl45.gpudriven.GpuCullPipeline;
import com.aureum.engine.backend.gl45.gpudriven.GpuSectionTable;
import com.aureum.engine.backend.gl45.gpudriven.HiZPyramid;
import com.aureum.engine.culling.FrustumCuller;
import com.aureum.engine.meshing.FacingBucket;
import com.aureum.features.dynamiclights.DynamicLightManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL45;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class MdiCommandBuilder {
    private static final boolean DEBUG_GL = Boolean.getBoolean("aureum.debug");
    public static final int MAX_TRANSLUCENT_SORTS_PER_FRAME = 16;

    public record SubBatch(int startCommand, int commandCount, boolean usesRingIbo, int regionIdx, boolean needsLit) {
    }

    static final class PassDrawContext {
        RenderPassType pass;
        CameraState camera;
        CameraState realCamera;
        List<RenderRegion> visibleRegions;
        PersistentRingBuffer ringBuffer;
        TranslucentIndexRingBuffer translucentRingBuffer;
        SharedIndexBuffer sharedIbo;
        ChunkShaderProgram shader;
        DynamicLightManager activeLightManager;
        long frameNumber;
        float[] mvpMatrix;
        int camBlockX, camBlockY, camBlockZ;
        float camFracX, camFracY, camFracZ;
        int realCamBlockX, realCamBlockY, realCamBlockZ;
        float realCamFracX, realCamFracY, realCamFracZ;
        int gridRelOx, gridRelOy, gridRelOz;
        int smoothLight;
        float alphaCutoff;
        int fogMode;
        float fogR, fogG, fogB, fogStart, fogEnd, fogDensity;
        boolean hasLights;

        void set(
                RenderPassType pass,
                CameraState camera,
                CameraState realCamera,
                List<RenderRegion> visibleRegions,
                PersistentRingBuffer ringBuffer,
                TranslucentIndexRingBuffer translucentRingBuffer,
                SharedIndexBuffer sharedIbo,
                ChunkShaderProgram shader,
                DynamicLightManager activeLightManager,
                long frameNumber,
                float[] mvpMatrix,
                int camBlockX, int camBlockY, int camBlockZ,
                float camFracX, float camFracY, float camFracZ,
                int realCamBlockX, int realCamBlockY, int realCamBlockZ,
                float realCamFracX, float realCamFracY, float realCamFracZ,
                int gridRelOx, int gridRelOy, int gridRelOz,
                int smoothLight,
                float alphaCutoff,
                int fogMode, float fogR, float fogG, float fogB, float fogStart, float fogEnd, float fogDensity,
                boolean hasLights
        ) {
            this.pass = pass;
            this.camera = camera;
            this.realCamera = realCamera;
            this.visibleRegions = visibleRegions;
            this.ringBuffer = ringBuffer;
            this.translucentRingBuffer = translucentRingBuffer;
            this.sharedIbo = sharedIbo;
            this.shader = shader;
            this.activeLightManager = activeLightManager;
            this.frameNumber = frameNumber;
            this.mvpMatrix = mvpMatrix;
            this.camBlockX = camBlockX;
            this.camBlockY = camBlockY;
            this.camBlockZ = camBlockZ;
            this.camFracX = camFracX;
            this.camFracY = camFracY;
            this.camFracZ = camFracZ;
            this.realCamBlockX = realCamBlockX;
            this.realCamBlockY = realCamBlockY;
            this.realCamBlockZ = realCamBlockZ;
            this.realCamFracX = realCamFracX;
            this.realCamFracY = realCamFracY;
            this.realCamFracZ = realCamFracZ;
            this.gridRelOx = gridRelOx;
            this.gridRelOy = gridRelOy;
            this.gridRelOz = gridRelOz;
            this.smoothLight = smoothLight;
            this.alphaCutoff = alphaCutoff;
            this.fogMode = fogMode;
            this.fogR = fogR;
            this.fogG = fogG;
            this.fogB = fogB;
            this.fogStart = fogStart;
            this.fogEnd = fogEnd;
            this.fogDensity = fogDensity;
            this.hasLights = hasLights;
        }
    }

    private int[] regionBatchStarts = new int[64];
    private int[] regionBatchCounts = new int[64];
    private int[] regionRelativeBases = new int[64];
    private boolean[] regionNeedsLit = new boolean[64];

    private final TranslucentPassDrawer translucentDrawer = new TranslucentPassDrawer();

    private int frameCommandCursor = 0;
    private int currentFrameDrawCalls = 0;
    private int lastFrameDrawCalls = 0;
    private int droppedCommandsTotal = 0;
    private boolean overflowedLastFrame = false;

    void beginFrame() {
        lastFrameDrawCalls = currentFrameDrawCalls;
        currentFrameDrawCalls = 0;
        frameCommandCursor = 0;
        translucentDrawer.beginFrame();
    }

    int getFrameCommandCursor() {
        return frameCommandCursor;
    }

    int nextCommandCursor() {
        return frameCommandCursor++;
    }

    void recordCommandOverflow() {
        droppedCommandsTotal++;
        overflowedLastFrame = true;
    }

    void incrementFrameDrawCalls() {
        currentFrameDrawCalls++;
    }

    boolean consumeCommandOverflow() {
        boolean v = overflowedLastFrame;
        overflowedLastFrame = false;
        return v;
    }

    int consumeTranslucentOverflowNeededIndices() {
        return translucentDrawer.consumeOverflowNeededIndices();
    }

    int getLastFrameDrawCalls() {
        return lastFrameDrawCalls;
    }

    int getDroppedCommandsTotal() {
        return droppedCommandsTotal;
    }

    public static List<SubBatch> splitTranslucentSubBatches(boolean[] cmdUsesRing, int[] cmdRegionIdx, boolean[] cmdNeedsLit) {
        SubBatchAccumulator acc = new SubBatchAccumulator();
        for (int i = 0; i < cmdUsesRing.length; i++) {
            acc.append(i, cmdUsesRing[i], cmdRegionIdx[i], cmdNeedsLit[i]);
        }
        return acc.toList();
    }

    public static void sortOrderDescending(float[] keys, int[] order, int[] scratch, int count) {
        if (count <= 1) {
            return;
        }
        if (count <= 24) {
            for (int i = 1; i < count; i++) {
                int idx = order[i];
                float key = keys[idx];
                boolean keyIsNan = Float.isNaN(key);
                int j = i - 1;
                while (j >= 0) {
                    float prev = keys[order[j]];
                    if (keyIsNan || (!Float.isNaN(prev) && prev >= key)) {
                        break;
                    }
                    order[j + 1] = order[j];
                    j--;
                }
                order[j + 1] = idx;
            }
            return;
        }
        int[] src = order;
        int[] dst = scratch;
        for (int width = 1; width < count; width <<= 1) {
            for (int left = 0; left < count; left += width << 1) {
                int mid = Math.min(left + width, count);
                int right = Math.min(left + (width << 1), count);
                int i = left;
                int j = mid;
                int k = left;
                while (i < mid && j < right) {
                    float ka = keys[src[i]];
                    float kb = keys[src[j]];
                    if (Float.isNaN(kb) || (!Float.isNaN(ka) && ka >= kb)) {
                        dst[k++] = src[i++];
                    } else {
                        dst[k++] = src[j++];
                    }
                }
                while (i < mid) {
                    dst[k++] = src[i++];
                }
                while (j < right) {
                    dst[k++] = src[j++];
                }
            }
            int[] tmp = src;
            src = dst;
            dst = tmp;
        }
        if (src != order) {
            System.arraycopy(src, 0, order, 0, count);
        }
    }

    public static int allocateNearToFarSortBudget(
            RenderRegion.SectionSlot[] slots,
            int[] baseVertices,
            int[] orderDescending,
            int count,
            double camX, double camY, double camZ,
            int maxSorts,
            int[][] outSortedIndices
    ) {
        int sortsUsed = 0;
        for (int i = count - 1; i >= 0; i--) {
            int idx = orderDescending[i];
            RenderRegion.SectionSlot slot = slots[idx];
            outSortedIndices[idx] = slot.getOrUpdateTranslucentIndices(
                    camX, camY, camZ, baseVertices[idx], sortsUsed < maxSorts);
            if (slot.didLastCallResort()) {
                sortsUsed++;
            }
        }
        return sortsUsed;
    }

    private void ensureForwardCapacity(int rCount) {
        if (regionBatchStarts.length < rCount) {
            regionBatchStarts = new int[rCount];
            regionBatchCounts = new int[rCount];
            regionRelativeBases = new int[rCount];
            regionNeedsLit = new boolean[rCount];
        }
    }

    void renderForwardPass(
            PassDrawContext ctx,
            boolean gpuDrivenFallback,
            FrustumCuller frustum,
            float maxDistSq,
            float fogEndSq,
            boolean circularEnabled,
            boolean fogCullEnabled
    ) {
        int passOrdinal = ctx.pass.ordinal();
        int passBit = 1 << passOrdinal;
        int maxCmds = ctx.ringBuffer.getMaxCommandsPerFrame();
        int rCount = ctx.visibleRegions.size();
        ensureForwardCapacity(rCount);

        CameraState distCam = ctx.realCamera != null ? ctx.realCamera : ctx.camera;
        double rx = distCam.x();
        double ry = distCam.y();
        double rz = distCam.z();
        double ox = ctx.camera.x();
        double oy = ctx.camera.y();
        double oz = ctx.camera.z();

        int passStartCmd = frameCommandCursor;
        int totalPassCommands = 0;
        boolean overflow = false;
        int preparedRegions = 0;

        for (int r = 0; r < rCount; r++) {
            RenderRegion region = ctx.visibleRegions.get(r);
            boolean useActiveFallback = gpuDrivenFallback && region.visibleCount == 0;
            int regionMask = useActiveFallback ? region.activePassMask : region.visiblePassMask;
            if ((regionMask & passBit) == 0) {
                regionBatchStarts[r] = 0;
                regionBatchCounts[r] = 0;
                regionNeedsLit[r] = false;
                preparedRegions = r + 1;
                continue;
            }
            boolean regionLit = ctx.hasLights
                    && ctx.activeLightManager.computeRegionLightMask(region.regionX, region.regionY, region.regionZ) != 0;
            regionNeedsLit[r] = regionLit;

            int batchStart = frameCommandCursor;
            int countInRegion = 0;

            if (useActiveFallback) {
                ArrayList<RenderRegion.SectionSlot> activeSlots = region.passActiveSlots[passOrdinal];
                for (int s = 0, n = activeSlots.size(); s < n && !overflow; s++) {
                    RenderRegion.SectionSlot slot = activeSlots.get(s);
                    if (!passesGpuDrivenSectionCull(
                            slot, passOrdinal, frustum, ox, oy, oz, rx, ry, rz,
                            maxDistSq, fogEndSq, circularEnabled, fogCullEnabled)) {
                        continue;
                    }
                    int mask = computeSectionFacingMask(slot, passOrdinal, rx, ry, rz);
                    int emitted = emitSectionForwardCommands(ctx, slot, passOrdinal, mask, regionLit, maxCmds);
                    if (emitted < 0) {
                        countInRegion += -(emitted + 1);
                        overflow = true;
                        break;
                    }
                    countInRegion += emitted;
                }
            } else {
                for (int s = 0; s < region.visibleCount && !overflow; s++) {
                    RenderRegion.SectionSlot slot = region.visibleSlots[s];
                    int emitted = emitSectionForwardCommands(ctx, slot, passOrdinal, region.visibleMasks[s], regionLit, maxCmds);
                    if (emitted < 0) {
                        countInRegion += -(emitted + 1);
                        overflow = true;
                        break;
                    }
                    countInRegion += emitted;
                }
            }

            regionBatchStarts[r] = batchStart;
            regionBatchCounts[r] = countInRegion;
            totalPassCommands += countInRegion;
            preparedRegions = r + 1;
            if (overflow) {
                AureumMod.LOGGER.warn("MDI command buffer overflowed ({} commands); growing next frame.", maxCmds);
                break;
            }
        }

        if (totalPassCommands > 0) {
            ctx.ringBuffer.flushCommands(passStartCmd, totalPassCommands);
            int boundLitState = -1;
            for (int r = 0; r < preparedRegions; r++) {
                int countInRegion = regionBatchCounts[r];
                if (countInRegion <= 0) {
                    continue;
                }
                int wantLit = regionNeedsLit[r] ? 1 : 0;
                if (wantLit != boundLitState) {
                    bindShaderForPass(ctx, wantLit == 1);
                    boundLitState = wantLit;
                }
                RenderRegion region = ctx.visibleRegions.get(r);
                GL30.glBindVertexArray(region.getVaoId());
                if (DEBUG_GL) {
                    int boundEbo = GL11.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING);
                    if (boundEbo != ctx.sharedIbo.getIboId()) {
                        AureumMod.LOGGER.error("VAO {} EBO mismatch: expected {} got {}", region.getVaoId(), ctx.sharedIbo.getIboId(), boundEbo);
                        GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ctx.sharedIbo.getIboId());
                    }
                }
                GL45.nglMultiDrawElementsIndirect(
                        GL11.GL_TRIANGLES,
                        GL11.GL_UNSIGNED_SHORT,
                        ctx.ringBuffer.commandByteOffset(regionBatchStarts[r]),
                        countInRegion,
                        PersistentRingBuffer.COMMAND_STRIDE_BYTES
                );
                currentFrameDrawCalls++;
            }
        }
    }

    private int emitSectionForwardCommands(
            PassDrawContext ctx,
            RenderRegion.SectionSlot slot,
            int passOrdinal,
            int mask,
            boolean regionLit,
            int maxCmds
    ) {
        RegionVramAllocator.Block block = slot.passBlocks[passOrdinal];
        if (block == null) {
            return 0;
        }
        int[] offsets = slot.bucketOffsets[passOrdinal];
        int[] counts = slot.bucketCounts[passOrdinal];
        int lightMask = regionLit
                ? ctx.activeLightManager.computeSectionLightMask(slot.chunkX << 4, slot.sectionY << 4, slot.chunkZ << 4)
                : 0;

        int emitted = 0;
        int b = 0;
        while (b < FacingBucket.COUNT) {
            if ((mask & (1 << b)) == 0 || counts[b] <= 0) {
                b++;
                continue;
            }
            int runStartOffset = offsets[b];
            int runVertices = counts[b];
            int next = b + 1;
            while (next < FacingBucket.COUNT
                    && (((mask & (1 << next)) != 0) || counts[next] == 0)
                    && offsets[next] == runStartOffset + runVertices) {
                runVertices += counts[next];
                next++;
            }
            b = next;

            int remainingVerts = runVertices;
            int chunkOffset = runStartOffset;
            while (remainingVerts > 0) {
                if (frameCommandCursor >= maxCmds) {
                    droppedCommandsTotal++;
                    overflowedLastFrame = true;
                    return -(emitted + 1);
                }
                int sliceVerts = Math.min(remainingVerts, SharedIndexBuffer.MAX_VERTICES);
                ctx.ringBuffer.writeDrawCommand(
                        frameCommandCursor++,
                        (sliceVerts >>> 2) * 6,
                        0,
                        block.offset() + chunkOffset,
                        slot.chunkX << 4,
                        slot.sectionY << 4,
                        slot.chunkZ << 4,
                        lightMask
                );
                emitted++;
                chunkOffset += sliceVerts;
                remainingVerts -= sliceVerts;
            }
        }
        return emitted;
    }

    private static int computeSectionFacingMask(
            RenderRegion.SectionSlot slot,
            int passOrdinal,
            double rx, double ry, double rz
    ) {
        int minPacked = slot.aabbMinPacked[passOrdinal];
        int maxPacked = slot.aabbMaxPacked[passOrdinal];
        float bMinX = (float) ((slot.chunkX << 4) - rx) + GpuCullMath.unpackLocalCoord(minPacked, 0);
        float bMinY = (float) ((slot.sectionY << 4) - ry) + GpuCullMath.unpackLocalCoord(minPacked, 1);
        float bMinZ = (float) ((slot.chunkZ << 4) - rz) + GpuCullMath.unpackLocalCoord(minPacked, 2);
        float bMaxX = (float) ((slot.chunkX << 4) - rx) + GpuCullMath.unpackLocalCoord(maxPacked, 0);
        float bMaxY = (float) ((slot.sectionY << 4) - ry) + GpuCullMath.unpackLocalCoord(maxPacked, 1);
        float bMaxZ = (float) ((slot.chunkZ << 4) - rz) + GpuCullMath.unpackLocalCoord(maxPacked, 2);
        int mask = 1 << FacingBucket.UNASSIGNED.index;
        if (0.0f <= bMaxZ + 0.5f) mask |= (1 << FacingBucket.NORTH.index);
        if (0.0f >= bMinZ - 0.5f) mask |= (1 << FacingBucket.SOUTH.index);
        if (0.0f <= bMaxX + 0.5f) mask |= (1 << FacingBucket.WEST.index);
        if (0.0f >= bMinX - 0.5f) mask |= (1 << FacingBucket.EAST.index);
        if (0.0f <= bMaxY + 0.5f) mask |= (1 << FacingBucket.DOWN.index);
        if (0.0f >= bMinY - 0.5f) mask |= (1 << FacingBucket.UP.index);
        return mask;
    }

    boolean renderForwardPassGpuDriven(
            PassDrawContext ctx,
            GpuSectionTable sectionTable,
            GpuCullPipeline gpuCull,
            HiZPyramid hiZ,
            GpuCullingPolicy.EffectiveMode effectiveMode,
            float maxDistSq,
            float fogEndSq,
            boolean circularEnabled,
            boolean fogCullEnabled,
            boolean allowTwoPhase,
            int mainFboId,
            int mainFbWidth,
            int mainFbHeight
    ) {
        if (!gpuCull.hasPassSlotsRemaining(1) || sectionTable == null || !sectionTable.isGlInitialized()) {
            return false;
        }
        int passOrdinal = ctx.pass.ordinal();
        int maxCmds = ctx.ringBuffer.getMaxCommandsPerFrame();
        int totalRegions = ctx.visibleRegions.size();
        int rCount = totalRegions;
        if (gpuCull.usesIndirectCount() && totalRegions > gpuCull.getRegionCapacity()) {
            gpuCull.requestRegionGrowth(totalRegions);
            rCount = gpuCull.getRegionCapacity();
        }
        ensureForwardCapacity(rCount);

        int passStartCmd = frameCommandCursor;
        int passStartWork = gpuCull.getFrameWorkCursor();
        int passWorkCount = 0;
        int passReservedCommands = 0;
        int maxWorkItems = gpuCull.getWorkItemCapacityPerFrame();
        boolean overflow = false;
        int preparedRegions = 0;

        for (int r = 0; r < rCount; r++) {
            RenderRegion region = ctx.visibleRegions.get(r);
            ArrayList<RenderRegion.SectionSlot> activeSlots = region.passActiveSlots[passOrdinal];
            int slotCount = activeSlots.size();
            if (slotCount == 0) {
                regionBatchStarts[r] = 0;
                regionBatchCounts[r] = 0;
                regionRelativeBases[r] = 0;
                regionNeedsLit[r] = false;
                preparedRegions = r + 1;
                continue;
            }
            boolean regionLit = ctx.hasLights
                    && ctx.activeLightManager.computeRegionLightMask(region.regionX, region.regionY, region.regionZ) != 0;
            regionNeedsLit[r] = regionLit;

            int batchStart = frameCommandCursor;
            int relBase = passReservedCommands;
            int countInRegion = 0;

            for (int s = 0; s < slotCount; s++) {
                RenderRegion.SectionSlot slot = activeSlots.get(s);
                int recId = slot.gpuRecordIds[passOrdinal];
                int maxSectionCmds = slot.maxPassCommands[passOrdinal];
                if (recId < 0 || maxSectionCmds <= 0) {
                    continue;
                }
                if (frameCommandCursor + maxSectionCmds > maxCmds) {
                    droppedCommandsTotal++;
                    overflowedLastFrame = true;
                    overflow = true;
                    break;
                }
                if (gpuCull.getFrameWorkCursor() >= maxWorkItems) {
                    gpuCull.requestWorkGrowth(gpuCull.getFrameWorkCursor() + Math.max(1024, slotCount - s));
                    droppedCommandsTotal++;
                    overflow = true;
                    break;
                }
                int lightMask = regionLit
                        ? ctx.activeLightManager.computeSectionLightMask(slot.chunkX << 4, slot.sectionY << 4, slot.chunkZ << 4)
                        : 0;
                if (!gpuCull.writeWorkItem(recId, r, lightMask, passReservedCommands)) {
                    gpuCull.requestWorkGrowth(maxWorkItems * 2);
                    droppedCommandsTotal++;
                    overflow = true;
                    break;
                }
                passWorkCount++;
                frameCommandCursor += maxSectionCmds;
                passReservedCommands += maxSectionCmds;
                countInRegion += maxSectionCmds;
            }

            regionBatchStarts[r] = batchStart;
            regionBatchCounts[r] = countInRegion;
            regionRelativeBases[r] = relBase;
            preparedRegions = r + 1;
            if (overflow) {
                AureumMod.LOGGER.warn("GPU MDI buffer capacity reached ({} cmds / {} sections); growing next frame.",
                        maxCmds, maxWorkItems);
                break;
            }
        }

        if (passWorkCount <= 0) {
            return true;
        }

        boolean canMainFboHiZ = effectiveMode == GpuCullingPolicy.EffectiveMode.GPU_HIZ
                && hiZ != null && hiZ.isReady()
                && mainFboId >= 0 && mainFbWidth > 0 && mainFbHeight > 0;
        boolean runTwoPhase = allowTwoPhase && !overflow && canMainFboHiZ
                && hiZ.isValidForSampling()
                && gpuCull.supportsTwoPhaseHiZ()
                && gpuCull.hasPassSlotsRemaining(2);
        int phase2StartCmd = 0;
        if (runTwoPhase) {
            if (frameCommandCursor + passReservedCommands <= maxCmds) {
                phase2StartCmd = frameCommandCursor;
                frameCommandCursor += passReservedCommands;
            } else {
                overflowedLastFrame = true;
                runTwoPhase = false;
            }
        }

        gpuCull.dispatchCull(
                sectionTable,
                passStartWork,
                passWorkCount,
                preparedRegions,
                regionRelativeBases,
                ctx.ringBuffer.getBaseOutputSlot(passStartCmd),
                ctx.ringBuffer,
                ctx.mvpMatrix,
                ctx.camBlockX, ctx.camBlockY, ctx.camBlockZ,
                ctx.camFracX, ctx.camFracY, ctx.camFracZ,
                ctx.realCamBlockX, ctx.realCamBlockY, ctx.realCamBlockZ,
                ctx.realCamFracX, ctx.realCamFracY, ctx.realCamFracZ,
                maxDistSq,
                fogEndSq,
                circularEnabled,
                fogCullEnabled,
                effectiveMode,
                hiZ,
                runTwoPhase
        );

        issueGpuDrivenRegionDraws(ctx, gpuCull, preparedRegions, 0, true);

        if (runTwoPhase) {
            hiZ.captureAndBuild(mainFboId, mainFbWidth, mainFbHeight, ctx.camera, ctx.mvpMatrix);
            gpuCull.dispatchPhase2Indirect(
                    sectionTable,
                    preparedRegions,
                    regionRelativeBases,
                    ctx.ringBuffer.getBaseOutputSlot(phase2StartCmd),
                    ctx.ringBuffer,
                    ctx.camBlockX, ctx.camBlockY, ctx.camBlockZ,
                    ctx.camFracX, ctx.camFracY, ctx.camFracZ,
                    ctx.realCamBlockX, ctx.realCamBlockY, ctx.realCamBlockZ,
                    ctx.realCamFracX, ctx.realCamFracY, ctx.realCamFracZ,
                    hiZ
            );
            issueGpuDrivenRegionDraws(ctx, gpuCull, preparedRegions, phase2StartCmd, false);
        } else if (allowTwoPhase && canMainFboHiZ && !hiZ.isValidForSampling()) {
            hiZ.captureAndBuild(mainFboId, mainFbWidth, mainFbHeight, ctx.camera, ctx.mvpMatrix);
        }
        return true;
    }

    private void issueGpuDrivenRegionDraws(
            PassDrawContext ctx,
            GpuCullPipeline gpuCull,
            int preparedRegions,
            int phase2StartCmd,
            boolean useRegionBatchStarts
    ) {
        GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, ctx.ringBuffer.getCmdBufferId());
        gpuCull.bindParameterBuffer();
        try {
            int boundLitState = -1;
            for (int r = 0; r < preparedRegions; r++) {
                int countInRegion = regionBatchCounts[r];
                if (countInRegion <= 0) {
                    continue;
                }
                int wantLit = regionNeedsLit[r] ? 1 : 0;
                if (wantLit != boundLitState) {
                    bindShaderForPass(ctx, wantLit == 1);
                    boundLitState = wantLit;
                }
                RenderRegion region = ctx.visibleRegions.get(r);
                GL30.glBindVertexArray(region.getVaoId());
                int startCmd = useRegionBatchStarts ? regionBatchStarts[r] : (phase2StartCmd + regionRelativeBases[r]);
                gpuCull.issueRegionDraw(
                        ctx.ringBuffer.commandByteOffset(startCmd),
                        r,
                        countInRegion
                );
                currentFrameDrawCalls++;
            }
        } finally {
            gpuCull.unbindParameterBuffer();
        }
    }

    void renderReversePass(
            PassDrawContext ctx,
            boolean gpuDriven,
            FrustumCuller frustum,
            float maxDistSq,
            float fogEndSq,
            boolean circularEnabled,
            boolean fogCullEnabled
    ) {
        translucentDrawer.renderReversePass(
                this, ctx, gpuDriven, frustum, maxDistSq, fogEndSq, circularEnabled, fogCullEnabled
        );
    }

    static boolean passesGpuDrivenSectionCull(
            RenderRegion.SectionSlot slot,
            int passOrdinal,
            FrustumCuller frustum,
            double ox, double oy, double oz,
            double rx, double ry, double rz,
            float maxDistSq,
            float fogEndSq,
            boolean circularEnabled,
            boolean fogCullEnabled
    ) {
        int minPacked = slot.aabbMinPacked[passOrdinal];
        int maxPacked = slot.aabbMaxPacked[passOrdinal];
        float lMinX = GpuCullMath.unpackLocalCoord(minPacked, 0);
        float lMinY = GpuCullMath.unpackLocalCoord(minPacked, 1);
        float lMinZ = GpuCullMath.unpackLocalCoord(minPacked, 2);
        float lMaxX = GpuCullMath.unpackLocalCoord(maxPacked, 0);
        float lMaxY = GpuCullMath.unpackLocalCoord(maxPacked, 1);
        float lMaxZ = GpuCullMath.unpackLocalCoord(maxPacked, 2);
        double baseX = slot.chunkX << 4;
        double baseY = slot.sectionY << 4;
        double baseZ = slot.chunkZ << 4;

        if (circularEnabled || fogCullEnabled) {
            float bMinX = (float) (baseX - rx) + lMinX;
            float bMinY = (float) (baseY - ry) + lMinY;
            float bMinZ = (float) (baseZ - rz) + lMinZ;
            float bMaxX = (float) (baseX - rx) + lMaxX;
            float bMaxY = (float) (baseY - ry) + lMaxY;
            float bMaxZ = (float) (baseZ - rz) + lMaxZ;
            float cx = bMinX > 0.0f ? bMinX : (bMaxX < 0.0f ? bMaxX : 0.0f);
            float cy = bMinY > 0.0f ? bMinY : (bMaxY < 0.0f ? bMaxY : 0.0f);
            float cz = bMinZ > 0.0f ? bMinZ : (bMaxZ < 0.0f ? bMaxZ : 0.0f);
            if (circularEnabled && (cx * cx + cz * cz) > maxDistSq) {
                return false;
            }
            if (fogCullEnabled && (cx * cx + cy * cy + cz * cz) > fogEndSq) {
                return false;
            }
        }
        if (frustum != null) {
            float fMinX = (float) (baseX - ox) + lMinX - 0.25f;
            float fMinY = (float) (baseY - oy) + lMinY - 0.25f;
            float fMinZ = (float) (baseZ - oz) + lMinZ - 0.25f;
            float fMaxX = (float) (baseX - ox) + lMaxX + 0.25f;
            float fMaxY = (float) (baseY - oy) + lMaxY + 0.25f;
            float fMaxZ = (float) (baseZ - oz) + lMaxZ + 0.25f;
            return frustum.isBoxVisible(fMinX, fMinY, fMinZ, fMaxX, fMaxY, fMaxZ);
        }
        return true;
    }

    static void bindShaderForPass(PassDrawContext ctx, boolean useLitVariant) {
        ctx.shader.bind(
                ctx.frameNumber, ctx.mvpMatrix,
                ctx.camBlockX, ctx.camBlockY, ctx.camBlockZ,
                ctx.camFracX, ctx.camFracY, ctx.camFracZ,
                ctx.gridRelOx, ctx.gridRelOy, ctx.gridRelOz, ctx.smoothLight,
                ctx.alphaCutoff, ctx.pass == RenderPassType.SOLID,
                ctx.fogMode,
                ctx.fogR, ctx.fogG, ctx.fogB, ctx.fogStart, ctx.fogEnd, ctx.fogDensity,
                useLitVariant
        );
    }

    static final class SubBatchAccumulator {
        int[] starts = new int[128];
        int[] counts = new int[128];
        boolean[] usesRing = new boolean[128];
        int[] regionIdx = new int[128];
        boolean[] needsLit = new boolean[128];
        private int count = 0;

        void reset() {
            count = 0;
        }

        void append(int commandIdx, boolean cmdUsesRing, int cmdRegionIdx, boolean cmdNeedsLit) {
            if (count > 0) {
                int last = count - 1;
                if (usesRing[last] == cmdUsesRing
                        && regionIdx[last] == cmdRegionIdx
                        && needsLit[last] == cmdNeedsLit
                        && starts[last] + counts[last] == commandIdx) {
                    counts[last]++;
                    return;
                }
            }
            ensureCapacity(count + 1);
            starts[count] = commandIdx;
            counts[count] = 1;
            usesRing[count] = cmdUsesRing;
            regionIdx[count] = cmdRegionIdx;
            needsLit[count] = cmdNeedsLit;
            count++;
        }

        int size() {
            return count;
        }

        List<SubBatch> toList() {
            List<SubBatch> out = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                out.add(new SubBatch(starts[i], counts[i], usesRing[i], regionIdx[i], needsLit[i]));
            }
            return out;
        }

        private void ensureCapacity(int needed) {
            if (starts.length < needed) {
                int next = Math.max(needed, starts.length * 2);
                starts = Arrays.copyOf(starts, next);
                counts = Arrays.copyOf(counts, next);
                usesRing = Arrays.copyOf(usesRing, next);
                regionIdx = Arrays.copyOf(regionIdx, next);
                needsLit = Arrays.copyOf(needsLit, next);
            }
        }
    }
}
