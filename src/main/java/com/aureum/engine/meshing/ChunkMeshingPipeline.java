package com.aureum.engine.meshing;

import com.aureum.AureumMod;
import com.aureum.config.AureumConfig;
import com.aureum.core.memory.OffHeapArenaManager;
import com.aureum.engine.EngineConstants;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.engine.backend.RenderPassType;
import com.aureum.engine.culling.SectionPosKey;
import com.aureum.engine.culling.SectionVisibility;
import com.aureum.engine.pipeline.CompatibilityFallback;
import com.aureum.features.colormaps.CustomColormapManager;
import com.aureum.features.ctm.BetterGrassSnowEvaluator;
import com.aureum.features.ctm.CtmEvaluator;
import it.unimi.dsi.fastutil.longs.Long2IntFunction;
import net.minecraft.block.Block;
import net.minecraft.block.BlockLeaves;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockRendererDispatcher;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.color.BlockColors;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.init.Blocks;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraftforge.client.ForgeHooksClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongPredicate;

public final class ChunkMeshingPipeline implements AutoCloseable {
    private static final EnumFacing[] FACINGS = EnumFacing.values();
    private static final BlockRenderLayer[] LAYERS = BlockRenderLayer.values();

    private final OffHeapArenaManager arenaManager;
    private final CompatibilityFallback fallback;
    private final int workerThreads;
    private final WorldSlice.Pool slicePool;
    private final ThreadPoolExecutor workerPool;
    private final ConcurrentLinkedQueue<ChunkRenderBackend.SectionMeshData> completedMeshes = new ConcurrentLinkedQueue<>();
    private final ThreadLocal<WorkerScratch> workerScratch = ThreadLocal.withInitial(WorkerScratch::new);
    private final AtomicInteger pendingTaskCount = new AtomicInteger(0);
    private final AtomicLong builtSectionsTotal = new AtomicLong();
    private final AtomicLong skippedStaleTasks = new AtomicLong();
    private final AtomicLong nextSequence = new AtomicLong();
    private final Set<Block> warnedBlocks = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<Long, AtomicInteger> latestScheduledVersion = new ConcurrentHashMap<>(4096);
    private final ConcurrentHashMap<Long, Integer> sectionRetryCounts = new ConcurrentHashMap<>();
    private final ConcurrentLinkedQueue<Long> retrySectionKeys = new ConcurrentLinkedQueue<>();
    private final ConcurrentHashMap<Thread, ActiveWorkerTask> activeTasks = new ConcurrentHashMap<>();
    private volatile boolean closed = false;
    private boolean lastDrainVisibilityChanged = false;
    private long lastStallCheckNs = 0L;

    private record ActiveWorkerTask(long sectionKey, long startNs) {
    }

