package com.aureum.engine.backend.gl45.gpudriven;

import com.aureum.AureumMod;
import com.aureum.config.GpuCullingPolicy;
import com.aureum.engine.EngineConstants;
import com.aureum.engine.backend.GLStateTracker;
import com.aureum.engine.backend.gl45.GlShaderUtils;
import com.aureum.engine.backend.gl45.PersistentGlBuffer;
import com.aureum.engine.backend.gl45.PersistentRingBuffer;
import net.minecraft.client.renderer.GlStateManager;
import org.lwjgl.opengl.ARBIndirectParameters;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import org.lwjgl.opengl.GL45;
import org.lwjgl.opengl.GL46;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.MemoryUtil;

public final class GpuCullPipeline {
    private static final int INITIAL_WORK_ITEMS_PER_FRAME = 16384;
    private static final int MAX_WORK_ITEMS_PER_FRAME = 262144;
    private static final int INITIAL_REGIONS = 256;
    private static final int MAX_REGIONS = 65536;
    private static final int MAX_PASSES_PER_FRAME = 6;
    private static final int HIZ_TEX_UNIT = EngineConstants.HIZ_TEX_UNIT;
    private static final int SAFE_BIND_TARGET = GL31.GL_COPY_WRITE_BUFFER;

    private int programPlain = 0;
    private int programHiZ = 0;
    private int programHiZTwoPhase = 0;

    private PersistentGlBuffer workItemBuffer = new PersistentGlBuffer();
    private PersistentGlBuffer drawCountBuffer = new PersistentGlBuffer();
    private PersistentGlBuffer regionOutBaseBuffer = new PersistentGlBuffer();
    private PersistentGlBuffer occludedDispatchBuffer = new PersistentGlBuffer();
    private int occludedWorkBufferId = 0;
    private int occludedCapacityPerFrame = 0;

    private int workItemCapacityPerFrame = 0;
    private int regionCapacity = 0;
    private int activeFrameSlot = 0;
    private int frameWorkCursor = 0;
    private int framePassCursor = 0;
    private int activeRegionSliceOffset = 0;
    private int pendingRegionGrowth = 0;
    private int pendingWorkGrowth = 0;

    private boolean initialized = false;
    private boolean compileFailed = false;
    private boolean useIndirectCount = false;
    private boolean useArbIndirectCount = false;
    private boolean useDsa = false;
    private boolean supportsStorage = false;

    private final float[] frustumPlanes = new float[24];
    private final UniformLocs locsPlain = new UniformLocs();
    private final UniformLocs locsHiZ = new UniformLocs();
    private final UniformLocs locsHiZTwoPhase = new UniformLocs();

    private static final class UniformLocs {
        int uWorkCount = -1;
        int uBaseWorkItem = -1;
        int uBaseOutputSlot = -1;
        int uSectionRecordCapacity = -1;
        int uRegionSliceOffset = -1;
        int uRegionCapacity = -1;
        int uCameraBlock = -1;
        int uCameraFrac = -1;
        int uRealCameraBlock = -1;
        int uRealCameraFrac = -1;
        int uFrustumPlanes = -1;
        int uMaxDistSq = -1;
        int uFogEndSq = -1;
        int uCircularEnabled = -1;
        int uFogCullEnabled = -1;
        int uHiZPyramid = -1;
        int uPrevMvp = -1;
        int uPrevCameraBlock = -1;
        int uPrevCameraFrac = -1;
        int uHiZSize = -1;
        int uHiZMaxMip = -1;
        int uHiZValid = -1;
        int uCullPhase = -1;
        int uOccludedBaseOffset = -1;
        int uMaxOccludedCount = -1;
        int uDispatchSlotOffset = -1;

