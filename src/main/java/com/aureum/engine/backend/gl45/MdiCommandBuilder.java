package com.aureum.engine.backend.gl45;

import com.aureum.AureumMod;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.backend.RenderPassType;
import com.aureum.engine.meshing.FacingBucket;
import com.aureum.features.dynamiclights.DynamicLightManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import org.lwjgl.opengl.GL45;

import java.util.Arrays;
import java.util.List;

/**
 * Builds and issues batched Multi-Draw Indirect commands for forward and reverse-sorted translucent passes.
 */
public final class MdiCommandBuilder {
    private static final boolean DEBUG_GL = Boolean.getBoolean("aureum.debug");
    private static final int MDI_MEMORY_BARRIER_BITS =
            GL44.GL_CLIENT_MAPPED_BUFFER_BARRIER_BIT
            | GL42.GL_COMMAND_BARRIER_BIT
            | GL43.GL_SHADER_STORAGE_BARRIER_BIT
            | GL42.GL_UNIFORM_BARRIER_BIT
            | GL42.GL_ELEMENT_ARRAY_BARRIER_BIT;

    public record SubBatch(int startCommand, int commandCount, boolean usesRingIbo, int regionIdx, boolean needsLit) {
    }

    private int[] regionBatchStarts = new int[64];
    private int[] regionBatchCounts = new int[64];
    private boolean[] regionNeedsLit = new boolean[64];

    private int[] revBatchStarts = new int[128];
    private int[] revBatchCounts = new int[128];
    private boolean[] revBatchUsesRing = new boolean[128];
    private int[] revBatchRegionIdx = new int[128];
    private boolean[] revBatchNeedsLit = new boolean[128];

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

    /**
     * Pure-logic helper: partitions a mixed sequence of ring-IBO and shared-IBO commands into contiguous sub-batches
     * so no single MDI call ever mixes EBO bindings.
     */
    public static List<SubBatch> splitTranslucentSubBatches(boolean[] cmdUsesRing, int[] cmdRegionIdx, boolean[] cmdNeedsLit) {
        List<SubBatch> out = new java.util.ArrayList<>();
        int n = cmdUsesRing.length;
        if (n == 0) {
            return out;
        }
        int start = 0;
        boolean curRing = cmdUsesRing[0];
        int curReg = cmdRegionIdx[0];
        boolean curLit = cmdNeedsLit[0];
        for (int i = 1; i < n; i++) {
            if (cmdUsesRing[i] != curRing || cmdRegionIdx[i] != curReg || cmdNeedsLit[i] != curLit) {
                out.add(new SubBatch(start, i - start, curRing, curReg, curLit));
                start = i;
                curRing = cmdUsesRing[i];
                curReg = cmdRegionIdx[i];
                curLit = cmdNeedsLit[i];
            }
        }
        out.add(new SubBatch(start, n - start, curRing, curReg, curLit));
        return out;
    }

    private void ensureForwardCapacity(int rCount) {
        if (regionBatchStarts.length < rCount) {
            regionBatchStarts = new int[rCount];
            regionBatchCounts = new int[rCount];
            regionNeedsLit = new boolean[rCount];
        } else if (regionNeedsLit.length < rCount) {
            regionNeedsLit = new boolean[rCount];
        }
    }

    private void ensureReverseCapacity(int needed) {
        if (revBatchStarts.length < needed) {
            int next = Math.max(needed, revBatchStarts.length * 2);
            revBatchStarts = Arrays.copyOf(revBatchStarts, next);
            revBatchCounts = Arrays.copyOf(revBatchCounts, next);
            revBatchUsesRing = Arrays.copyOf(revBatchUsesRing, next);
            revBatchRegionIdx = Arrays.copyOf(revBatchRegionIdx, next);
            revBatchNeedsLit = Arrays.copyOf(revBatchNeedsLit, next);
        }
    }