    public ChunkMeshingPipeline(OffHeapArenaManager arenaManager, CompatibilityFallback fallback, int workerThreads) {
        this.arenaManager = arenaManager;
        this.fallback = fallback;
        int threads = Math.max(1, workerThreads);
        this.workerThreads = threads;
        this.slicePool = new WorldSlice.Pool(Math.max(32, threads * 16) + threads);

        AtomicInteger threadId = new AtomicInteger(1);
        ThreadFactory factory = r -> {
            Thread t = new Thread(r, "Aureum-Mesher-" + threadId.getAndIncrement());
            t.setDaemon(true);
            t.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 1));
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
        pendingTaskCount.incrementAndGet();
        try {
            workerPool.execute(new MeshTask(slice, key, distSqToCamera, version, urgent, nextSequence.getAndIncrement()));
        } catch (RejectedExecutionException ignored) {
            pendingTaskCount.decrementAndGet();
            slicePool.release(slice);
        }
    }

    public void invalidateSection(long sectionKey) {
        latestScheduledVersion.remove(sectionKey);
        sectionRetryCounts.remove(sectionKey);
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
        sectionRetryCounts.clear();
        retrySectionKeys.clear();
        warnedBlocks.clear();
        ArrayList<Runnable> drained = new ArrayList<>();
        workerPool.getQueue().drainTo(drained);
        for (int i = 0, n = drained.size(); i < n; i++) {
            if (drained.get(i) instanceof MeshTask task) {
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

    private void buildSectionOnWorker(WorldSlice slice, long sectionKey, int version) {
        WorkerScratch scratch = workerScratch.get();
        QuadEncoder encoder = scratch.encoder;
        encoder.setFallback(fallback);
        encoder.reset();
        boolean[] opaque = scratch.opaque;
        boolean[] opaqueFull18 = scratch.opaqueFull18;

        for (int i = 0; i < WorldSlice.VOLUME; i++) {
            IBlockState st = slice.getBlockStateRaw(i);
            opaqueFull18[i] = st != null
                    && st.getBlock() != Blocks.AIR
                    && !(st.getBlock() instanceof BlockLeaves)
                    && st.isOpaqueCube()
                    && st.isFullCube();
        }

        Minecraft mc = Minecraft.getMinecraft();
        BlockRendererDispatcher dispatcher = mc.getBlockRendererDispatcher();
        BlockColors blockColors = mc.getBlockColors();
        boolean useSmoothAo = mc.gameSettings.ambientOcclusion != 0;
        AureumConfig cfg = AureumMod.getConfig();
        boolean ctmEnabled = cfg.enableCtm;
        AureumConfig.BetterGrassMode betterGrassMode = cfg.betterGrassMode;
        boolean betterSnowEnabled = cfg.enableBetterSnow;
        BlockPos.MutableBlockPos worldPos = scratch.worldPos;
        int baseX = slice.getChunkX() << 4;
        int baseY = slice.getSectionY() << 4;
        int baseZ = slice.getChunkZ() << 4;
        boolean needsMainThreadRetry = false;

        for (int ly = 0; ly < 16; ly++) {
            int yShift = ly << 8;
            int sliceYBase = (ly + 1) * WorldSlice.AREA;
            for (int lz = 0; lz < 16; lz++) {
                int zShift = yShift | (lz << 4);
                int sliceYZBase = sliceYBase + (lz + 1) * WorldSlice.SIDE;
                for (int lx = 0; lx < 16; lx++) {
                    int sliceIdx = sliceYZBase + (lx + 1);
                    IBlockState rawState = slice.getBlockStateRaw(sliceIdx);
                    Block block = rawState.getBlock();
                    if (block == Blocks.AIR) {
                        opaque[zShift | lx] = false;
                        continue;
                    }

                    boolean selfOpaqueFull = opaqueFull18[sliceIdx];
                    if (selfOpaqueFull
                            && opaqueFull18[sliceIdx - 1]
                            && opaqueFull18[sliceIdx + 1]
                            && opaqueFull18[sliceIdx - WorldSlice.SIDE]
                            && opaqueFull18[sliceIdx + WorldSlice.SIDE]
                            && opaqueFull18[sliceIdx - WorldSlice.AREA]
                            && opaqueFull18[sliceIdx + WorldSlice.AREA]) {
                        opaque[zShift | lx] = true;
                        continue;
                    }

                    worldPos.setPos(baseX + lx, baseY + ly, baseZ + lz);
                    WorldSlice.PreCapturedBlock preCaptured = slice.getPreCapturedBlock(sliceIdx);
                    IBlockState state = preCaptured != null ? preCaptured.actualState() : rawState;
                    if (preCaptured == null) {
                        try {
                            state = rawState.getActualState(slice, worldPos);
                        } catch (RuntimeException | LinkageError e) {
                            warnOnce(block, "getActualState", e);
                            if (fallback.markBlockRequiresMainThread(block)) {
                                needsMainThreadRetry = true;
                            }
                            fallback.recordFallbackBlock();
                        }
                    }

                    boolean isOpaque = state.isOpaqueCube()
                            && state.isFullCube()
                            && !(block instanceof BlockLeaves);
                    opaque[zShift | lx] = isOpaque;

                    EnumBlockRenderType renderType = state.getRenderType();
                    if (renderType == EnumBlockRenderType.INVISIBLE || renderType == EnumBlockRenderType.ENTITYBLOCK_ANIMATED) {
                        continue;
                    }

                    int layerMask = preCaptured != null ? preCaptured.layerMask() : computeLayerMask(block, state);
                    if (layerMask == 0) {
                        continue;
                    }

                    if (renderType == EnumBlockRenderType.LIQUID) {
                        int fluidTint = safeColorMultiplier(blockColors, state, slice, worldPos, 0);
                        for (int li = 0; li < LAYERS.length; li++) {
                            if ((layerMask & (1 << li)) != 0) {
                                RenderPassType pass = QuadEncoder.toPassType(LAYERS[li]);
                                try {
                                    FluidMesher.meshLiquid(slice, state, worldPos, lx, ly, lz, pass, fluidTint, encoder);
                                } catch (RuntimeException | LinkageError e) {
                                    warnOnce(block, "meshLiquid", e);
                                    if (fallback.markBlockRequiresMainThread(block)) {
                                        needsMainThreadRetry = true;
                                    }
                                    fallback.recordFallbackBlock();
                                }
                            }
                        }
                        continue;
                    }

                    long rand = MathHelper.getPositionRandom(worldPos);
                    boolean useNeighborLight = state.useNeighborBrightness();
                    int blockEmitLight;
                    Vec3d offset;
                    try {
                        blockEmitLight = Math.max(0, Math.min(15, state.getLightValue(slice, worldPos))) * 17;
                        offset = state.getOffset(slice, worldPos);
                    } catch (RuntimeException | LinkageError e) {
                        warnOnce(block, "lightOrOffset", e);
                        if (fallback.markBlockRequiresMainThread(block)) {
                            needsMainThreadRetry = true;
                        }
                        fallback.recordFallbackBlock();
                        blockEmitLight = 0;
                        offset = Vec3d.ZERO;
                    }
                    float ox = (float) offset.x;
                    float oy = (float) offset.y;
                    float oz = (float) offset.z;

                    int sideMask = 0;
                    for (int fi = 0; fi < FACINGS.length; fi++) {
                        EnumFacing face = FACINGS[fi];
                        if (isOpaque && opaqueFull18[sliceIdx + faceSliceStep(face)]) {
                            continue;
                        }
                        try {
                            if (state.shouldSideBeRendered(slice, worldPos, face)) {
                                sideMask |= (1 << fi);
                            }
                        } catch (RuntimeException | LinkageError e) {
                            warnOnce(block, "shouldSideBeRendered", e);
                            if (fallback.markBlockRequiresMainThread(block)) {
                                needsMainThreadRetry = true;
                            }
                            fallback.recordFallbackBlock();
                            sideMask |= (1 << fi);
                        }
                    }

                    if (preCaptured != null) {
                        emitPreCapturedBlock(
                                slice, opaqueFull18, preCaptured, state,
                                lx, ly, lz, ox, oy, oz,
                                sideMask, isOpaque, useNeighborLight, blockEmitLight,
                                useSmoothAo && preCaptured.ambientOcclusion(),
                                encoder, scratch
                        );
                    } else {
                        IBakedModel model = dispatcher.getModelForState(state);
                        boolean aoEnabled = useSmoothAo && model.isAmbientOcclusion(state);
                        boolean isChiselCtmModel = isExternalCtmModel(model);

                        for (int li = 0; li < LAYERS.length; li++) {
                            if ((layerMask & (1 << li)) == 0) {
                                continue;
                            }
                            BlockRenderLayer layer = LAYERS[li];
                            RenderPassType pass = QuadEncoder.toPassType(layer);
                            ForgeHooksClient.setRenderLayer(layer);
                            try {
                                IBlockState layerState = state;
                                try {
                                    layerState = block.getExtendedState(state, slice, worldPos);
                                } catch (RuntimeException | LinkageError e) {
                                    warnOnce(block, "getExtendedState", e);
                                    if (fallback.markBlockRequiresMainThread(block)) {
                                        needsMainThreadRetry = true;
                                    }
                                    fallback.recordFallbackBlock();
                                }

                                for (int fi = 0; fi < FACINGS.length; fi++) {
                                    if ((sideMask & (1 << fi)) == 0) {
                                        continue;
                                    }
                                    EnumFacing face = FACINGS[fi];
                                    List<BakedQuad> quads = model.getQuads(layerState, face, rand);
                                    if (quads.isEmpty()) {
                                        continue;
                                    }
                                    IBlockState bgOverride = (!isChiselCtmModel && betterGrassMode != AureumConfig.BetterGrassMode.OFF)
                                            ? BetterGrassSnowEvaluator.resolveBetterGrassOverride(slice, layerState, lx, ly, lz, face, betterGrassMode)
                                            : null;
                                    TextureAtlasSprite bgSprite = null;
                                    boolean bgUseGrassTint = false;
                                    if (bgOverride != null) {
                                        IBakedModel bgModel = dispatcher.getModelForState(bgOverride);
                                        List<BakedQuad> topQuads = bgModel.getQuads(bgOverride, EnumFacing.UP, rand);
                                        if (!topQuads.isEmpty()) {
                                            BakedQuad topQuad = topQuads.get(0);
                                            bgSprite = topQuad.getSprite();
                                            bgUseGrassTint = topQuad.hasTintIndex();
                                        }
                                    }
                                    int nx = lx + face.getXOffset();
                                    int ny = ly + face.getYOffset();
                                    int nz = lz + face.getZOffset();
                                    int bl = Math.max(blockEmitLight, slice.getBlockLight(nx, ny, nz) * 17);
                                    int sl = slice.getSkyLight(nx, ny, nz) * 17;
                                    if (useNeighborLight) {
                                        bl = Math.max(bl, slice.getBlockLight(lx, ly, lz) * 17);
                                        sl = Math.max(sl, slice.getSkyLight(lx, ly, lz) * 17);
                                    }
                                    for (int qi = 0, qn = quads.size(); qi < qn; qi++) {
                                        BakedQuad quad = quads.get(qi);
                                        float shade = quad.shouldApplyDiffuseLighting()
                                                ? SmoothLightingEngine.faceShade(face)
                                                : 1.0f;
                                        TextureAtlasSprite overrideSprite = bgSprite;
                                        int tint;
                                        if (bgSprite != null) {
                                            tint = bgUseGrassTint
                                                    ? safeColorMultiplier(blockColors, bgOverride, slice, worldPos, 0)
                                                    : 0xFFFFFF;
                                        } else {
                                            tint = quad.hasTintIndex()
                                                    ? safeColorMultiplier(blockColors, layerState, slice, worldPos, quad.getTintIndex())
                                                    : 0xFFFFFF;
                                            if (ctmEnabled && !isChiselCtmModel) {
                                                overrideSprite = CtmEvaluator.evaluate(
                                                        slice, layerState,
                                                        lx, ly, lz,
                                                        baseX + lx, baseY + ly, baseZ + lz,
                                                        face, quad.getSprite()
                                                );
                                            }
                                        }
                                        float[] vAo = null;
                                        int[] vBl = null;
                                        int[] vSl = null;
                                        if (aoEnabled && quad.shouldApplyDiffuseLighting()) {
                                            SmoothLightingEngine.computeQuadSmoothLighting(
                                                    slice, opaqueFull18,
                                                    nx, ny, nz, face, quad,
                                                    bl, sl,
                                                    scratch.aoScratch, scratch.blScratch, scratch.slScratch
                                            );
                                            vAo = scratch.aoScratch;
                                            vBl = scratch.blScratch;
                                            vSl = scratch.slScratch;
                                        }
                                        encoder.encodeQuad(pass, face, quad, lx, ly, lz, ox, oy, oz,
                                                tint, bl, sl, shade, vAo, vBl, vSl, overrideSprite);
                                        if (bgSprite != null) {
                                            break;
                                        }
                                    }
                                }

                                List<BakedQuad> generalQuads = model.getQuads(layerState, null, rand);
                                if (!generalQuads.isEmpty()) {
                                    int selfBl = Math.max(blockEmitLight, slice.getBlockLight(lx, ly, lz) * 17);
                                    int selfSl = slice.getSkyLight(lx, ly, lz) * 17;
                                    for (int qi = 0, qn = generalQuads.size(); qi < qn; qi++) {
                                        BakedQuad quad = generalQuads.get(qi);
                                        int tint = quad.hasTintIndex()
                                                ? safeColorMultiplier(blockColors, layerState, slice, worldPos, quad.getTintIndex())
                                                : 0xFFFFFF;
                                        EnumFacing quadFace = quad.getFace();
                                        float shade = quad.shouldApplyDiffuseLighting() && quadFace != null
                                                ? SmoothLightingEngine.faceShade(quadFace)
                                                : 1.0f;

                                        int sampleX = lx;
                                        int sampleY = ly;
                                        int sampleZ = lz;
                                        int qBl = selfBl;
                                        int qSl = selfSl;
                                        if (quadFace != null && (isOpaque || useNeighborLight)) {
                                            int nx = lx + quadFace.getXOffset();
                                            int ny = ly + quadFace.getYOffset();
                                            int nz = lz + quadFace.getZOffset();
                                            int nBl = Math.max(blockEmitLight, slice.getBlockLight(nx, ny, nz) * 17);
                                            int nSl = slice.getSkyLight(nx, ny, nz) * 17;
                                            if (isOpaque) {
                                                sampleX = nx;
                                                sampleY = ny;
                                                sampleZ = nz;
                                                qBl = nBl;
                                                qSl = nSl;
                                            } else {
                                                qBl = Math.max(selfBl, nBl);
                                                qSl = Math.max(selfSl, nSl);
                                            }
                                        }

                                        float[] vAo = null;
                                        int[] vBl = null;
                                        int[] vSl = null;
                                        if (aoEnabled && quad.shouldApplyDiffuseLighting() && quadFace != null) {
                                            SmoothLightingEngine.computeQuadSmoothLighting(
                                                    slice, opaqueFull18,
                                                    sampleX, sampleY, sampleZ, quadFace, quad,
                                                    qBl, qSl,
                                                    scratch.aoScratch, scratch.blScratch, scratch.slScratch
                                            );
                                            vAo = scratch.aoScratch;
                                            vBl = scratch.blScratch;
                                            vSl = scratch.slScratch;
                                        }
                                        TextureAtlasSprite overrideSprite = (ctmEnabled && !isChiselCtmModel && quadFace != null)
                                                ? CtmEvaluator.evaluate(
                                                        slice, layerState,
                                                        lx, ly, lz,
                                                        baseX + lx, baseY + ly, baseZ + lz,
                                                        quadFace, quad.getSprite()
                                                )
                                                : null;
                                        encoder.encodeQuad(pass, null, quad, lx, ly, lz, ox, oy, oz,
                                                tint, qBl, qSl, shade, vAo, vBl, vSl, overrideSprite);
                                    }
                                }
                            } catch (RuntimeException | LinkageError e) {
                                warnOnce(block, "getQuads", e);
                                if (fallback.markBlockRequiresMainThread(block)) {
                                    needsMainThreadRetry = true;
                                }
                                fallback.recordFallbackBlock();
                            } finally {
                                ForgeHooksClient.setRenderLayer(null);
                            }
                        }
                    }

                    if (betterSnowEnabled && BetterGrassSnowEvaluator.shouldRenderBetterSnow(slice, state, lx, ly, lz, true)) {
                        emitBetterSnow(slice, opaqueFull18, dispatcher, rand, lx, ly, lz, blockEmitLight, useSmoothAo, encoder, scratch);
                    }
                }
            }
        }

        long visibilityMask = SectionVisibility.compute(opaque, scratch.visQueue, scratch.visVisited);
        ChunkRenderBackend.SectionMeshData mesh = encoder.build(
                arenaManager,
                slice.getChunkX(),
                slice.getSectionY(),
                slice.getChunkZ(),
                visibilityMask,
                version
        );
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
        if (needsMainThreadRetry && !closed) {
            retrySectionKeys.offer(sectionKey);
        }
    }

    private static void emitPreCapturedBlock(
            WorldSlice slice,
            boolean[] opaqueFull18,
            WorldSlice.PreCapturedBlock pre,
            IBlockState state,
            int lx, int ly, int lz,
            float ox, float oy, float oz,
            int sideMask,
            boolean isOpaque,
            boolean useNeighborLight,
            int blockEmitLight,
            boolean aoEnabled,
            QuadEncoder encoder,
            WorkerScratch scratch
    ) {
        int layerMask = pre.layerMask();
        int selfBl = Math.max(blockEmitLight, slice.getBlockLight(lx, ly, lz) * 17);
        int selfSl = slice.getSkyLight(lx, ly, lz) * 17;

        for (int li = 0; li < LAYERS.length; li++) {
            if ((layerMask & (1 << li)) == 0) {
                continue;
            }
            RenderPassType pass = QuadEncoder.toPassType(LAYERS[li]);

            for (int fi = 0; fi < FACINGS.length; fi++) {
                if ((sideMask & (1 << fi)) == 0) {
                    continue;
                }
                List<BakedQuad> quads = pre.faceQuadsByLayer()[li][fi];
                if (quads == null || quads.isEmpty()) {
                    continue;
                }
                EnumFacing face = FACINGS[fi];
                int nx = lx + face.getXOffset();
                int ny = ly + face.getYOffset();
                int nz = lz + face.getZOffset();
                int bl = Math.max(blockEmitLight, slice.getBlockLight(nx, ny, nz) * 17);
                int sl = slice.getSkyLight(nx, ny, nz) * 17;
                if (useNeighborLight) {
                    bl = Math.max(bl, selfBl);
                    sl = Math.max(sl, selfSl);
                }
                for (int qi = 0, qn = quads.size(); qi < qn; qi++) {
                    BakedQuad quad = quads.get(qi);
                    float shade = quad.shouldApplyDiffuseLighting() ? SmoothLightingEngine.faceShade(face) : 1.0f;
                    int qTint = quad.hasTintIndex() ? pre.resolveTint(li, quad.getTintIndex()) : 0xFFFFFF;
                    float[] vAo = null;
                    int[] vBl = null;
                    int[] vSl = null;
                    if (aoEnabled && quad.shouldApplyDiffuseLighting()) {
                        SmoothLightingEngine.computeQuadSmoothLighting(
                                slice, opaqueFull18, nx, ny, nz, face, quad, bl, sl,
                                scratch.aoScratch, scratch.blScratch, scratch.slScratch
                        );
                        vAo = scratch.aoScratch;
                        vBl = scratch.blScratch;
                        vSl = scratch.slScratch;
                    }
                    encoder.encodeQuad(pass, face, quad, lx, ly, lz, ox, oy, oz, qTint, bl, sl, shade, vAo, vBl, vSl, null);
                }
            }

            List<BakedQuad> generalQuads = pre.generalQuadsByLayer()[li];
            if (generalQuads != null && !generalQuads.isEmpty()) {
                for (int qi = 0, qn = generalQuads.size(); qi < qn; qi++) {
                    BakedQuad quad = generalQuads.get(qi);
                    EnumFacing qf = quad.getFace();
                    float shade = quad.shouldApplyDiffuseLighting() && qf != null
                            ? SmoothLightingEngine.faceShade(qf)
                            : 1.0f;
                    int qTint = quad.hasTintIndex() ? pre.resolveTint(li, quad.getTintIndex()) : 0xFFFFFF;
                    int sampleX = lx;
                    int sampleY = ly;
                    int sampleZ = lz;
                    int qBl = selfBl;
                    int qSl = selfSl;
                    if (qf != null && (isOpaque || useNeighborLight)) {
                        int nx = lx + qf.getXOffset();
                        int ny = ly + qf.getYOffset();
                        int nz = lz + qf.getZOffset();
                        int nBl = Math.max(blockEmitLight, slice.getBlockLight(nx, ny, nz) * 17);
                        int nSl = slice.getSkyLight(nx, ny, nz) * 17;
                        if (isOpaque) {
                            sampleX = nx;
                            sampleY = ny;
                            sampleZ = nz;
                            qBl = nBl;
                            qSl = nSl;
                        } else {
                            qBl = Math.max(selfBl, nBl);
                            qSl = Math.max(selfSl, nSl);
                        }
                    }
                    float[] vAo = null;
                    int[] vBl = null;
                    int[] vSl = null;
                    if (aoEnabled && quad.shouldApplyDiffuseLighting() && qf != null) {
                        SmoothLightingEngine.computeQuadSmoothLighting(
                                slice, opaqueFull18, sampleX, sampleY, sampleZ, qf, quad, qBl, qSl,
                                scratch.aoScratch, scratch.blScratch, scratch.slScratch
                        );
                        vAo = scratch.aoScratch;
                        vBl = scratch.blScratch;
                        vSl = scratch.slScratch;
                    }
                    encoder.encodeQuad(pass, null, quad, lx, ly, lz, ox, oy, oz, qTint, qBl, qSl, shade, vAo, vBl, vSl, null);
                }
            }
        }
    }

    private static void emitBetterSnow(
            WorldSlice slice,
            boolean[] opaqueFull18,
            BlockRendererDispatcher dispatcher,
            long rand,
            int lx, int ly, int lz,
            int blockEmitLight,
            boolean useSmoothAo,
            QuadEncoder encoder,
            WorkerScratch scratch
    ) {
        IBlockState snowState = Blocks.SNOW_LAYER.getDefaultState();
        IBakedModel snowModel = dispatcher.getModelForState(snowState);
        int snowBl = Math.max(blockEmitLight, slice.getBlockLight(lx, ly, lz) * 17);
        int snowSl = slice.getSkyLight(lx, ly, lz) * 17;
        ForgeHooksClient.setRenderLayer(BlockRenderLayer.SOLID);
        try {
            for (int fi = 0; fi < FACINGS.length; fi++) {
                EnumFacing f = FACINGS[fi];
                int nx = lx + f.getXOffset();
                int ny = ly + f.getYOffset();
                int nz = lz + f.getZOffset();
                if (WorldSlice.inBounds(nx, ny, nz) && opaqueFull18[WorldSlice.index(nx, ny, nz)]) {
                    continue;
                }
                List<BakedQuad> sq = snowModel.getQuads(snowState, f, rand);
                float sShade = SmoothLightingEngine.faceShade(f);
                for (int qi = 0, qn = sq.size(); qi < qn; qi++) {
                    BakedQuad q = sq.get(qi);
                    float[] vAo = null;
                    int[] vBl = null;
                    int[] vSl = null;
                    if (useSmoothAo && q.shouldApplyDiffuseLighting()) {
                        SmoothLightingEngine.computeQuadSmoothLighting(
                                slice, opaqueFull18, nx, ny, nz, f, q, snowBl, snowSl,
                                scratch.aoScratch, scratch.blScratch, scratch.slScratch
                        );
                        vAo = scratch.aoScratch;
                        vBl = scratch.blScratch;
                        vSl = scratch.slScratch;
                    }
                    encoder.encodeQuad(RenderPassType.SOLID, f, q, lx, ly, lz, 0f, 0f, 0f,
                            0xFFFFFF, snowBl, snowSl, sShade, vAo, vBl, vSl, null);
                }
            }
            List<BakedQuad> sGen = snowModel.getQuads(snowState, null, rand);
            for (int qi = 0, qn = sGen.size(); qi < qn; qi++) {
                BakedQuad q = sGen.get(qi);
                EnumFacing qf = q.getFace();
                float sShade = qf != null ? SmoothLightingEngine.faceShade(qf) : 1.0f;
                encoder.encodeQuad(RenderPassType.SOLID, null, q, lx, ly, lz, 0f, 0f, 0f,
                        0xFFFFFF, snowBl, snowSl, sShade, null, null, null, null);
            }
        } finally {
            ForgeHooksClient.setRenderLayer(null);
        }
    }

    private static int computeLayerMask(Block block, IBlockState state) {
        int mask = 0;
        for (int li = 0; li < LAYERS.length; li++) {
            if (block.canRenderInLayer(state, LAYERS[li])) {
                mask |= (1 << li);
            }
        }
        return mask;
    }

    private static final ClassValue<Boolean> EXTERNAL_CTM_CACHE = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            String name = type.getName();
            return name.startsWith("team.chisel.ctm.") || name.contains(".ctm.");
        }
    };

    private static boolean isExternalCtmModel(IBakedModel model) {
        return EXTERNAL_CTM_CACHE.get(model.getClass());
    }

    private static int faceSliceStep(EnumFacing face) {
        return switch (face) {
            case WEST -> -1;
            case EAST -> 1;
            case NORTH -> -WorldSlice.SIDE;
            case SOUTH -> WorldSlice.SIDE;
            case DOWN -> -WorldSlice.AREA;
            case UP -> WorldSlice.AREA;
        };
    }

    private int safeColorMultiplier(
            BlockColors blockColors,
            IBlockState state,
            WorldSlice slice,
            BlockPos pos,
            int tintIndex
    ) {
        if (tintIndex == 0) {
            int lx = pos.getX() - (slice.getChunkX() << 4);
            int lz = pos.getZ() - (slice.getChunkZ() << 4);
            if (lx >= -1 && lx <= 16 && lz >= -1 && lz <= 16) {
                int customRgb = CustomColormapManager.getInstance().resolveBlockColor(
                        state, slice.getBiomeRaw(WorldSlice.biomeIndex(lx, lz)), pos.getY());
                if (customRgb >= 0) {
                    return customRgb;
                }
            }
        }
        try {
            int color = blockColors.colorMultiplier(state, slice, pos, tintIndex);
            return color == -1 ? 0xFFFFFF : (color & 0xFFFFFF);
        } catch (RuntimeException | LinkageError e) {
            warnOnce(state.getBlock(), "colorMultiplier", e);
            return 0xFFFFFF;
        }
    }

    private void warnOnce(Block block, String stage, Throwable e) {
        if (warnedBlocks.add(block)) {
            AureumMod.LOGGER.warn("Aureum meshing {} failed for block {}: {}", stage, block.getRegistryName(), e.toString());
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

    private static final class WorkerScratch {
        final QuadEncoder encoder = new QuadEncoder();
        final boolean[] opaque = new boolean[4096];
        final boolean[] opaqueFull18 = new boolean[WorldSlice.VOLUME];
        final int[] visQueue = new int[4096];
        final boolean[] visVisited = new boolean[4096];
        final float[] aoScratch = new float[4];
        final int[] blScratch = new int[4];
        final int[] slScratch = new int[4];
        final BlockPos.MutableBlockPos worldPos = new BlockPos.MutableBlockPos();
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

        MeshTask(WorldSlice slice, long sectionKey, double distSq, int version, boolean urgent, long sequenceId) {
            this.slice = slice;
            this.sectionKey = sectionKey;
            this.distSq = distSq;
            this.version = version;
            this.urgent = urgent;
            this.sequenceId = sequenceId;
        }

        @Override
        public void run() {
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
                buildSectionOnWorker(slice, sectionKey, version);
            } catch (OutOfMemoryError oom) {
                throw oom;
            } catch (Throwable t) {
                AureumMod.LOGGER.error("Aureum meshing task failed for section ({}, {}, {})",
                        slice.getChunkX(), slice.getSectionY(), slice.getChunkZ(), t);
                if (!closed) {
                    int retries = sectionRetryCounts.merge(sectionKey, 1, Integer::sum);
                    if (retries <= 3) {
                        retrySectionKeys.offer(sectionKey);
                    }
                }
            } finally {
                activeTasks.remove(current);
                pendingTaskCount.decrementAndGet();
                slicePool.release(slice);
            }
        }

        @Override
        public int compareTo(MeshTask other) {
            return compareTaskPriority(this.urgent, this.distSq, this.sequenceId, other.urgent, other.distSq, other.sequenceId);
        }
    }
}