        void query(int program, boolean hiZ, boolean twoPhase) {
            uWorkCount = GL20.glGetUniformLocation(program, "uWorkCount");
            uBaseWorkItem = GL20.glGetUniformLocation(program, "uBaseWorkItem");
            uBaseOutputSlot = GL20.glGetUniformLocation(program, "uBaseOutputSlot");
            uSectionRecordCapacity = GL20.glGetUniformLocation(program, "uSectionRecordCapacity");
            uRegionSliceOffset = GL20.glGetUniformLocation(program, "uRegionSliceOffset");
            uRegionCapacity = GL20.glGetUniformLocation(program, "uRegionCapacity");
            uCameraBlock = GL20.glGetUniformLocation(program, "uCameraBlock");
            uCameraFrac = GL20.glGetUniformLocation(program, "uCameraFrac");
            uRealCameraBlock = GL20.glGetUniformLocation(program, "uRealCameraBlock");
            uRealCameraFrac = GL20.glGetUniformLocation(program, "uRealCameraFrac");
            uFrustumPlanes = GL20.glGetUniformLocation(program, "uFrustumPlanes");
            uMaxDistSq = GL20.glGetUniformLocation(program, "uMaxDistSq");
            uFogEndSq = GL20.glGetUniformLocation(program, "uFogEndSq");
            uCircularEnabled = GL20.glGetUniformLocation(program, "uCircularEnabled");
            uFogCullEnabled = GL20.glGetUniformLocation(program, "uFogCullEnabled");
            if (hiZ) {
                uHiZPyramid = GL20.glGetUniformLocation(program, "uHiZPyramid");
                uPrevMvp = GL20.glGetUniformLocation(program, "uPrevMvp");
                uPrevCameraBlock = GL20.glGetUniformLocation(program, "uPrevCameraBlock");
                uPrevCameraFrac = GL20.glGetUniformLocation(program, "uPrevCameraFrac");
                uHiZSize = GL20.glGetUniformLocation(program, "uHiZSize");
                uHiZMaxMip = GL20.glGetUniformLocation(program, "uHiZMaxMip");
                uHiZValid = GL20.glGetUniformLocation(program, "uHiZValid");
            }
            if (twoPhase) {
                uCullPhase = GL20.glGetUniformLocation(program, "uCullPhase");
                uOccludedBaseOffset = GL20.glGetUniformLocation(program, "uOccludedBaseOffset");
                uMaxOccludedCount = GL20.glGetUniformLocation(program, "uMaxOccludedCount");
                uDispatchSlotOffset = GL20.glGetUniformLocation(program, "uDispatchSlotOffset");
            }
        }
    }

    public boolean initialize(boolean supportsIndirectParameters, int maxWorkItemsHint) {
        if (initialized) {
            return true;
        }
        if (compileFailed) {
            return false;
        }
        try {
            GLCapabilities caps = GL.getCapabilities();
            boolean gl46 = caps != null && caps.OpenGL46;
            boolean arb = caps != null && caps.GL_ARB_indirect_parameters;
            this.useIndirectCount = supportsIndirectParameters && (gl46 || arb);
            this.useArbIndirectCount = !gl46 && arb;
            this.useDsa = caps != null && (caps.OpenGL45 || caps.GL_ARB_direct_state_access);
            this.supportsStorage = caps != null && (caps.OpenGL44 || caps.GL_ARB_buffer_storage);

            String src = GlShaderUtils.loadResource("/assets/aureum/shaders/terrain_cull.comp");
            String plainDefines = useIndirectCount ? "#define USE_INDIRECT_COUNT" : null;
            String hiZDefines = useIndirectCount
                    ? "#define USE_INDIRECT_COUNT\n#define USE_HIZ_OCCLUSION"
                    : "#define USE_HIZ_OCCLUSION";

            programPlain = GlShaderUtils.linkComputeProgram(GlShaderUtils.injectDefines(src, plainDefines));
            programHiZ = GlShaderUtils.linkComputeProgram(GlShaderUtils.injectDefines(src, hiZDefines));
            locsPlain.query(programPlain, false, false);
            locsHiZ.query(programHiZ, true, false);

            if (useIndirectCount) {
                String twoPhaseDefines = "#define USE_INDIRECT_COUNT\n#define USE_HIZ_OCCLUSION\n#define USE_HIZ_TWO_PHASE";
                programHiZTwoPhase = GlShaderUtils.linkComputeProgram(GlShaderUtils.injectDefines(src, twoPhaseDefines));
                locsHiZTwoPhase.query(programHiZTwoPhase, true, true);
            }

            int initialCap = Math.min(MAX_WORK_ITEMS_PER_FRAME,
                    Math.max(INITIAL_WORK_ITEMS_PER_FRAME, maxWorkItemsHint));
            allocateWorkItemBuffer(initialCap);
            if (useIndirectCount) {
                allocateRegionBuffers(INITIAL_REGIONS);
                allocateTwoPhaseBuffers(initialCap);
            }
            initialized = true;
            return true;
        } catch (Throwable t) {
            AureumMod.LOGGER.warn("GPU Compute terrain culling unavailable; falling back to CPU MDI.", t);
            compileFailed = true;
            destroy();
            return false;
        }
    }

