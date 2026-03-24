package com.aureum.engine.backend.gl45;

import com.aureum.AureumMod;
import com.aureum.api.IRenderExtension;
import com.aureum.api.spi.AureumSpiRegistry;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.engine.backend.GLStateTracker;
import com.aureum.engine.backend.RenderPassType;
import com.aureum.engine.culling.GraphVisibilityCuller;
import com.aureum.engine.culling.SectionVisibility;
import com.aureum.engine.meshing.FacingBucket;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import org.lwjgl.opengl.GL45;

import java.util.ArrayList;
import java.util.List;

public final class GL45MDIBackend implements ChunkRenderBackend {
    private static final int INITIAL_COMMANDS_PER_FRAME = 65536;
    private static final boolean DEBUG_GL = Boolean.getBoolean("aureum.debug");

    private final SharedIndexBuffer sharedIbo = new SharedIndexBuffer();
    private final PersistentRingBuffer ringBuffer = new PersistentRingBuffer(INITIAL_COMMANDS_PER_FRAME);
    private final StagingUploadBuffer stagingBuffer = new StagingUploadBuffer();
    private final ChunkShaderProgram shader = new ChunkShaderProgram();
    private final Long2ObjectOpenHashMap<RenderRegion> regions = new Long2ObjectOpenHashMap<>(64);
    private final List<RenderRegion> visibleRegions = new ArrayList<>(64);

    private final float[] mvpMatrix = new float[16];
    private int fogMode = 0;
    private float fogR = 0.7f, fogG = 0.8f, fogB = 1.0f, fogStart = 0.0f, fogEnd = 0.0f, fogDensity = 0.0f;

    private long vramBudgetBytes = Long.MAX_VALUE;
    private long frameNumber = 0L;
    private int currentFrameSlot = 0;
    private boolean frameOpen = false;
    private int visibleSectionCount = 0;
    private int frameCommandCursor = 0;
    private int lastFrameDrawCalls = 0;
    private int currentFrameDrawCalls = 0;
    private int droppedCommandsTotal = 0;
    private int failedAllocationsTotal = 0;
    private int staleSectionsDiscarded = 0;
    private boolean overflowedLastFrame = false;
    private boolean initialized = false;

    @Override
    public String getName() {
        return "GL 4.5 MDI";
    }

    public void setVramBudgetMb(int vramBudgetMb) {
        this.vramBudgetBytes = vramBudgetMb > 0 ? (long) vramBudgetMb * 1024L * 1024L : Long.MAX_VALUE;
    }

    public void recordStaleSectionDiscarded() {
        staleSectionsDiscarded++;
    }

