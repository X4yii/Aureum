package com.aureum.engine.backend.gl45;

import com.aureum.AureumMod;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.backend.RenderPassType;
import com.aureum.engine.meshing.FacingBucket;
import com.aureum.features.dynamiclights.DynamicLightManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL45;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class MdiCommandBuilder {
    private static final boolean DEBUG_GL = Boolean.getBoolean("aureum.debug");
    private static final int MAX_TRANSLUCENT_SORTS_PER_FRAME = 12;

    public record SubBatch(int startCommand, int commandCount, boolean usesRingIbo, int regionIdx, boolean needsLit) {
    }

    static final class PassDrawContext {
        RenderPassType pass;
        CameraState camera;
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
        int gridRelOx, gridRelOy, gridRelOz;
        int smoothLight;
        float alphaCutoff;
        int fogMode;
        float fogR, fogG, fogB, fogStart, fogEnd, fogDensity;
        boolean hasLights;

        void set(
                RenderPassType pass,
                CameraState camera,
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
                int gridRelOx, int gridRelOy, int gridRelOz,
                int smoothLight,
                float alphaCutoff,
                int fogMode, float fogR, float fogG, float fogB, float fogStart, float fogEnd, float fogDensity,
                boolean hasLights
        ) {
            this.pass = pass;
            this.camera = camera;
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
    private boolean[] regionNeedsLit = new boolean[64];

    private final SubBatchAccumulator reverseAccumulator = new SubBatchAccumulator();

    private int frameCommandCursor = 0;
    private int currentFrameDrawCalls = 0;
    private int lastFrameDrawCalls = 0;
    private int droppedCommandsTotal = 0;
    private boolean overflowedLastFrame = false;
    private boolean translucentOverflowedLastFrame = false;
    private int translucentNeededIndicesLastFrame = 0;

    void beginFrame() {
        lastFrameDrawCalls = currentFrameDrawCalls;
        currentFrameDrawCalls = 0;
        frameCommandCursor = 0;
    }

    boolean consumeCommandOverflow() {
        boolean v = overflowedLastFrame;
        overflowedLastFrame = false;
        return v;
    }

    int consumeTranslucentOverflowNeededIndices() {
        if (!translucentOverflowedLastFrame) {
            return 0;
        }
        translucentOverflowedLastFrame = false;
        int needed = translucentNeededIndicesLastFrame;
        translucentNeededIndicesLastFrame = 0;
        return needed;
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

    private void ensureForwardCapacity(int rCount) {
        if (regionBatchStarts.length < rCount) {
            regionBatchStarts = new int[rCount];
            regionBatchCounts = new int[rCount];
            regionNeedsLit = new boolean[rCount];
        }
    }

    void renderForwardPass(PassDrawContext ctx) {
        int passOrdinal = ctx.pass.ordinal();
        int passBit = 1 << passOrdinal;
        int maxCmds = ctx.ringBuffer.getMaxCommandsPerFrame();
        int rCount = ctx.visibleRegions.size();
        ensureForwardCapacity(rCount);

        int passStartCmd = frameCommandCursor;
        int totalPassCommands = 0;
        boolean overflow = false;
        int preparedRegions = 0;

        for (int r = 0; r < rCount; r++) {
            RenderRegion region = ctx.visibleRegions.get(r);
            if ((region.visiblePassMask & passBit) == 0) {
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

            for (int s = 0; s < region.visibleCount && !overflow; s++) {
                RenderRegion.SectionSlot slot = region.visibleSlots[s];
                RegionVramAllocator.Block block = slot.passBlocks[passOrdinal];
                if (block == null) {
                    continue;
                }
                int mask = region.visibleMasks[s];
                int[] offsets = slot.bucketOffsets[passOrdinal];
                int[] counts = slot.bucketCounts[passOrdinal];
                int lightMask = regionLit
                        ? ctx.activeLightManager.computeSectionLightMask(slot.chunkX << 4, slot.sectionY << 4, slot.chunkZ << 4)
                        : 0;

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
                            overflow = true;
                            break;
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
                        countInRegion++;
                        chunkOffset += sliceVerts;
                        remainingVerts -= sliceVerts;
                    }
                    if (overflow) {
                        break;
                    }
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

    void renderReversePass(PassDrawContext ctx) {
        int passOrdinal = ctx.pass.ordinal();
        int passBit = 1 << passOrdinal;
        int maxCmds = ctx.ringBuffer.getMaxCommandsPerFrame();
        int rCount = ctx.visibleRegions.size();

        int passStartCmd = frameCommandCursor;
        int totalPassCommands = 0;
        int sortsThisFrame = 0;
        boolean overflow = false;
        boolean ringOverflowed = false;
        reverseAccumulator.reset();

        for (int r = rCount - 1; r >= 0; r--) {
            RenderRegion region = ctx.visibleRegions.get(r);
            if ((region.visiblePassMask & passBit) == 0) {
                continue;
            }
            boolean regionLit = ctx.hasLights
                    && ctx.activeLightManager.computeRegionLightMask(region.regionX, region.regionY, region.regionZ) != 0;

            for (int s = region.visibleCount - 1; s >= 0 && !overflow; s--) {
                RenderRegion.SectionSlot slot = region.visibleSlots[s];
                RegionVramAllocator.Block block = slot.passBlocks[passOrdinal];
                if (block == null) {
                    continue;
                }
                int vCount = slot.bucketCounts[passOrdinal][FacingBucket.UNASSIGNED.index];
                if (vCount <= 0) {
                    continue;
                }
                if (frameCommandCursor >= maxCmds) {
                    droppedCommandsTotal++;
                    overflowedLastFrame = true;
                    overflow = true;
                    break;
                }

                int baseVertex = block.offset() + slot.bucketOffsets[passOrdinal][FacingBucket.UNASSIGNED.index];
                int indexCount = (vCount >>> 2) * 6;
                int lightMask = regionLit
                        ? ctx.activeLightManager.computeSectionLightMask(slot.chunkX << 4, slot.sectionY << 4, slot.chunkZ << 4)
                        : 0;

                int[] sorted = slot.getOrUpdateTranslucentIndices(
                        ctx.camera.x(), ctx.camera.y(), ctx.camera.z(), baseVertex,
                        sortsThisFrame < MAX_TRANSLUCENT_SORTS_PER_FRAME);
                if (slot.didLastCallResort()) {
                    sortsThisFrame++;
                }
                int firstIndex = -1;
                if (sorted != null) {
                    if (!ringOverflowed) {
                        firstIndex = ctx.translucentRingBuffer.writeSlice(sorted, indexCount);
                        if (firstIndex < 0) {
                            translucentOverflowedLastFrame = true;
                            translucentNeededIndicesLastFrame = ctx.translucentRingBuffer.getUsedIndicesThisFrame() + indexCount;
                            ringOverflowed = true;
                        }
                    } else {
                        translucentNeededIndicesLastFrame += indexCount;
                    }
                }

                boolean cmdUsesRing = firstIndex >= 0;
                if (cmdUsesRing) {
                    int cmdIdx = frameCommandCursor++;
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
                        if (frameCommandCursor >= maxCmds) {
                            droppedCommandsTotal++;
                            overflowedLastFrame = true;
                            overflow = true;
                            break;
                        }
                        int sliceVerts = Math.min(remainingVerts, SharedIndexBuffer.MAX_VERTICES);
                        int cmdIdx = frameCommandCursor++;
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

            if (overflow) {
                break;
            }
        }

        if (totalPassCommands > 0) {
            ctx.ringBuffer.flushCommands(passStartCmd, totalPassCommands);
            ctx.translucentRingBuffer.flushFrame();
            int ringIboId = ctx.translucentRingBuffer.getIboId();
            int defaultIboId = ctx.sharedIbo.getIboId();
            int boundLitState = -1;
            int subBatchCount = reverseAccumulator.size();

            for (int idx = 0; idx < subBatchCount; idx++) {
                int countInBatch = reverseAccumulator.counts[idx];
                if (countInBatch <= 0) {
                    continue;
                }
                int wantLit = reverseAccumulator.needsLit[idx] ? 1 : 0;
                if (wantLit != boundLitState) {
                    bindShaderForPass(ctx, wantLit == 1);
                    boundLitState = wantLit;
                }
                RenderRegion region = ctx.visibleRegions.get(reverseAccumulator.regionIdx[idx]);
                GL30.glBindVertexArray(region.getVaoId());
                boolean usesRing = reverseAccumulator.usesRing[idx];
                if (usesRing) {
                    GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ringIboId);
                }
                try {
                    GL45.nglMultiDrawElementsIndirect(
                            GL11.GL_TRIANGLES,
                            usesRing ? GL11.GL_UNSIGNED_INT : GL11.GL_UNSIGNED_SHORT,
                            ctx.ringBuffer.commandByteOffset(reverseAccumulator.starts[idx]),
                            countInBatch,
                            PersistentRingBuffer.COMMAND_STRIDE_BYTES
                    );
                } finally {
                    if (usesRing) {
                        GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, defaultIboId);
                    }
                }
                currentFrameDrawCalls++;
            }
        }
    }

    private static void bindShaderForPass(PassDrawContext ctx, boolean useLitVariant) {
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
