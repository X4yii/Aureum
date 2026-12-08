package com.aureum.engine.backend.gl45;

import com.aureum.engine.backend.CameraState;
import com.aureum.engine.culling.FrustumCuller;
import com.aureum.engine.meshing.FacingBucket;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL45;

import java.util.ArrayList;
import java.util.Arrays;

final class TranslucentPassDrawer {
    static final float TRANSLUCENT_QUAD_SORT_MAX_DIST_SQ = 64.0f * 64.0f;

    private RenderRegion.SectionSlot[] slots = new RenderRegion.SectionSlot[128];
    private int[] regionIndices = new int[128];
    private boolean[] regionLitFlags = new boolean[128];
    private float[] distSq = new float[128];
    private int[] baseVertices = new int[128];
    private int[] vertexCounts = new int[128];
    private int[][] sortedIndices = new int[128][];
    private int[] order = new int[128];
    private int[] orderScratch = new int[128];

    private final MdiCommandBuilder.SubBatchAccumulator reverseAccumulator = new MdiCommandBuilder.SubBatchAccumulator();

    private long cachedFrame = -1L;
    private int cachedPassOrdinal = -1;
    private int cachedRegionCount = -1;
    private boolean cachedHasLights = false;
    private double cachedCamX = Double.NaN;
    private double cachedCamY = Double.NaN;
    private double cachedCamZ = Double.NaN;
    private int cachedTotalCommands = 0;

    private boolean overflowedLastFrame = false;
    private int neededIndicesLastFrame = 0;

    void beginFrame() {
        cachedFrame = -1L;
        cachedTotalCommands = 0;
    }

    int consumeOverflowNeededIndices() {
        if (!overflowedLastFrame) {
            return 0;
        }
        overflowedLastFrame = false;
        int needed = neededIndicesLastFrame;
        neededIndicesLastFrame = 0;
        return needed;
    }