    public boolean isReady() {
        return initialized && !compileFailed;
    }

    public boolean usesIndirectCount() {
        return useIndirectCount;
    }

    public boolean supportsTwoPhaseHiZ() {
        return isReady() && useIndirectCount && programHiZTwoPhase != 0
                && occludedWorkBufferId != 0 && occludedDispatchBuffer.isAllocated();
    }

    public void beginFrame(int frameSlot) {
        this.activeFrameSlot = Math.floorMod(frameSlot, PersistentRingBuffer.FRAMES_IN_FLIGHT);
        this.frameWorkCursor = 0;
        this.framePassCursor = 0;
        this.activeRegionSliceOffset = 0;
    }

    public boolean needsGrowth() {
        return (useIndirectCount && pendingRegionGrowth > regionCapacity && regionCapacity < MAX_REGIONS)
                || (pendingWorkGrowth > workItemCapacityPerFrame && workItemCapacityPerFrame < MAX_WORK_ITEMS_PER_FRAME);
    }

    public void requestWorkGrowth(int neededWorkItems) {
        if (neededWorkItems > workItemCapacityPerFrame) {
            pendingWorkGrowth = Math.max(pendingWorkGrowth, Math.min(MAX_WORK_ITEMS_PER_FRAME, neededWorkItems));
        }
    }

    public void requestRegionGrowth(int neededRegions) {
        if (useIndirectCount && neededRegions > regionCapacity) {
            pendingRegionGrowth = Math.max(pendingRegionGrowth, Math.min(MAX_REGIONS, neededRegions));
        }
    }

    public void growBuffersIfNeeded() {
        if (!isReady()) {
            return;
        }
        if (pendingWorkGrowth > workItemCapacityPerFrame && workItemCapacityPerFrame < MAX_WORK_ITEMS_PER_FRAME) {
            int next = Math.max(INITIAL_WORK_ITEMS_PER_FRAME, workItemCapacityPerFrame);
            while (next < pendingWorkGrowth && next < MAX_WORK_ITEMS_PER_FRAME) {
                next = Math.min(MAX_WORK_ITEMS_PER_FRAME, next * 2);
            }
            if (next > workItemCapacityPerFrame) {
                try {
                    allocateWorkItemBuffer(next);
                    if (useIndirectCount) {
                        allocateTwoPhaseBuffers(next);
                    }
                } catch (Throwable t) {
                    AureumMod.LOGGER.warn("Failed growing GPU cull work buffers to {}; keeping existing capacity {}.",
                            next, workItemCapacityPerFrame, t);
                }
            }
            pendingWorkGrowth = 0;
        }
        if (useIndirectCount && pendingRegionGrowth > regionCapacity && regionCapacity < MAX_REGIONS) {
            int next = Math.max(INITIAL_REGIONS, regionCapacity);
            while (next < pendingRegionGrowth && next < MAX_REGIONS) {
                next = Math.min(MAX_REGIONS, next * 2);
            }
            if (next > regionCapacity) {
                try {
                    allocateRegionBuffers(next);
                } catch (Throwable t) {
                    AureumMod.LOGGER.warn("Failed growing GPU cull region buffers to {}; keeping existing capacity {}.",
                            next, regionCapacity, t);
                }
            }
            pendingRegionGrowth = 0;
        }
    }

    private void allocateWorkItemBuffer(int capacityPerFrame) {
        long bytes = (long) capacityPerFrame
                * GpuCullMath.WORK_ITEM_STRIDE_BYTES
                * PersistentRingBuffer.FRAMES_IN_FLIGHT;
        PersistentGlBuffer replacement = new PersistentGlBuffer();
        replacement.allocate(bytes);
        PersistentGlBuffer previous = workItemBuffer;
        workItemBuffer = replacement;
        workItemCapacityPerFrame = capacityPerFrame;
        previous.destroy();
    }

