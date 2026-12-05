package com.aureum.engine.meshing;

import com.aureum.AureumMod;
import com.aureum.config.EngineConfig;
import com.aureum.core.memory.OffHeapArenaManager;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.engine.backend.RenderPassType;
import com.aureum.engine.culling.SectionVisibility;
import com.aureum.engine.pipeline.CompatibilityFallback;
import com.aureum.features.colormaps.CustomColormapManager;
import com.aureum.features.ctm.BetterGrassSnowEvaluator;
import com.aureum.features.ctm.CtmEvaluator;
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
import net.minecraftforge.client.ForgeHooksClient;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class SectionMeshBuilder {
    private static final EnumFacing[] FACINGS = EnumFacing.values();
    private static final BlockRenderLayer[] LAYERS = BlockRenderLayer.values();

    private static final ClassValue<Boolean> EXTERNAL_CTM_CACHE = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            String name = type.getName();
            return name.startsWith("team.chisel.ctm.") || name.contains(".ctm.");
        }
    };

    private final OffHeapArenaManager arenaManager;
    private final CompatibilityFallback fallback;
    private final ThreadLocal<WorkerScratch> workerScratch = ThreadLocal.withInitial(WorkerScratch::new);
    private final Set<Block> warnedBlocks = ConcurrentHashMap.newKeySet();

    public record BuildResult(ChunkRenderBackend.SectionMeshData mesh, boolean needsMainThreadRetry) {
    }

    public SectionMeshBuilder(OffHeapArenaManager arenaManager, CompatibilityFallback fallback) {
        this.arenaManager = arenaManager;
        this.fallback = fallback;
    }

    public void clearWarnings() {
        warnedBlocks.clear();
    }

    public BuildResult build(WorldSlice slice, int version) {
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
        EngineConfig cfg = AureumMod.getConfig();
        boolean ctmEnabled = cfg.enableCtm;
        EngineConfig.BetterGrassMode betterGrassMode = cfg.betterGrassMode;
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

                    if (opaqueFull18[sliceIdx]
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
                            needsMainThreadRetry |= handleBlockFailure(block, "getActualState", e);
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
                        needsMainThreadRetry |= meshLiquidBlock(
                                slice, state, block, blockColors, worldPos, lx, ly, lz, layerMask, encoder
                        );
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
                        needsMainThreadRetry |= handleBlockFailure(block, "lightOrOffset", e);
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
                            needsMainThreadRetry |= handleBlockFailure(block, "shouldSideBeRendered", e);
                            sideMask |= (1 << fi);
                        }
                    }

                    if (preCaptured != null) {
                        emitPreCapturedBlock(
                                slice, opaqueFull18, preCaptured,
                                lx, ly, lz, ox, oy, oz,
                                sideMask, isOpaque, useNeighborLight, blockEmitLight,
                                useSmoothAo && preCaptured.ambientOcclusion(),
                                encoder, scratch
                        );
                    } else {
                        needsMainThreadRetry |= emitStandardBlock(
                                slice, opaqueFull18, dispatcher, blockColors, state, block, worldPos,
                                baseX, baseY, baseZ, lx, ly, lz, ox, oy, oz, rand,
                                layerMask, sideMask, isOpaque, useNeighborLight, blockEmitLight,
                                useSmoothAo, ctmEnabled, betterGrassMode, encoder, scratch
                        );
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
        return new BuildResult(mesh, needsMainThreadRetry);
    }

    private boolean meshLiquidBlock(
            WorldSlice slice,
            IBlockState state,
            Block block,
            BlockColors blockColors,
            BlockPos worldPos,
            int lx, int ly, int lz,
            int layerMask,
            QuadEncoder encoder
    ) {
        boolean retry = false;
        int fluidTint = safeColorMultiplier(blockColors, state, slice, worldPos, 0);
        for (int li = 0; li < LAYERS.length; li++) {
            if ((layerMask & (1 << li)) != 0) {
                RenderPassType pass = QuadEncoder.toPassType(LAYERS[li]);
                try {
                    FluidMesher.meshLiquid(slice, state, worldPos, lx, ly, lz, pass, fluidTint, encoder);
                } catch (RuntimeException | LinkageError e) {
                    retry |= handleBlockFailure(block, "meshLiquid", e);
                }
            }
        }
        return retry;
    }

    private boolean emitStandardBlock(
            WorldSlice slice,
            boolean[] opaqueFull18,
            BlockRendererDispatcher dispatcher,
            BlockColors blockColors,
            IBlockState state,
            Block block,
            BlockPos worldPos,
            int baseX, int baseY, int baseZ,
            int lx, int ly, int lz,
            float ox, float oy, float oz,
            long rand,
            int layerMask,
            int sideMask,
            boolean isOpaque,
            boolean useNeighborLight,
            int blockEmitLight,
            boolean useSmoothAo,
            boolean ctmEnabled,
            EngineConfig.BetterGrassMode betterGrassMode,
            QuadEncoder encoder,
            WorkerScratch scratch
    ) {
        boolean retry = false;
        IBakedModel model = dispatcher.getModelForState(state);
        boolean aoEnabled = useSmoothAo && model.isAmbientOcclusion(state);
        boolean isChiselCtmModel = isExternalCtmModel(model);
        int selfBl = Math.max(blockEmitLight, slice.getBlockLight(lx, ly, lz) * 17);
        int selfSl = slice.getSkyLight(lx, ly, lz) * 17;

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
                    retry |= handleBlockFailure(block, "getExtendedState", e);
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
                    IBlockState bgOverride = (!isChiselCtmModel && betterGrassMode != EngineConfig.BetterGrassMode.OFF)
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
                        bl = Math.max(bl, selfBl);
                        sl = Math.max(sl, selfSl);
                    }
                    for (int qi = 0, qn = quads.size(); qi < qn; qi++) {
                        BakedQuad quad = quads.get(qi);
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
                        emitDirectionalQuad(
                                slice, opaqueFull18, pass, face, quad,
                                lx, ly, lz, nx, ny, nz, ox, oy, oz,
                                tint, bl, sl, aoEnabled, overrideSprite, encoder, scratch
                        );
                        if (bgSprite != null) {
                            break;
                        }
                    }
                }

                List<BakedQuad> generalQuads = model.getQuads(layerState, null, rand);
                if (!generalQuads.isEmpty()) {
                    for (int qi = 0, qn = generalQuads.size(); qi < qn; qi++) {
                        BakedQuad quad = generalQuads.get(qi);
                        int tint = quad.hasTintIndex()
                                ? safeColorMultiplier(blockColors, layerState, slice, worldPos, quad.getTintIndex())
                                : 0xFFFFFF;
                        EnumFacing quadFace = quad.getFace();
                        TextureAtlasSprite overrideSprite = (ctmEnabled && !isChiselCtmModel && quadFace != null)
                                ? CtmEvaluator.evaluate(
                                        slice, layerState,
                                        lx, ly, lz,
                                        baseX + lx, baseY + ly, baseZ + lz,
                                        quadFace, quad.getSprite()
                                )
                                : null;
                        emitGeneralQuad(
                                slice, opaqueFull18, pass, quad,
                                lx, ly, lz, ox, oy, oz,
                                tint, selfBl, selfSl, blockEmitLight, isOpaque, useNeighborLight,
                                aoEnabled, overrideSprite, encoder, scratch
                        );
                    }
                }
            } catch (RuntimeException | LinkageError e) {
                retry |= handleBlockFailure(block, "getQuads", e);
            } finally {
                ForgeHooksClient.setRenderLayer(null);
            }
        }
        return retry;
    }

    private static void emitPreCapturedBlock(
            WorldSlice slice,
            boolean[] opaqueFull18,
            WorldSlice.PreCapturedBlock pre,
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
                    int qTint = quad.hasTintIndex() ? pre.resolveTint(li, quad.getTintIndex()) : 0xFFFFFF;
                    emitDirectionalQuad(
                            slice, opaqueFull18, pass, face, quad,
                            lx, ly, lz, nx, ny, nz, ox, oy, oz,
                            qTint, bl, sl, aoEnabled, null, encoder, scratch
                    );
                }
            }

            List<BakedQuad> generalQuads = pre.generalQuadsByLayer()[li];
            if (generalQuads != null && !generalQuads.isEmpty()) {
                for (int qi = 0, qn = generalQuads.size(); qi < qn; qi++) {
                    BakedQuad quad = generalQuads.get(qi);
                    int qTint = quad.hasTintIndex() ? pre.resolveTint(li, quad.getTintIndex()) : 0xFFFFFF;
                    emitGeneralQuad(
                            slice, opaqueFull18, pass, quad,
                            lx, ly, lz, ox, oy, oz,
                            qTint, selfBl, selfSl, blockEmitLight, isOpaque, useNeighborLight,
                            aoEnabled, null, encoder, scratch
                    );
                }
            }
        }
    }

    private static void emitDirectionalQuad(
            WorldSlice slice,
            boolean[] opaqueFull18,
            RenderPassType pass,
            EnumFacing face,
            BakedQuad quad,
            int lx, int ly, int lz,
            int nx, int ny, int nz,
            float ox, float oy, float oz,
            int tint,
            int bl, int sl,
            boolean aoEnabled,
            TextureAtlasSprite overrideSprite,
            QuadEncoder encoder,
            WorkerScratch scratch
    ) {
        float shade = quad.shouldApplyDiffuseLighting() ? SmoothLightingEngine.faceShade(face) : 1.0f;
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
        encoder.encodeQuad(pass, face, quad, lx, ly, lz, ox, oy, oz, tint, bl, sl, shade, vAo, vBl, vSl, overrideSprite);
    }

    private static void emitGeneralQuad(
            WorldSlice slice,
            boolean[] opaqueFull18,
            RenderPassType pass,
            BakedQuad quad,
            int lx, int ly, int lz,
            float ox, float oy, float oz,
            int tint,
            int selfBl, int selfSl,
            int blockEmitLight,
            boolean isOpaque,
            boolean useNeighborLight,
            boolean aoEnabled,
            TextureAtlasSprite overrideSprite,
            QuadEncoder encoder,
            WorkerScratch scratch
    ) {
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
        encoder.encodeQuad(pass, null, quad, lx, ly, lz, ox, oy, oz, tint, qBl, qSl, shade, vAo, vBl, vSl, overrideSprite);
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
                for (int qi = 0, qn = sq.size(); qi < qn; qi++) {
                    emitDirectionalQuad(
                            slice, opaqueFull18, RenderPassType.SOLID, f, sq.get(qi),
                            lx, ly, lz, nx, ny, nz, 0f, 0f, 0f,
                            0xFFFFFF, snowBl, snowSl, useSmoothAo, null, encoder, scratch
                    );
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

    private boolean handleBlockFailure(Block block, String stage, Throwable e) {
        warnOnce(block, stage, e);
        boolean newlyMarked = fallback != null && fallback.markBlockRequiresMainThread(block);
        if (fallback != null) {
            fallback.recordFallbackBlock();
        }
        return newlyMarked;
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
            AureumMod.LOGGER.warn("Meshing {} failed for block {}: {}", stage, block.getRegistryName(), e.toString());
        }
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
}