    void renderReversePass(
            MdiCommandBuilder owner,
            MdiCommandBuilder.PassDrawContext ctx,
            boolean gpuDriven,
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
        CameraState distCam = ctx.realCamera != null ? ctx.realCamera : ctx.camera;
        double camX = distCam.x();
        double camY = distCam.y();
        double camZ = distCam.z();
        double ox = ctx.camera.x();
        double oy = ctx.camera.y();
        double oz = ctx.camera.z();

        if (cachedFrame == ctx.frameNumber
                && cachedPassOrdinal == passOrdinal
                && cachedRegionCount == rCount
                && cachedHasLights == ctx.hasLights
                && Double.compare(cachedCamX, camX) == 0
                && Double.compare(cachedCamY, camY) == 0
                && Double.compare(cachedCamZ, camZ) == 0) {
            if (cachedTotalCommands > 0) {
                executeReverseSubBatches(owner, ctx);
            }
            return;
        }

        int tCount = 0;
        for (int r = rCount - 1; r >= 0; r--) {
            RenderRegion region = ctx.visibleRegions.get(r);
            int regionMask = gpuDriven ? region.activePassMask : region.visiblePassMask;
            if ((regionMask & passBit) == 0) {
                continue;
            }
            boolean regionLit = ctx.hasLights
                    && ctx.activeLightManager.computeRegionLightMask(region.regionX, region.regionY, region.regionZ) != 0;
            if (gpuDriven) {
                ArrayList<RenderRegion.SectionSlot> activeSlots = region.passActiveSlots[passOrdinal];
                for (int s = activeSlots.size() - 1; s >= 0; s--) {
                    RenderRegion.SectionSlot slot = activeSlots.get(s);
                    if (!MdiCommandBuilder.passesGpuDrivenSectionCull(
                            slot, passOrdinal, frustum, ox, oy, oz, camX, camY, camZ,
                            maxDistSq, fogEndSq, circularEnabled, fogCullEnabled)) {
                        continue;
                    }
                    tCount = appendSlot(slot, passOrdinal, r, regionLit, camX, camY, camZ, tCount);
                }
            } else {
                for (int s = region.visibleCount - 1; s >= 0; s--) {
                    RenderRegion.SectionSlot slot = region.visibleSlots[s];
                    tCount = appendSlot(slot, passOrdinal, r, regionLit, camX, camY, camZ, tCount);
                }
            }
        }

        cachedFrame = ctx.frameNumber;
        cachedPassOrdinal = passOrdinal;
        cachedRegionCount = rCount;
        cachedHasLights = ctx.hasLights;
        cachedCamX = camX;
        cachedCamY = camY;
        cachedCamZ = camZ;

        if (tCount == 0) {
            cachedTotalCommands = 0;
            reverseAccumulator.reset();
            return;
        }

        MdiCommandBuilder.sortOrderDescending(distSq, order, orderScratch, tCount);
        int dispatchedSorts = 0;
        for (int i = tCount - 1; i >= 0; i--) {
            int idx = order[i];
            if (distSq[idx] > TRANSLUCENT_QUAD_SORT_MAX_DIST_SQ) {
                sortedIndices[idx] = null;
                continue;
            }
            boolean allowDispatch = dispatchedSorts < MdiCommandBuilder.MAX_TRANSLUCENT_SORTS_PER_FRAME;
            RenderRegion.SectionSlot slot = slots[idx];
            sortedIndices[idx] = slot.getOrRequestAsyncTranslucentIndices(
                    camX, camY, camZ, baseVertices[idx], allowDispatch);
            if (slot.didLastCallResort()) {
                dispatchedSorts++;
            }
        }

        int passStartCmd = owner.getFrameCommandCursor();
        int totalPassCommands = 0;
        boolean overflow = false;
        boolean ringOverflowed = false;
        reverseAccumulator.reset();

        for (int i = 0; i < tCount && !overflow; i++) {
            int idx = order[i];
            RenderRegion.SectionSlot slot = slots[idx];
            int r = regionIndices[idx];
            boolean regionLit = regionLitFlags[idx];
            int baseVertex = baseVertices[idx];
            int vCount = vertexCounts[idx];
            int[] sorted = sortedIndices[idx];

            if (owner.getFrameCommandCursor() >= maxCmds) {
                owner.recordCommandOverflow();
                overflow = true;
                break;
            }

            int indexCount = (vCount >>> 2) * 6;
            int lightMask = regionLit
                    ? ctx.activeLightManager.computeSectionLightMask(slot.chunkX << 4, slot.sectionY << 4, slot.chunkZ << 4)
                    : 0;

            int firstIndex = -1;
            if (sorted != null) {
                if (!ringOverflowed) {
                    firstIndex = ctx.translucentRingBuffer.writeSlice(sorted, indexCount);
                    if (firstIndex < 0) {
                        overflowedLastFrame = true;
                        neededIndicesLastFrame = ctx.translucentRingBuffer.getUsedIndicesThisFrame() + indexCount;
                        ringOverflowed = true;
                    }
                } else {
                    neededIndicesLastFrame += indexCount;
                }
            }

            boolean cmdUsesRing = firstIndex >= 0;
            if (cmdUsesRing) {
                int cmdIdx = owner.nextCommandCursor();
                reverseAccumulator.append(cmdIdx, true, r, regionLit);
                ctx.ringBuffer.writeDrawCommand(
                        cmdIdx,
                        indexCount,
                        firstIndex,
                        0,
                        slot.chunkX << 4,
                        slot.sectionY << 4,
                        slot.chunkZ << 4,
                        lightMask
                );
                totalPassCommands++;
            } else {
                int remainingVerts = vCount;
                int vOff = baseVertex;
                while (remainingVerts > 0) {
                    if (owner.getFrameCommandCursor() >= maxCmds) {
                        owner.recordCommandOverflow();
                        overflow = true;
                        break;
                    }
                    int sliceVerts = Math.min(remainingVerts, SharedIndexBuffer.MAX_VERTICES);
                    int cmdIdx = owner.nextCommandCursor();
                    reverseAccumulator.append(cmdIdx, false, r, regionLit);
                    ctx.ringBuffer.writeDrawCommand(
                            cmdIdx,
                            (sliceVerts >>> 2) * 6,
                            0,
                            vOff,
                            slot.chunkX << 4,
                            slot.sectionY << 4,
                            slot.chunkZ << 4,
                            lightMask
                    );
                    totalPassCommands++;
                    vOff += sliceVerts;
                    remainingVerts -= sliceVerts;
                }
            }
        }

        Arrays.fill(slots, 0, tCount, null);
        Arrays.fill(sortedIndices, 0, tCount, null);

        cachedTotalCommands = totalPassCommands;
        if (totalPassCommands > 0) {
            ctx.ringBuffer.flushCommands(passStartCmd, totalPassCommands);
            ctx.translucentRingBuffer.flushFrame();
            executeReverseSubBatches(owner, ctx);
        }
    }