    private void allocateRegionBuffers(int regionsPerPass) {
        int totalSlices = PersistentRingBuffer.FRAMES_IN_FLIGHT * MAX_PASSES_PER_FRAME;
        long bytes = (long) regionsPerPass * totalSlices * 4L;
        PersistentGlBuffer newCounts = new PersistentGlBuffer();
        PersistentGlBuffer newBases = new PersistentGlBuffer();
        try {
            newCounts.allocate(bytes);
            newBases.allocate(bytes);
        } catch (Throwable t) {
            newCounts.destroy();
            newBases.destroy();
            throw t;
        }
        PersistentGlBuffer prevCounts = drawCountBuffer;
        PersistentGlBuffer prevBases = regionOutBaseBuffer;
        drawCountBuffer = newCounts;
        regionOutBaseBuffer = newBases;
        regionCapacity = regionsPerPass;
        prevCounts.destroy();
        prevBases.destroy();
    }

    private void allocateTwoPhaseBuffers(int capacityPerFrame) {
        long dispatchBytes = (long) PersistentRingBuffer.FRAMES_IN_FLIGHT * GpuCullMath.DISPATCH_INDIRECT_STRIDE_BYTES;
        if (!occludedDispatchBuffer.isAllocated()) {
            PersistentGlBuffer newDispatch = new PersistentGlBuffer();
            newDispatch.allocate(dispatchBytes);
            PersistentGlBuffer prevDispatch = occludedDispatchBuffer;
            occludedDispatchBuffer = newDispatch;
            prevDispatch.destroy();
        }
        long occBytes = (long) capacityPerFrame * 4L * PersistentRingBuffer.FRAMES_IN_FLIGHT;
        int newOccId = createGpuOnlyBuffer(occBytes);
        if (newOccId == 0) {
            throw new IllegalStateException("Failed to allocate GPU occluded work buffer (" + occBytes + " bytes)");
        }
        int prevOccId = occludedWorkBufferId;
        occludedWorkBufferId = newOccId;
        occludedCapacityPerFrame = capacityPerFrame;
        if (prevOccId != 0) {
            GL15.glDeleteBuffers(prevOccId);
        }
    }

    private int createGpuOnlyBuffer(long byteSize) {
        if (useDsa && supportsStorage) {
            int id = GL45.glCreateBuffers();
            if (id != 0) {
                GL45.glNamedBufferStorage(id, byteSize, 0);
            }
            return id;
        }
        int id = GL15.glGenBuffers();
        if (id == 0) {
            return 0;
        }
        GL15.glBindBuffer(SAFE_BIND_TARGET, id);
        try {
            if (supportsStorage) {
                GL44.glBufferStorage(SAFE_BIND_TARGET, byteSize, 0);
            } else {
                GL15.glBufferData(SAFE_BIND_TARGET, byteSize, GL15.GL_DYNAMIC_COPY);
            }
        } finally {
            GL15.glBindBuffer(SAFE_BIND_TARGET, 0);
        }
        return id;
    }

    public int getWorkItemCapacityPerFrame() {
        return workItemCapacityPerFrame;
    }

    public int getFrameWorkCursor() {
        return frameWorkCursor;
    }

    public int getRegionCapacity() {
        return regionCapacity;
    }

    public boolean hasPassSlotsRemaining(int neededSlots) {
        return !useIndirectCount || (framePassCursor + neededSlots) <= MAX_PASSES_PER_FRAME;
    }

    public boolean writeWorkItem(int recordId, int regionIndex, int lightMask, int nonIndirectOutOffset) {
        if (frameWorkCursor >= workItemCapacityPerFrame || !workItemBuffer.isAllocated()) {
            return false;
        }
        int globalIndex = activeFrameSlot * workItemCapacityPerFrame + frameWorkCursor;
        long addr = workItemBuffer.getMappedAddress() + (long) globalIndex * GpuCullMath.WORK_ITEM_STRIDE_BYTES;
        MemoryUtil.memPutInt(addr, recordId);
        MemoryUtil.memPutInt(addr + 4L, regionIndex);
        MemoryUtil.memPutInt(addr + 8L, lightMask);
        MemoryUtil.memPutInt(addr + 12L, nonIndirectOutOffset);
        frameWorkCursor++;
        return true;
    }

