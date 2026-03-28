package com.aureum.engine.meshing;

import com.aureum.AureumMod;
import com.aureum.core.memory.OffHeapArenaManager;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.engine.backend.RenderPassType;
import com.aureum.engine.backend.gl45.GL45MDIBackend;
import com.aureum.engine.culling.GraphVisibilityCuller;
import com.aureum.engine.culling.SectionVisibility;
import com.aureum.engine.pipeline.CompatibilityFallback;
import it.unimi.dsi.fastutil.longs.Long2IntFunction;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockRendererDispatcher;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.color.BlockColors;
import net.minecraft.init.Blocks;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraftforge.client.ForgeHooksClient;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.PriorityBlockingQueue;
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
    private final WorldSlice.Pool slicePool;
    private final ThreadPoolExecutor workerPool;
    private final ConcurrentLinkedQueue<ChunkRenderBackend.SectionMeshData> completedMeshes = new ConcurrentLinkedQueue<>();
    private final ThreadLocal<WorkerScratch> workerScratch = ThreadLocal.withInitial(WorkerScratch::new);
    private final AtomicLong builtSectionsTotal = new AtomicLong();
    private final AtomicLong nextSequence = new AtomicLong();
    private final Set<Block> warnedBlocks = ConcurrentHashMap.newKeySet();

    public ChunkMeshingPipeline(OffHeapArenaManager arenaManager, CompatibilityFallback fallback, int workerThreads) {
        this.arenaManager = arenaManager;
        this.fallback = fallback;
        int threads = Math.max(1, workerThreads);
        this.slicePool = new WorldSlice.Pool(threads * 6);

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
        if (world == null || sectionY < 0 || sectionY >= 16) {
            return;
        }
        WorldSlice slice = slicePool.acquire();
        slice.capture(world, chunkX, sectionY, chunkZ);
        if (slice.isEmpty()) {
            slicePool.release(slice);
            completedMeshes.offer(new ChunkRenderBackend.SectionMeshData(
                    chunkX, sectionY, chunkZ, null, SectionVisibility.ALL_VISIBLE, version));
            return;
        }
        workerPool.execute(new MeshTask(slice, distSqToCamera, version, nextSequence.getAndIncrement()));
    }

    public int drainCompletedToBackend(
            GL45MDIBackend backend,
            long maxNanosBudget,
            Long2IntFunction currentVersionLookup,
            LongPredicate isSectionValid
    ) {
        long deadline = System.nanoTime() + maxNanosBudget;
        int uploaded = 0;
        ChunkRenderBackend.SectionMeshData mesh;
        while ((mesh = completedMeshes.poll()) != null) {
            try (ChunkRenderBackend.SectionMeshData toUpload = mesh) {
                long key = GraphVisibilityCuller.packKey(toUpload.chunkX, toUpload.sectionY, toUpload.chunkZ);
                if (!isSectionValid.test(key) || currentVersionLookup.get(key) != toUpload.version || toUpload.version <= 0) {
                    backend.recordStaleSectionDiscarded();
                } else if (toUpload.empty && toUpload.visibilityMask == SectionVisibility.ALL_VISIBLE) {
                    backend.removeSection(toUpload.chunkX, toUpload.sectionY, toUpload.chunkZ);
                    uploaded++;
                } else {
                    backend.uploadSection(toUpload.chunkX, toUpload.sectionY, toUpload.chunkZ, toUpload);
                    uploaded++;
                }
            }
            if (System.nanoTime() >= deadline) {
                break;
            }
        }
        return uploaded;
    }

    public void clearPending() {
        workerPool.getQueue().clear();
        ChunkRenderBackend.SectionMeshData mesh;
        while ((mesh = completedMeshes.poll()) != null) {
            mesh.close();
        }
    }

    public long getBuiltSectionsTotal() {
        return builtSectionsTotal.get();
    }

    private void buildSectionOnWorker(WorldSlice slice, int version) {
        WorkerScratch scratch = workerScratch.get();
        QuadEncoder encoder = scratch.encoder;
        encoder.reset();
        boolean[] opaque = scratch.opaque;

        Minecraft mc = Minecraft.getMinecraft();
        BlockRendererDispatcher dispatcher = mc.getBlockRendererDispatcher();
        BlockColors blockColors = mc.getBlockColors();
        boolean useSmoothAo = mc.gameSettings.ambientOcclusion != 0;
        BlockPos.MutableBlockPos worldPos = new BlockPos.MutableBlockPos();
        int baseX = slice.getChunkX() << 4;
        int baseY = slice.getSectionY() << 4;
        int baseZ = slice.getChunkZ() << 4;

        for (int ly = 0; ly < 16; ly++) {
            int yShift = ly << 8;
            for (int lz = 0; lz < 16; lz++) {
                int zShift = yShift | (lz << 4);
                for (int lx = 0; lx < 16; lx++) {
                    IBlockState rawState = slice.getBlockState(lx, ly, lz);
                    Block block = rawState.getBlock();
                    if (block == Blocks.AIR) {
                        opaque[zShift | lx] = false;
                        continue;
                    }

                    worldPos.setPos(baseX + lx, baseY + ly, baseZ + lz);
                    IBlockState state = rawState;
                    try {
                        state = rawState.getActualState(slice, worldPos);
                        state = block.getExtendedState(state, slice, worldPos);
                    } catch (RuntimeException e) {
                        warnOnce(block, "getActualState/getExtendedState", e);
                    }
                    opaque[zShift | lx] = state.isOpaqueCube();

                    EnumBlockRenderType renderType = state.getRenderType();
                    if (renderType == EnumBlockRenderType.INVISIBLE) {
                        continue;
                    }
                    if (renderType == EnumBlockRenderType.ENTITYBLOCK_ANIMATED) {
                        fallback.recordFallbackBlock();
                        continue;
                    }

                    int layerMask = 0;
                    for (int li = 0; li < LAYERS.length; li++) {
                        if (block.canRenderInLayer(state, LAYERS[li])) {
                            layerMask |= (1 << li);
                        }
                    }
                    if (layerMask == 0) {
                        continue;
                    }

                    if (renderType == EnumBlockRenderType.LIQUID) {
                        int fluidTint = safeColorMultiplier(blockColors, state, slice, worldPos, 0);
                        for (int li = 0; li < LAYERS.length; li++) {
                            if ((layerMask & (1 << li)) != 0) {
                                RenderPassType pass = QuadEncoder.toPassType(LAYERS[li]);
                                FluidMesher.meshLiquid(slice, state, worldPos, lx, ly, lz, pass, fluidTint, encoder);
                            }
                        }
                        continue;
                    }

                    long rand = MathHelper.getPositionRandom(worldPos);
                    boolean useNeighborLight = state.useNeighborBrightness();
                    Vec3d offset = state.getOffset(slice, worldPos);
                    float ox = (float) offset.x;
                    float oy = (float) offset.y;
                    float oz = (float) offset.z;

                    int sideMask = 0;
                    for (int fi = 0; fi < FACINGS.length; fi++) {
                        if (state.shouldSideBeRendered(slice, worldPos, FACINGS[fi])) {
                            sideMask |= (1 << fi);
                        }
                    }

                    IBakedModel model = dispatcher.getModelForState(state);
                    boolean aoEnabled = useSmoothAo && model.isAmbientOcclusion(state);

                    for (int li = 0; li < LAYERS.length; li++) {
                        if ((layerMask & (1 << li)) == 0) {
                            continue;
                        }
                        BlockRenderLayer layer = LAYERS[li];
                        RenderPassType pass = QuadEncoder.toPassType(layer);
                        ForgeHooksClient.setRenderLayer(layer);

                        for (int fi = 0; fi < FACINGS.length; fi++) {
                            if ((sideMask & (1 << fi)) == 0) {
                                continue;
                            }
                            EnumFacing face = FACINGS[fi];
                            List<BakedQuad> quads = model.getQuads(state, face, rand);
                            if (quads.isEmpty()) {
                                continue;
                            }
                            int nx = lx + face.getXOffset();
                            int ny = ly + face.getYOffset();
                            int nz = lz + face.getZOffset();
                            int bl = slice.getBlockLight(nx, ny, nz) * 17;
                            int sl = slice.getSkyLight(nx, ny, nz) * 17;
                            if (useNeighborLight) {
                                bl = Math.max(bl, slice.getBlockLight(lx, ly, lz) * 17);
                                sl = Math.max(sl, slice.getSkyLight(lx, ly, lz) * 17);
                            }
                            float shade = faceShade(face);
                            for (BakedQuad quad : quads) {
                                int tint = quad.hasTintIndex()
                                        ? safeColorMultiplier(blockColors, state, slice, worldPos, quad.getTintIndex())
                                        : 0xFFFFFF;
                                float[] vAo = null;
                                if (aoEnabled && quad.shouldApplyDiffuseLighting()) {
                                    computeQuadVertexAo(slice, nx, ny, nz, face, quad, scratch.aoScratch);
                                    vAo = scratch.aoScratch;
                                }
                                encoder.encodeQuad(pass, face, quad, lx, ly, lz, ox, oy, oz,
                                        tint, bl, sl, shade, vAo, null, null);
                            }
                        }

                        List<BakedQuad> generalQuads = model.getQuads(state, null, rand);
                        if (!generalQuads.isEmpty()) {
                            int bl = slice.getBlockLight(lx, ly, lz) * 17;
                            int sl = slice.getSkyLight(lx, ly, lz) * 17;
                            if (useNeighborLight) {
                                bl = Math.max(bl, slice.getBlockLight(lx, ly + 1, lz) * 17);
                                sl = Math.max(sl, slice.getSkyLight(lx, ly + 1, lz) * 17);
                            }
                            for (BakedQuad quad : generalQuads) {
                                int tint = quad.hasTintIndex()
                                        ? safeColorMultiplier(blockColors, state, slice, worldPos, quad.getTintIndex())
                                        : 0xFFFFFF;
                                float shade = quad.shouldApplyDiffuseLighting() && quad.getFace() != null
                                        ? faceShade(quad.getFace())
                                        : 1.0f;
                                encoder.encodeQuad(pass, null, quad, lx, ly, lz, ox, oy, oz,
                                        tint, bl, sl, shade, null, null, null);
                            }
                        }
                    }
                    ForgeHooksClient.setRenderLayer(null);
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
        completedMeshes.offer(mesh);
        builtSectionsTotal.incrementAndGet();
    }

    static void computeQuadVertexAo(
            WorldSlice slice,
            int nx, int ny, int nz,
            EnumFacing face,
            BakedQuad quad,
            float[] outAo4
    ) {
        int[] data = quad.getVertexData();
        if (data == null || data.length < 28) {
            outAo4[0] = outAo4[1] = outAo4[2] = outAo4[3] = 1.0f;
            return;
        }
        int strideInts = data.length / 4;
        for (int v = 0; v < 4; v++) {
            int base = v * strideInts;
            float vx = Float.intBitsToFloat(data[base]);
            float vy = Float.intBitsToFloat(data[base + 1]);
            float vz = Float.intBitsToFloat(data[base + 2]);
            outAo4[v] = computeVertexAo(slice, nx, ny, nz, face, vx, vy, vz);
        }
    }

    static float computeVertexAo(
            WorldSlice slice,
            int nx, int ny, int nz,
            EnumFacing face,
            float vx, float vy, float vz
    ) {
        boolean s1, s2, corner;
        switch (face) {
            case UP, DOWN -> {
                int dx = vx < 0.5f ? -1 : 1;
                int dz = vz < 0.5f ? -1 : 1;
                s1 = slice.getBlockState(nx + dx, ny, nz).isOpaqueCube();
                s2 = slice.getBlockState(nx, ny, nz + dz).isOpaqueCube();
                corner = (s1 && s2) || slice.getBlockState(nx + dx, ny, nz + dz).isOpaqueCube();
            }
            case NORTH, SOUTH -> {
                int dx = vx < 0.5f ? -1 : 1;
                int dy = vy < 0.5f ? -1 : 1;
                s1 = slice.getBlockState(nx + dx, ny, nz).isOpaqueCube();
                s2 = slice.getBlockState(nx, ny + dy, nz).isOpaqueCube();
                corner = (s1 && s2) || slice.getBlockState(nx + dx, ny + dy, nz).isOpaqueCube();
            }
            case WEST, EAST -> {
                int dz = vz < 0.5f ? -1 : 1;
                int dy = vy < 0.5f ? -1 : 1;
                s1 = slice.getBlockState(nx, ny, nz + dz).isOpaqueCube();
                s2 = slice.getBlockState(nx, ny + dy, nz).isOpaqueCube();
                corner = (s1 && s2) || slice.getBlockState(nx, ny + dy, nz + dz).isOpaqueCube();
            }
            default -> {
                return 1.0f;
            }
        }
        int occluders = (s1 && s2) ? 3 : ((s1 ? 1 : 0) + (s2 ? 1 : 0) + (corner ? 1 : 0));
        return aoFactor(occluders);
    }

    private static float aoFactor(int occluders) {
        return switch (occluders) {
            case 0 -> 1.0f;
            case 1 -> 0.85f;
            case 2 -> 0.70f;
            default -> 0.55f;
        };
    }

    private int safeColorMultiplier(
            BlockColors blockColors,
            IBlockState state,
            WorldSlice slice,
            BlockPos pos,
            int tintIndex
    ) {
        try {
            int color = blockColors.colorMultiplier(state, slice, pos, tintIndex);
            return color == -1 ? 0xFFFFFF : (color & 0xFFFFFF);
        } catch (RuntimeException e) {
            warnOnce(state.getBlock(), "colorMultiplier", e);
            return 0xFFFFFF;
        }
    }

    private void warnOnce(Block block, String stage, RuntimeException e) {
        if (warnedBlocks.add(block)) {
            AureumMod.LOGGER.warn("Aureum meshing {} failed for block {}: {}", stage, block.getRegistryName(), e.toString());
        }
    }

    private static float faceShade(EnumFacing face) {
        return switch (face) {
            case DOWN -> 0.5f;
            case UP -> 1.0f;
            case NORTH, SOUTH -> 0.8f;
            case WEST, EAST -> 0.6f;
        };
    }

    @Override
    public void close() {
        clearPending();
        workerPool.shutdownNow();
        try {
            workerPool.awaitTermination(200, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        clearPending();
    }

    private static final class WorkerScratch {
        final QuadEncoder encoder = new QuadEncoder();
        final boolean[] opaque = new boolean[4096];
        final int[] visQueue = new int[4096];
        final boolean[] visVisited = new boolean[4096];
        final float[] aoScratch = new float[4];
    }

    private final class MeshTask implements Runnable, Comparable<MeshTask> {
        private final WorldSlice slice;
        private final double distSq;
        private final int version;
        private final long sequenceId;

        MeshTask(WorldSlice slice, double distSq, int version, long sequenceId) {
            this.slice = slice;
            this.distSq = distSq;
            this.version = version;
            this.sequenceId = sequenceId;
        }

        @Override
        public void run() {
            try {
                buildSectionOnWorker(slice, version);
            } finally {
                slicePool.release(slice);
            }
        }

        @Override
        public int compareTo(MeshTask other) {
            int cmp = Double.compare(this.distSq, other.distSq);
            return cmp != 0 ? cmp : Long.compare(this.sequenceId, other.sequenceId);
        }
    }
}