    private int appendSlot(
            RenderRegion.SectionSlot slot,
            int passOrdinal,
            int regionIdx,
            boolean regionLit,
            double camX, double camY, double camZ,
            int tCount
    ) {
        RegionVramAllocator.Block block = slot.passBlocks[passOrdinal];
        if (block == null) {
            return tCount;
        }
        int vCount = slot.bucketCounts[passOrdinal][FacingBucket.UNASSIGNED.index];
        if (vCount <= 0) {
            return tCount;
        }
        ensureCapacity(tCount + 1);
        float dx = (float) (((slot.chunkX << 4) + 8.0) - camX);
        float dy = (float) (((slot.sectionY << 4) + 8.0) - camY);
        float dz = (float) (((slot.chunkZ << 4) + 8.0) - camZ);
        slots[tCount] = slot;
        regionIndices[tCount] = regionIdx;
        regionLitFlags[tCount] = regionLit;
        distSq[tCount] = dx * dx + dy * dy + dz * dz;
        baseVertices[tCount] = block.offset() + slot.bucketOffsets[passOrdinal][FacingBucket.UNASSIGNED.index];
        vertexCounts[tCount] = vCount;
        order[tCount] = tCount;
        return tCount + 1;
    }

    private void ensureCapacity(int needed) {
        if (slots.length < needed) {
            int next = Math.max(needed, slots.length * 2);
            slots = Arrays.copyOf(slots, next);
            regionIndices = Arrays.copyOf(regionIndices, next);
            regionLitFlags = Arrays.copyOf(regionLitFlags, next);
            distSq = Arrays.copyOf(distSq, next);
            baseVertices = Arrays.copyOf(baseVertices, next);
            vertexCounts = Arrays.copyOf(vertexCounts, next);
            sortedIndices = Arrays.copyOf(sortedIndices, next);
            order = Arrays.copyOf(order, next);
            orderScratch = Arrays.copyOf(orderScratch, next);
        }
    }

    private void executeReverseSubBatches(MdiCommandBuilder owner, MdiCommandBuilder.PassDrawContext ctx) {
        int boundLitState = -1;
        int subBatchCount = reverseAccumulator.size();
        for (int idx = 0; idx < subBatchCount; idx++) {
            int countInBatch = reverseAccumulator.counts[idx];
            if (countInBatch <= 0) {
                continue;
            }
            int wantLit = reverseAccumulator.needsLit[idx] ? 1 : 0;
            if (wantLit != boundLitState) {
                MdiCommandBuilder.bindShaderForPass(ctx, wantLit == 1);
                boundLitState = wantLit;
            }
            RenderRegion region = ctx.visibleRegions.get(reverseAccumulator.regionIdx[idx]);
            boolean usesRing = reverseAccumulator.usesRing[idx];
            GL30.glBindVertexArray(usesRing ? region.getTranslucentVaoId() : region.getVaoId());
            GL45.nglMultiDrawElementsIndirect(
                    GL11.GL_TRIANGLES,
                    usesRing ? GL11.GL_UNSIGNED_INT : GL11.GL_UNSIGNED_SHORT,
                    ctx.ringBuffer.commandByteOffset(reverseAccumulator.starts[idx]),
                    countInBatch,
                    PersistentRingBuffer.COMMAND_STRIDE_BYTES
            );
            owner.incrementFrameDrawCalls();
        }
    }
}