    public void dispatchCull(
            GpuSectionTable sectionTable,
            int passStartWork,
            int workCount,
            int regionCount,
            int[] regionOutBases,
            int baseOutputSlot,
            PersistentRingBuffer ringBuffer,
            float[] mvpMatrix,
            int camBlockX, int camBlockY, int camBlockZ,
            float camFracX, float camFracY, float camFracZ,
            int realCamBlockX, int realCamBlockY, int realCamBlockZ,
            float realCamFracX, float realCamFracY, float realCamFracZ,
            float maxDistSq,
            float fogEndSq,
            boolean circularEnabled,
            boolean fogCullEnabled,
            GpuCullingPolicy.EffectiveMode effectiveMode,
            HiZPyramid hiZPyramid,
            boolean twoPhaseStart
    ) {
        if (!isReady() || workCount <= 0 || sectionTable == null || !sectionTable.isGlInitialized()) {
            return;
        }
        int baseWorkItem = activeFrameSlot * workItemCapacityPerFrame + passStartWork;
        workItemBuffer.flushRange(
                (long) baseWorkItem * GpuCullMath.WORK_ITEM_STRIDE_BYTES,
                (long) workCount * GpuCullMath.WORK_ITEM_STRIDE_BYTES
        );

        int effectiveRegionCount = prepareRegionSlice(regionCount, regionOutBases);

        boolean useHiZ = effectiveMode == GpuCullingPolicy.EffectiveMode.GPU_HIZ
                && hiZPyramid != null
                && hiZPyramid.isReady();
        boolean twoPhase = twoPhaseStart && useHiZ && supportsTwoPhaseHiZ();
        if (twoPhase) {
            resetOccludedDispatchSlot();
        }

        int prog = twoPhase ? programHiZTwoPhase : (useHiZ ? programHiZ : programPlain);
        UniformLocs locs = twoPhase ? locsHiZTwoPhase : (useHiZ ? locsHiZ : locsPlain);
        GpuCullMath.extractFrustumPlanes(mvpMatrix, frustumPlanes);

        try (GLStateTracker.Scope ignored = GLStateTracker.pushComputeState()) {
            try {
                GL20.glUseProgram(prog);
                uploadCommonUniforms(
                        locs, sectionTable.getHighWaterSlot(),
                        workCount, baseWorkItem, baseOutputSlot,
                        activeRegionSliceOffset, effectiveRegionCount,
                        camBlockX, camBlockY, camBlockZ, camFracX, camFracY, camFracZ,
                        realCamBlockX, realCamBlockY, realCamBlockZ, realCamFracX, realCamFracY, realCamFracZ,
                        maxDistSq, fogEndSq, circularEnabled, fogCullEnabled
                );
                if (useHiZ) {
                    bindHiZUniforms(locs, hiZPyramid);
                }
                if (twoPhase) {
                    GL20.glUniform1i(locs.uCullPhase, 1);
                    GL30.glUniform1ui(locs.uOccludedBaseOffset, activeFrameSlot * occludedCapacityPerFrame);
                    GL30.glUniform1ui(locs.uMaxOccludedCount, occludedCapacityPerFrame);
                    GL30.glUniform1ui(locs.uDispatchSlotOffset, activeFrameSlot * 4);
                }

                bindCoreSsbos(sectionTable, ringBuffer, twoPhase);

                int groups = GpuCullMath.computeWorkgroupCount(workCount, GpuCullMath.WORKGROUP_SIZE);
                GL43.glDispatchCompute(groups, 1, 1);

                int barrier = GL42.GL_COMMAND_BARRIER_BIT | GL42.GL_VERTEX_ATTRIB_ARRAY_BARRIER_BIT;
                if (useIndirectCount) {
                    barrier |= GL43.GL_SHADER_STORAGE_BARRIER_BIT;
                }
                GL42.glMemoryBarrier(barrier);
            } finally {
                unbindCoreSsbos(twoPhase, useHiZ);
            }
        }
    }