    @Override
    public void initialize() {
        if (initialized) {
            return;
        }
        sharedIbo.initialize(65536);
        ringBuffer.initialize();
        stagingBuffer.initialize();
        shader.initialize();
        GL30.glBindVertexArray(0);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
        GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, 0);
        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
        initialized = true;
    }

    public long getVisibilityMask(int chunkX, int sectionY, int chunkZ) {
        RenderRegion region = regions.get(RenderRegion.packRegionKey(chunkX, sectionY, chunkZ));
        if (region == null) {
            return SectionVisibility.ALL_VISIBLE;
        }
        RenderRegion.SectionSlot slot = region.getSection(GraphVisibilityCuller.packKey(chunkX, sectionY, chunkZ));
        return slot != null ? slot.visibilityMask : SectionVisibility.ALL_VISIBLE;
    }

    public void beginVisibleCollection() {
        for (int i = 0, n = visibleRegions.size(); i < n; i++) {
            visibleRegions.get(i).resetVisible();
        }
        visibleRegions.clear();
        visibleSectionCount = 0;
    }

    public void acceptVisibleSection(int chunkX, int sectionY, int chunkZ, int facingMask) {
        RenderRegion region = regions.get(RenderRegion.packRegionKey(chunkX, sectionY, chunkZ));
        if (region == null) {
            return;
        }
        RenderRegion.SectionSlot slot = region.getSection(GraphVisibilityCuller.packKey(chunkX, sectionY, chunkZ));
        if (slot == null) {
            return;
        }
        if (region.addVisibleSlot(slot, facingMask, frameNumber)) {
            visibleRegions.add(region);
        }
        visibleSectionCount++;
    }

    public void setFrameMvp(float[] mvp) {
        System.arraycopy(mvp, 0, this.mvpMatrix, 0, 16);
    }

    public void setFogState(
            int fogMode,
            float fogR, float fogG, float fogB,
            float fogStart, float fogEnd, float fogDensity
    ) {
        this.fogMode = fogMode;
        this.fogR = fogR;
        this.fogG = fogG;
        this.fogB = fogB;
        this.fogStart = fogStart;
        this.fogEnd = fogEnd;
        this.fogDensity = fogDensity;
    }

    @Override
    public void uploadSection(int chunkX, int sectionY, int chunkZ, SectionMeshData mesh) {
        if (!initialized) {
            return;
        }
        long regionKey = RenderRegion.packRegionKey(chunkX, sectionY, chunkZ);
        long sectionKey = GraphVisibilityCuller.packKey(chunkX, sectionY, chunkZ);

        if (mesh.passes != null) {
            for (PassMeshData pm : mesh.passes) {
                if (pm != null && pm.totalVertices > 0) {
                    sharedIbo.ensureCapacity(pm.totalVertices / 4);
                }
            }
        }

        RenderRegion region = regions.get(regionKey);
        if (region == null) {
            region = new RenderRegion(
                    Math.floorDiv(chunkX, RenderRegion.REGION_SIZE_X),
                    Math.floorDiv(sectionY, RenderRegion.REGION_SIZE_Y),
                    Math.floorDiv(chunkZ, RenderRegion.REGION_SIZE_Z),
                    sharedIbo
            );
            regions.put(regionKey, region);
        }
        if (!region.uploadSection(sectionKey, mesh, stagingBuffer, currentFrameSlot)) {
            failedAllocationsTotal++;
        }
    }

    @Override
    public void removeSection(int chunkX, int sectionY, int chunkZ) {
        if (!initialized) {
            return;
        }
        long regionKey = RenderRegion.packRegionKey(chunkX, sectionY, chunkZ);
        RenderRegion region = regions.get(regionKey);
        if (region == null) {
            return;
        }
        long sectionKey = GraphVisibilityCuller.packKey(chunkX, sectionY, chunkZ);
        region.removeSection(sectionKey, currentFrameSlot);
        if (region.isEmpty()) {
            regions.remove(regionKey);
            visibleRegions.remove(region);
            region.destroy();
        }
    }

    public void enforceVramBudget(CameraState camera, LongArrayList evictedSectionKeys) {
        if (!initialized || vramBudgetBytes == Long.MAX_VALUE || regions.isEmpty()) {
            return;
        }
        long totalVram = 0L;
        for (RenderRegion r : regions.values()) {
            totalVram += r.getCapacityVramBytes();
        }
        if (totalVram <= vramBudgetBytes) {
            return;
        }

        List<RenderRegion> candidates = new ArrayList<>(regions.values());
        int camRx = Math.floorDiv(camera.chunkX(), RenderRegion.REGION_SIZE_X);
        int camRz = Math.floorDiv(camera.chunkZ(), RenderRegion.REGION_SIZE_Z);
        candidates.sort((a, b) -> {
            long frameCmp = Long.compare(a.lastUsedFrame, b.lastUsedFrame);
            if (frameCmp != 0) {
                return (int) frameCmp;
            }
            int da = (a.regionX - camRx) * (a.regionX - camRx) + (a.regionZ - camRz) * (a.regionZ - camRz);
            int db = (b.regionX - camRx) * (b.regionX - camRx) + (b.regionZ - camRz) * (b.regionZ - camRz);
            return Integer.compare(db, da);
        });

        for (RenderRegion r : candidates) {
            if (totalVram <= vramBudgetBytes) {
                break;
            }
            if (r.lastUsedFrame >= frameNumber - 2 || visibleRegions.contains(r)) {
                continue;
            }
            totalVram -= r.getCapacityVramBytes();
            r.collectSectionKeys(evictedSectionKeys);
            long key = (((long) r.regionX & 0x3FFFFFFL) << 38)
                    | (((long) r.regionZ & 0x3FFFFFFL) << 12)
                    | ((long) r.regionY & 0xFFFL);
            regions.remove(key);
            visibleRegions.remove(r);
            r.destroy();
        }
    }

    @Override
    public void prepareFrame(CameraState camera) {
        if (!initialized) {
            return;
        }
        if (frameOpen) {
            finishFrame();
        }
        if (overflowedLastFrame) {
            ringBuffer.grow(ringBuffer.getMaxCommandsPerFrame() * 2);
            overflowedLastFrame = false;
        }
        frameNumber++;
        lastFrameDrawCalls = currentFrameDrawCalls;
        currentFrameDrawCalls = 0;
        frameCommandCursor = 0;
        ringBuffer.beginFrame(currentFrameSlot);
        stagingBuffer.beginFrame(currentFrameSlot);
        for (RenderRegion region : regions.values()) {
            region.flushDeferredFrees(currentFrameSlot);
        }
        frameOpen = true;
    }

    @Override
    public void renderPass(RenderPassType pass, CameraState camera) {
        if (!initialized || visibleRegions.isEmpty()) {
            return;
        }

        List<IRenderExtension> extensions = AureumSpiRegistry.getRenderExtensions();
        for (int i = 0, n = extensions.size(); i < n; i++) {
            extensions.get(i).onPreRenderPass(pass, camera);
        }

        float alphaCutoff = switch (pass) {
            case CUTOUT_MIPPED, CUTOUT -> 0.1f;
            default -> 0.0f;
        };

        int camBlockX = (int) Math.floor(camera.x());
        int camBlockY = (int) Math.floor(camera.y());
        int camBlockZ = (int) Math.floor(camera.z());
        float camFracX = (float) (camera.x() - camBlockX);
        float camFracY = (float) (camera.y() - camBlockY);
        float camFracZ = (float) (camera.z() - camBlockZ);

        for (int i = 0, n = visibleRegions.size(); i < n; i++) {
            visibleRegions.get(i).lastUsedFrame = frameNumber;
        }

        try (GLStateTracker ignored = GLStateTracker.push(true)) {
            shader.bind(
                    mvpMatrix,
                    camBlockX, camBlockY, camBlockZ,
                    camFracX, camFracY, camFracZ,
                    alphaCutoff,
                    fogMode,
                    fogR, fogG, fogB, fogStart, fogEnd, fogDensity
            );
            GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, ringBuffer.getCmdBufferId());
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, ringBuffer.getMetaBufferId());

            if (pass == RenderPassType.TRANSLUCENT) {
                renderBatchedPassReverse(pass, camera);
            } else {
                renderBatchedPassForward(pass);
            }

            if (DEBUG_GL) {
                int err = GL11.glGetError();
                if (err != GL11.GL_NO_ERROR) {
                    AureumMod.LOGGER.error("Aureum GL error 0x{} after pass {}", Integer.toHexString(err), pass);
                }
            }
        }

        for (int i = 0, n = extensions.size(); i < n; i++) {
            extensions.get(i).onPostRenderPass(pass, camera);
        }
    }

    private void renderBatchedPassForward(RenderPassType pass) {
        int passOrdinal = pass.ordinal();
        int maxCmds = ringBuffer.getMaxCommandsPerFrame();

        for (int r = 0, rCount = visibleRegions.size(); r < rCount; r++) {
            RenderRegion region = visibleRegions.get(r);
            int batchStart = frameCommandCursor;
            int countInRegion = 0;
            boolean overflow = false;

            for (int s = 0; s < region.visibleCount && !overflow; s++) {
                RenderRegion.SectionSlot slot = region.visibleSlots[s];
                RegionVramAllocator.Block block = slot.passBlocks[passOrdinal];
                if (block == null) {
                    continue;
                }
                int mask = region.visibleMasks[s];
                int[] offsets = slot.bucketOffsets[passOrdinal];
                int[] counts = slot.bucketCounts[passOrdinal];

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
                            passOrdinal
                    );
                    countInRegion++;
                }
            }

            if (countInRegion > 0) {
                GL30.glBindVertexArray(region.getVaoId());
                if (DEBUG_GL) {
                    int boundEbo = GL11.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING);
                    if (boundEbo != sharedIbo.getIboId()) {
                        AureumMod.LOGGER.error("VAO {} EBO mismatch: expected {} got {}", region.getVaoId(), sharedIbo.getIboId(), boundEbo);
                        GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, sharedIbo.getIboId());
                    }
                }
                GL42.glMemoryBarrier(GL44.GL_CLIENT_MAPPED_BUFFER_BARRIER_BIT | GL42.GL_COMMAND_BARRIER_BIT);
                GL45.nglMultiDrawElementsIndirect(
                        GL11.GL_TRIANGLES,
                        GL11.GL_UNSIGNED_INT,
                        ringBuffer.commandByteOffset(batchStart),
                        countInRegion,
                        PersistentRingBuffer.COMMAND_STRIDE_BYTES
                );
                currentFrameDrawCalls++;
            }
            if (overflow) {
                AureumMod.LOGGER.warn("MDI command buffer overflowed ({} commands); growing next frame.", maxCmds);
                break;
            }
        }
        GL30.glBindVertexArray(0);
    }

    private void renderBatchedPassReverse(RenderPassType pass, CameraState camera) {
        int passOrdinal = pass.ordinal();
        int maxCmds = ringBuffer.getMaxCommandsPerFrame();

        for (int r = visibleRegions.size() - 1; r >= 0; r--) {
            RenderRegion region = visibleRegions.get(r);
            int batchStart = frameCommandCursor;
            int countInRegion = 0;
            boolean regionVaoBound = false;

            for (int s = region.visibleCount - 1; s >= 0; s--) {
                RenderRegion.SectionSlot slot = region.visibleSlots[s];
                RegionVramAllocator.Block block = slot.passBlocks[passOrdinal];
                if (block == null) {
                    continue;
                }
                int vCount = slot.bucketCounts[passOrdinal][FacingBucket.UNASSIGNED.index];
                if (vCount <= 0) {
                    continue;
                }
                int baseVertex = block.offset() + slot.bucketOffsets[passOrdinal][FacingBucket.UNASSIGNED.index];
                int sortedIbo = slot.getOrUpdateTranslucentIbo(camera.x(), camera.y(), camera.z(), baseVertex);
                if (sortedIbo != 0) {
                    if (frameCommandCursor >= maxCmds) {
                        droppedCommandsTotal++;
                        overflowedLastFrame = true;
                        break;
                    }
                    int cmdIdx = frameCommandCursor++;
                    ringBuffer.writeDrawCommand(
                            cmdIdx,
                            (vCount >>> 2) * 6,
                            0,
                            0,
                            slot.chunkX << 4,
                            slot.sectionY << 4,
                            slot.chunkZ << 4,
                            passOrdinal
                    );
                    if (!regionVaoBound) {
                        GL30.glBindVertexArray(region.getVaoId());
                        regionVaoBound = true;
                    }
                    GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, sortedIbo);
                    GL42.glMemoryBarrier(GL44.GL_CLIENT_MAPPED_BUFFER_BARRIER_BIT | GL42.GL_COMMAND_BARRIER_BIT);
                    GL45.nglMultiDrawElementsIndirect(
                            GL11.GL_TRIANGLES,
                            GL11.GL_UNSIGNED_INT,
                            ringBuffer.commandByteOffset(cmdIdx),
                            1,
                            PersistentRingBuffer.COMMAND_STRIDE_BYTES
                    );
                    currentFrameDrawCalls++;
                } else {
                    if (frameCommandCursor >= maxCmds) {
                        droppedCommandsTotal++;
                        overflowedLastFrame = true;
                        break;
                    }
                    ringBuffer.writeDrawCommand(
                            frameCommandCursor++,
                            (vCount >>> 2) * 6,
                            0,
                            baseVertex,
                            slot.chunkX << 4,
                            slot.sectionY << 4,
                            slot.chunkZ << 4,
                            passOrdinal
                    );
                    countInRegion++;
                }
            }

            if (regionVaoBound) {
                GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, sharedIbo.getIboId());
            }

            if (countInRegion > 0) {
                if (!regionVaoBound) {
                    GL30.glBindVertexArray(region.getVaoId());
                }
                GL42.glMemoryBarrier(GL44.GL_CLIENT_MAPPED_BUFFER_BARRIER_BIT | GL42.GL_COMMAND_BARRIER_BIT);
                GL45.nglMultiDrawElementsIndirect(
                        GL11.GL_TRIANGLES,
                        GL11.GL_UNSIGNED_INT,
                        ringBuffer.commandByteOffset(batchStart),
                        countInRegion,
                        PersistentRingBuffer.COMMAND_STRIDE_BYTES
                );
                currentFrameDrawCalls++;
            }
            GL30.glBindVertexArray(0);
        }
    }

    public void finishFrame() {
        if (initialized && frameOpen) {
            stagingBuffer.endFrame();
            ringBuffer.endFrame();
            currentFrameSlot = (currentFrameSlot + 1) % PersistentRingBuffer.FRAMES_IN_FLIGHT;
            frameOpen = false;
        }
    }

    @Override
    public BackendStats getDebugStats() {
        int activeSections = 0;
        long vram = 0L;
        for (RenderRegion r : regions.values()) {
            activeSections += r.getActiveSectionCount();
            vram += r.getUsedVramBytes();
        }
        return new BackendStats(
                activeSections,
                regions.size(),
                visibleSectionCount,
                lastFrameDrawCalls,
                vram,
                droppedCommandsTotal,
                failedAllocationsTotal,
                staleSectionsDiscarded
        );
    }

    @Override
    public void destroy() {
        if (!initialized) {
            return;
        }
        frameOpen = false;
        visibleRegions.clear();
        for (RenderRegion r : regions.values()) {
            r.destroy();
        }
        regions.clear();
        stagingBuffer.destroy();
        ringBuffer.destroy();
        sharedIbo.destroy();
        shader.destroy();
        initialized = false;
    }
}