    void renderForwardPass(
            RenderPassType pass,
            List<RenderRegion> visibleRegions,
            PersistentRingBuffer ringBuffer,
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
        int passOrdinal = pass.ordinal();
        int passBit = 1 << passOrdinal;
        int maxCmds = ringBuffer.getMaxCommandsPerFrame();
        int rCount = visibleRegions.size();
        ensureForwardCapacity(rCount);

        int totalPassCommands = 0;
        boolean overflow = false;
        int preparedRegions = 0;

        for (int r = 0; r < rCount; r++) {
            RenderRegion region = visibleRegions.get(r);
            if ((region.visiblePassMask & passBit) == 0) {
                regionBatchStarts[r] = 0;
                regionBatchCounts[r] = 0;
                regionNeedsLit[r] = false;
                preparedRegions = r + 1;
                continue;
            }
            boolean regionLit = hasLights
                    && activeLightManager.computeRegionLightMask(region.regionX, region.regionY, region.regionZ) != 0;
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
                        ? activeLightManager.computeSectionLightMask(slot.chunkX << 4, slot.sectionY << 4, slot.chunkZ << 4)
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
                            && (mask & (1 << next)) != 0
                            && offsets[next] == runStartOffset + runVertices) {
                        runVertices += counts[next];
                        next++;
                    }
                    b = next;

                    if (frameCommandCursor >= maxCmds) {
                        droppedCommandsTotal++;
                        overflowedLastFrame = true;
                        overflow = true;
                        break;
                    }
                    ringBuffer.writeDrawCommand(
                            frameCommandCursor++,
                            (runVertices >>> 2) * 6,
                            0,
                            block.offset() + runStartOffset,
                            slot.chunkX << 4,
                            slot.sectionY << 4,
                            slot.chunkZ << 4,
                            lightMask
                    );
                    countInRegion++;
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
            GL42.glMemoryBarrier(MDI_MEMORY_BARRIER_BITS);
            int boundLitState = -1;
            for (int r = 0; r < preparedRegions; r++) {
                int countInRegion = regionBatchCounts[r];
                if (countInRegion <= 0) {
                    continue;
                }
                int wantLit = regionNeedsLit[r] ? 1 : 0;
                if (wantLit != boundLitState) {
                    shader.bind(
                            frameNumber, mvpMatrix,
                            camBlockX, camBlockY, camBlockZ,
                            camFracX, camFracY, camFracZ,
                            gridRelOx, gridRelOy, gridRelOz, smoothLight,
                            alphaCutoff, fogMode,
                            fogR, fogG, fogB, fogStart, fogEnd, fogDensity,
                            wantLit == 1
                    );
                    boundLitState = wantLit;
                }
                RenderRegion region = visibleRegions.get(r);
                GL30.glBindVertexArray(region.getVaoId());
                if (DEBUG_GL) {
                    int boundEbo = GL11.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING);
                    if (boundEbo != sharedIbo.getIboId()) {
                        AureumMod.LOGGER.error("VAO {} EBO mismatch: expected {} got {}", region.getVaoId(), sharedIbo.getIboId(), boundEbo);
                        GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, sharedIbo.getIboId());
                    }
                }
                GL45.nglMultiDrawElementsIndirect(
                        GL11.GL_TRIANGLES,
                        GL11.GL_UNSIGNED_INT,
                        ringBuffer.commandByteOffset(regionBatchStarts[r]),
                        countInRegion,
                        PersistentRingBuffer.COMMAND_STRIDE_BYTES
                );
                currentFrameDrawCalls++;
            }
        }
        GL30.glBindVertexArray(0);
    }

    void renderReversePass(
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
        int passOrdinal = pass.ordinal();
        int passBit = 1 << passOrdinal;
        int maxCmds = ringBuffer.getMaxCommandsPerFrame();
        int rCount = visibleRegions.size();

        int totalPassCommands = 0;
        boolean overflow = false;
        int subBatchCount = 0;

        for (int r = rCount - 1; r >= 0; r--) {
            RenderRegion region = visibleRegions.get(r);
            if ((region.visiblePassMask & passBit) == 0) {
                continue;
            }
            boolean regionLit = hasLights
                    && activeLightManager.computeRegionLightMask(region.regionX, region.regionY, region.regionZ) != 0;

            int curStart = frameCommandCursor;
            int curCount = 0;
            boolean curUsesRing = false;
            boolean ringOverflowed = false;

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
                        ? activeLightManager.computeSectionLightMask(slot.chunkX << 4, slot.sectionY << 4, slot.chunkZ << 4)
                        : 0;

                int[] sorted = slot.getOrUpdateTranslucentIndices(camera.x(), camera.y(), camera.z(), baseVertex);
                int firstIndex = -1;
                if (sorted != null && !ringOverflowed) {
                    firstIndex = translucentRingBuffer.writeSlice(sorted, indexCount);
                    if (firstIndex < 0) {
                        translucentOverflowedLastFrame = true;
                        translucentNeededIndicesLastFrame += indexCount;
                        ringOverflowed = true;
                    }
                }

                boolean cmdUsesRing = firstIndex >= 0;
                if (curCount > 0 && cmdUsesRing != curUsesRing) {
                    ensureReverseCapacity(subBatchCount + 1);
                    revBatchStarts[subBatchCount] = curStart;
                    revBatchCounts[subBatchCount] = curCount;
                    revBatchUsesRing[subBatchCount] = curUsesRing;
                    revBatchRegionIdx[subBatchCount] = r;
                    revBatchNeedsLit[subBatchCount] = regionLit;
                    subBatchCount++;
                    curStart = frameCommandCursor;
                    curCount = 0;
                }
                curUsesRing = cmdUsesRing;

                if (cmdUsesRing) {
                    ringBuffer.writeDrawCommand(
                            frameCommandCursor++,
                            indexCount,
                            firstIndex,
                            0,
                            slot.chunkX << 4,
                            slot.sectionY << 4,
                            slot.chunkZ << 4,
                            lightMask
                    );
                } else {
                    ringBuffer.writeDrawCommand(
                            frameCommandCursor++,
                            indexCount,
                            0,
                            baseVertex,
                            slot.chunkX << 4,
                            slot.sectionY << 4,
                            slot.chunkZ << 4,
                            lightMask
                    );
                }
                curCount++;
                totalPassCommands++;
            }

            if (curCount > 0) {
                ensureReverseCapacity(subBatchCount + 1);
                revBatchStarts[subBatchCount] = curStart;
                revBatchCounts[subBatchCount] = curCount;
                revBatchUsesRing[subBatchCount] = curUsesRing;
                revBatchRegionIdx[subBatchCount] = r;
                revBatchNeedsLit[subBatchCount] = regionLit;
                subBatchCount++;
            }
            if (overflow) {
                break;
            }
        }

        if (totalPassCommands > 0) {
            GL42.glMemoryBarrier(MDI_MEMORY_BARRIER_BITS);
            int ringIboId = translucentRingBuffer.getIboId();
            int defaultIboId = sharedIbo.getIboId();
            int boundLitState = -1;

            for (int idx = 0; idx < subBatchCount; idx++) {
                int countInBatch = revBatchCounts[idx];
                if (countInBatch <= 0) {
                    continue;
                }
                int wantLit = revBatchNeedsLit[idx] ? 1 : 0;
                if (wantLit != boundLitState) {
                    shader.bind(
                            frameNumber, mvpMatrix,
                            camBlockX, camBlockY, camBlockZ,
                            camFracX, camFracY, camFracZ,
                            gridRelOx, gridRelOy, gridRelOz, smoothLight,
                            alphaCutoff, fogMode,
                            fogR, fogG, fogB, fogStart, fogEnd, fogDensity,
                            wantLit == 1
                    );
                    boundLitState = wantLit;
                }
                RenderRegion region = visibleRegions.get(revBatchRegionIdx[idx]);
                GL30.glBindVertexArray(region.getVaoId());
                if (revBatchUsesRing[idx]) {
                    GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ringIboId);
                }
                GL45.nglMultiDrawElementsIndirect(
                        GL11.GL_TRIANGLES,
                        GL11.GL_UNSIGNED_INT,
                        ringBuffer.commandByteOffset(revBatchStarts[idx]),
                        countInBatch,
                        PersistentRingBuffer.COMMAND_STRIDE_BYTES
                );
                if (revBatchUsesRing[idx]) {
                    GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, defaultIboId);
                }
                currentFrameDrawCalls++;
            }
            GL30.glBindVertexArray(0);
        }
    }
}