    public void dispatchPhase2Indirect(
            GpuSectionTable sectionTable,
            int regionCount,
            int[] regionOutBases,
            int baseOutputSlot,
            PersistentRingBuffer ringBuffer,
            int camBlockX, int camBlockY, int camBlockZ,
            float camFracX, float camFracY, float camFracZ,
            int realCamBlockX, int realCamBlockY, int realCamBlockZ,
            float realCamFracX, float realCamFracY, float realCamFracZ,
            HiZPyramid hiZPyramid
    ) {
        if (!supportsTwoPhaseHiZ() || sectionTable == null || !sectionTable.isGlInitialized()
                || hiZPyramid == null || !hiZPyramid.isReady()) {
            return;
        }
        int effectiveRegionCount = prepareRegionSlice(regionCount, regionOutBases);

        try (GLStateTracker.Scope ignored = GLStateTracker.pushComputeState()) {
            try {
                GL20.glUseProgram(programHiZTwoPhase);
                UniformLocs locs = locsHiZTwoPhase;
                uploadCommonUniforms(
                        locs, sectionTable.getHighWaterSlot(),
                        0, 0, baseOutputSlot,
                        activeRegionSliceOffset, effectiveRegionCount,
                        camBlockX, camBlockY, camBlockZ, camFracX, camFracY, camFracZ,
                        realCamBlockX, realCamBlockY, realCamBlockZ, realCamFracX, realCamFracY, realCamFracZ,
                        Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, false, false
                );
                bindHiZUniforms(locs, hiZPyramid);
                GL20.glUniform1i(locs.uCullPhase, 2);
                GL30.glUniform1ui(locs.uOccludedBaseOffset, activeFrameSlot * occludedCapacityPerFrame);
                GL30.glUniform1ui(locs.uMaxOccludedCount, occludedCapacityPerFrame);
                GL30.glUniform1ui(locs.uDispatchSlotOffset, activeFrameSlot * 4);

                bindCoreSsbos(sectionTable, ringBuffer, true);
                GL42.glMemoryBarrier(GL42.GL_COMMAND_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
                GL15.glBindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, occludedDispatchBuffer.getBufferId());
                try {
                    GL43.glDispatchComputeIndirect((long) activeFrameSlot * GpuCullMath.DISPATCH_INDIRECT_STRIDE_BYTES);
                } finally {
                    GL15.glBindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, 0);
                }

                GL42.glMemoryBarrier(
                        GL42.GL_COMMAND_BARRIER_BIT
                                | GL42.GL_VERTEX_ATTRIB_ARRAY_BARRIER_BIT
                                | GL43.GL_SHADER_STORAGE_BARRIER_BIT
                );
            } finally {
                unbindCoreSsbos(true, true);
            }
        }
    }

    private int prepareRegionSlice(int regionCount, int[] regionOutBases) {
        if (!useIndirectCount) {
            this.activeRegionSliceOffset = 0;
            return regionCount;
        }
        int effectiveRegionCount = regionCount;
        if (regionCount > regionCapacity) {
            pendingRegionGrowth = Math.max(pendingRegionGrowth, Math.min(MAX_REGIONS, regionCount));
            effectiveRegionCount = regionCapacity;
        }
        int passSlot = Math.floorMod(framePassCursor++, MAX_PASSES_PER_FRAME);
        int sliceOffset = (activeFrameSlot * MAX_PASSES_PER_FRAME + passSlot) * regionCapacity;
        this.activeRegionSliceOffset = sliceOffset;
        long sliceByteOffset = (long) sliceOffset * 4L;
        long countAddr = drawCountBuffer.getMappedAddress() + sliceByteOffset;
        long baseAddr = regionOutBaseBuffer.getMappedAddress() + sliceByteOffset;
        for (int r = 0; r < effectiveRegionCount; r++) {
            MemoryUtil.memPutInt(countAddr + (long) r * 4L, 0);
            MemoryUtil.memPutInt(baseAddr + (long) r * 4L, regionOutBases[r]);
        }
        long sliceBytes = (long) effectiveRegionCount * 4L;
        drawCountBuffer.flushRange(sliceByteOffset, sliceBytes);
        regionOutBaseBuffer.flushRange(sliceByteOffset, sliceBytes);
        return effectiveRegionCount;
    }

    private void resetOccludedDispatchSlot() {
        long byteOffset = (long) activeFrameSlot * GpuCullMath.DISPATCH_INDIRECT_STRIDE_BYTES;
        long addr = occludedDispatchBuffer.getMappedAddress() + byteOffset;
        MemoryUtil.memPutInt(addr, 0);
        MemoryUtil.memPutInt(addr + 4L, 1);
        MemoryUtil.memPutInt(addr + 8L, 1);
        MemoryUtil.memPutInt(addr + 12L, 0);
        occludedDispatchBuffer.flushRange(byteOffset, GpuCullMath.DISPATCH_INDIRECT_STRIDE_BYTES);
    }

    private void uploadCommonUniforms(
            UniformLocs locs,
            int sectionRecordCap,
            int workCount,
            int baseWorkItem,
            int baseOutputSlot,
            int sliceOffset,
            int effectiveRegionCount,
            int camBlockX, int camBlockY, int camBlockZ,
            float camFracX, float camFracY, float camFracZ,
            int realCamBlockX, int realCamBlockY, int realCamBlockZ,
            float realCamFracX, float realCamFracY, float realCamFracZ,
            float maxDistSq,
            float fogEndSq,
            boolean circularEnabled,
            boolean fogCullEnabled
    ) {
        GL20.glUniform1i(locs.uWorkCount, workCount);
        GL30.glUniform1ui(locs.uBaseWorkItem, baseWorkItem);
        GL30.glUniform1ui(locs.uBaseOutputSlot, baseOutputSlot);
        GL30.glUniform1ui(locs.uSectionRecordCapacity, sectionRecordCap);
        if (useIndirectCount) {
            GL30.glUniform1ui(locs.uRegionSliceOffset, sliceOffset);
            GL30.glUniform1ui(locs.uRegionCapacity, effectiveRegionCount);
        }
        GL20.glUniform3i(locs.uCameraBlock, camBlockX, camBlockY, camBlockZ);
        GL20.glUniform3f(locs.uCameraFrac, camFracX, camFracY, camFracZ);
        GL20.glUniform3i(locs.uRealCameraBlock, realCamBlockX, realCamBlockY, realCamBlockZ);
        GL20.glUniform3f(locs.uRealCameraFrac, realCamFracX, realCamFracY, realCamFracZ);
        GL20.glUniform4fv(locs.uFrustumPlanes, frustumPlanes);
        GL20.glUniform1f(locs.uMaxDistSq, maxDistSq);
        GL20.glUniform1f(locs.uFogEndSq, fogEndSq);
        GL20.glUniform1i(locs.uCircularEnabled, circularEnabled ? 1 : 0);
        GL20.glUniform1i(locs.uFogCullEnabled, fogCullEnabled ? 1 : 0);
    }

    private void bindHiZUniforms(UniformLocs locs, HiZPyramid hiZPyramid) {
        GlStateManager.setActiveTexture(GL13.GL_TEXTURE0 + HIZ_TEX_UNIT);
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + HIZ_TEX_UNIT);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, hiZPyramid.getPyramidTextureId());
        GL20.glUniform1i(locs.uHiZPyramid, HIZ_TEX_UNIT);
        GL20.glUniformMatrix4fv(locs.uPrevMvp, false, hiZPyramid.getPrevMvp());
        GL20.glUniform3i(locs.uPrevCameraBlock,
                hiZPyramid.getPrevCamBlockX(), hiZPyramid.getPrevCamBlockY(), hiZPyramid.getPrevCamBlockZ());
        GL20.glUniform3f(locs.uPrevCameraFrac,
                hiZPyramid.getPrevCamFracX(), hiZPyramid.getPrevCamFracY(), hiZPyramid.getPrevCamFracZ());
        GL20.glUniform2i(locs.uHiZSize, hiZPyramid.getWidth(), hiZPyramid.getHeight());
        GL20.glUniform1i(locs.uHiZMaxMip, hiZPyramid.getMaxMipLevel());
        GL20.glUniform1i(locs.uHiZValid, hiZPyramid.isValidForSampling() ? 1 : 0);
    }

    private void bindCoreSsbos(GpuSectionTable sectionTable, PersistentRingBuffer ringBuffer, boolean twoPhase) {
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, sectionTable.getBufferId());
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 1, workItemBuffer.getBufferId());
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 2, ringBuffer.getCmdBufferId());
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 3, ringBuffer.getMetaBufferId());
        if (useIndirectCount) {
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 4, drawCountBuffer.getBufferId());
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 5, regionOutBaseBuffer.getBufferId());
        }
        if (twoPhase) {
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 6, occludedWorkBufferId);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 7, occludedDispatchBuffer.getBufferId());
        }
    }

    private void unbindCoreSsbos(boolean twoPhase, boolean useHiZ) {
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, 0);
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 1, 0);
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 2, 0);
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 3, 0);
        if (useIndirectCount) {
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 4, 0);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 5, 0);
        }
        if (twoPhase) {
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 6, 0);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 7, 0);
        }
        if (useHiZ) {
            GlStateManager.setActiveTexture(GL13.GL_TEXTURE0 + HIZ_TEX_UNIT);
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + HIZ_TEX_UNIT);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        }
    }

    public void bindParameterBuffer() {
        if (useIndirectCount && drawCountBuffer.isAllocated()) {
            int target = useArbIndirectCount
                    ? ARBIndirectParameters.GL_PARAMETER_BUFFER_ARB
                    : GL46.GL_PARAMETER_BUFFER;
            GL15.glBindBuffer(target, drawCountBuffer.getBufferId());
        }
    }

    public void unbindParameterBuffer() {
        if (useIndirectCount) {
            int target = useArbIndirectCount
                    ? ARBIndirectParameters.GL_PARAMETER_BUFFER_ARB
                    : GL46.GL_PARAMETER_BUFFER;
            GL15.glBindBuffer(target, 0);
        }
    }

    public void issueRegionDraw(long cmdByteOffset, int regionIndex, int maxDrawCount) {
        if (useIndirectCount) {
            if (regionIndex >= regionCapacity) {
                return;
            }
            long countOffset = (long) (activeRegionSliceOffset + regionIndex) * 4L;
            if (useArbIndirectCount) {
                ARBIndirectParameters.glMultiDrawElementsIndirectCountARB(
                        GL11.GL_TRIANGLES,
                        GL11.GL_UNSIGNED_SHORT,
                        cmdByteOffset,
                        countOffset,
                        maxDrawCount,
                        PersistentRingBuffer.COMMAND_STRIDE_BYTES
                );
            } else {
                GL46.glMultiDrawElementsIndirectCount(
                        GL11.GL_TRIANGLES,
                        GL11.GL_UNSIGNED_SHORT,
                        cmdByteOffset,
                        countOffset,
                        maxDrawCount,
                        PersistentRingBuffer.COMMAND_STRIDE_BYTES
                );
            }
        } else {
            GL43.nglMultiDrawElementsIndirect(
                    GL11.GL_TRIANGLES,
                    GL11.GL_UNSIGNED_SHORT,
                    cmdByteOffset,
                    maxDrawCount,
                    PersistentRingBuffer.COMMAND_STRIDE_BYTES
            );
        }
    }

    public void destroy() {
        if (programPlain != 0) {
            GL20.glDeleteProgram(programPlain);
            programPlain = 0;
        }
        if (programHiZ != 0) {
            GL20.glDeleteProgram(programHiZ);
            programHiZ = 0;
        }
        if (programHiZTwoPhase != 0) {
            GL20.glDeleteProgram(programHiZTwoPhase);
            programHiZTwoPhase = 0;
        }
        workItemBuffer.destroy();
        drawCountBuffer.destroy();
        regionOutBaseBuffer.destroy();
        occludedDispatchBuffer.destroy();
        if (occludedWorkBufferId != 0) {
            GL15.glDeleteBuffers(occludedWorkBufferId);
            occludedWorkBufferId = 0;
        }
        occludedCapacityPerFrame = 0;
        workItemCapacityPerFrame = 0;
        regionCapacity = 0;
        frameWorkCursor = 0;
        framePassCursor = 0;
        activeRegionSliceOffset = 0;
        pendingRegionGrowth = 0;
        pendingWorkGrowth = 0;
        initialized = false;
    }
}
