package com.aureum.engine.meshing;

import com.aureum.AureumMod;
import com.aureum.config.EngineConfig;
import com.aureum.core.memory.OffHeapArenaManager;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.engine.backend.RenderPassType;
import com.aureum.engine.culling.SectionVisibility;
import com.aureum.engine.lighting.LightingEngineBridge;
import com.aureum.engine.lighting.LightingEngineRegistry;
import com.aureum.engine.lighting.MeshLightContext;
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
        scratch.needsMainThreadRetry = false;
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
        boolean useSmoothFluid = useSmoothAo && cfg.enableSmoothFluidLighting;
        boolean ctmEnabled = cfg.enableCtm;
        EngineConfig.BetterGrassMode betterGrassMode = cfg.betterGrassMode;
        boolean betterSnowEnabled = cfg.enableBetterSnow;
        BlockPos.MutableBlockPos worldPos = scratch.worldPos;
        int baseX = slice.getChunkX() << 4;
        int baseY = slice.getSectionY() << 4;
        int baseZ = slice.getChunkZ() << 4;
        LightingEngineBridge lighting = LightingEngineRegistry.active();

        try (MeshLightContext lightCtx = lighting.beginMeshScope(slice.getSourceWorld(), baseX, baseY, baseZ)) {
            encoder.setLightContext(lightCtx);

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
                                scratch.needsMainThreadRetry |= handleBlockFailure(block, "getActualState", e);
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
                            meshLiquidBlock(
                                    slice, opaqueFull18, state, block, blockColors, worldPos, lx, ly, lz,
                                    layerMask, useSmoothFluid, encoder, scratch
                            );
                            continue;
                        }

                        long rand = MathHelper.getPositionRandom(worldPos);
                        boolean useNeighborLight = state.useNeighborBrightness();
                        int blockEmitLight;
                        boolean aoPermitted;
                        float ox;
                        float oy;
                        float oz;
                        int sideMask;

                        if (preCaptured != null) {
                            blockEmitLight = preCaptured.blockEmitLight();
                            aoPermitted = useSmoothAo && preCaptured.ambientOcclusion()
                                    && lighting.ambientOcclusionEmission(blockEmitLight / 17) == 0;
                            ox = preCaptured.offsetX();
                            oy = preCaptured.offsetY();
                            oz = preCaptured.offsetZ();
                            sideMask = preCaptured.visibleFaceMask();
                            emitPreCapturedBlock(
                                    slice, opaqueFull18, dispatcher, blockColors, preCaptured, worldPos,
                                    baseX, baseY, baseZ, lx, ly, lz, ox, oy, oz, rand,
                                    sideMask, isOpaque, useNeighborLight, blockEmitLight,
                                    aoPermitted, ctmEnabled, betterGrassMode, encoder, scratch
                            );
                        } else {
                            Vec3d offset;
                            int rawEmit;
                            try {
                                rawEmit = Math.max(0, Math.min(15, state.getLightValue(slice, worldPos)));
                                blockEmitLight = rawEmit * 17;
                                offset = state.getOffset(slice, worldPos);
                            } catch (RuntimeException | LinkageError e) {
                                scratch.needsMainThreadRetry |= handleBlockFailure(block, "lightOrOffset", e);
                                rawEmit = 0;
                                blockEmitLight = 0;
                                offset = Vec3d.ZERO;
                            }
                            aoPermitted = useSmoothAo && lighting.ambientOcclusionEmission(rawEmit) == 0;
                            ox = offset != null ? (float) offset.x : 0.0f;
                            oy = offset != null ? (float) offset.y : 0.0f;
                            oz = offset != null ? (float) offset.z : 0.0f;

                            sideMask = 0;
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
                                    scratch.needsMainThreadRetry |= handleBlockFailure(block, "shouldSideBeRendered", e);
                                    sideMask |= (1 << fi);
                                }
                            }

                            emitStandardBlock(
                                    slice, opaqueFull18, dispatcher, blockColors, state, block, worldPos,
                                    baseX, baseY, baseZ, lx, ly, lz, ox, oy, oz, rand,
                                    layerMask, sideMask, isOpaque, useNeighborLight, blockEmitLight,
                                    aoPermitted, ctmEnabled, betterGrassMode, encoder, scratch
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
            return new BuildResult(mesh, scratch.needsMainThreadRetry);
        } finally {
            encoder.setLightContext(MeshLightContext.NO_OP);
        }
    }

    private void meshLiquidBlock(
            WorldSlice slice,
            boolean[] opaqueFull18,
            IBlockState state,
            Block block,
            BlockColors blockColors,
            BlockPos worldPos,
            int lx, int ly, int lz,
            int layerMask,
            boolean smoothLighting,
            QuadEncoder encoder,
            WorkerScratch scratch
    ) {
        int fluidTint = safeColorMultiplier(blockColors, state, slice, worldPos, 0, scratch);
        for (int li = 0; li < LAYERS.length; li++) {
            if ((layerMask & (1 << li)) != 0) {
                RenderPassType pass = QuadEncoder.toPassType(LAYERS[li]);
                try {
                    FluidMesher.meshLiquid(
                            slice, opaqueFull18, state, worldPos, lx, ly, lz,
                            pass, fluidTint, smoothLighting, encoder
                    );
                } catch (RuntimeException | LinkageError e) {
                    scratch.needsMainThreadRetry |= handleBlockFailure(block, "meshLiquid", e);
                }
            }
        }
    }

    private void emitStandardBlock(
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
        IBakedModel model = slice.getPrewarmedModel(state);
        if (model == null) {
            model = dispatcher.getModelForState(state);
        }
        if (model == null) {
            return;
        }
        boolean aoEnabled = useSmoothAo && model.isAmbientOcclusion(state);
        boolean isChiselCtmModel = isExternalCtmModel(model);
        int selfBl = Math.max(blockEmitLight, slice.getResolvedBlockLight(lx, ly, lz) * 17);
        int selfSl = slice.getResolvedSkyLight(lx, ly, lz) * 17;
        int cachedTint0 = -1;
        int cachedBgTint0 = -1;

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
                    scratch.needsMainThreadRetry |= handleBlockFailure(block, "getExtendedState", e);
                }

                for (int fi = 0; fi < FACINGS.length; fi++) {
                    if ((sideMask & (1 << fi)) == 0) {
                        continue;
                    }
                    EnumFacing face = FACINGS[fi];
                    List<BakedQuad> quads = model.getQuads(layerState, face, rand);
                    if (quads == null || quads.isEmpty()) {
                        continue;
                    }
                    IBlockState bgOverride = (!isChiselCtmModel && betterGrassMode != EngineConfig.BetterGrassMode.OFF)
                            ? BetterGrassSnowEvaluator.resolveBetterGrassOverride(slice, layerState, lx, ly, lz, face, betterGrassMode)
                            : null;
                    TextureAtlasSprite bgSprite = null;
                    boolean bgUseGrassTint = false;
                    if (bgOverride != null) {
                        BakedQuad topQuad = findFirstNonNullTopQuad(slice, dispatcher, bgOverride, rand);
                        if (topQuad != null) {
                            bgSprite = topQuad.getSprite();
                            bgUseGrassTint = topQuad.hasTintIndex();
                        }
                    }
                    for (int qi = 0, qn = quads.size(); qi < qn; qi++) {
                        BakedQuad quad = quads.get(qi);
                        if (quad == null) {
                            continue;
                        }
                        TextureAtlasSprite overrideSprite = bgSprite;
                        int tint;
                        if (bgSprite != null) {
                            if (bgUseGrassTint) {
                                if (cachedBgTint0 < 0) {
                                    cachedBgTint0 = safeColorMultiplier(blockColors, bgOverride, slice, worldPos, 0, scratch);
                                }
                                tint = cachedBgTint0;
                            } else {
                                tint = 0xFFFFFF;
                            }
                        } else {
                            if (quad.hasTintIndex()) {
                                int ti = quad.getTintIndex();
                                if (ti == 0) {
                                    if (cachedTint0 < 0) {
                                        cachedTint0 = safeColorMultiplier(blockColors, layerState, slice, worldPos, 0, scratch);
                                    }
                                    tint = cachedTint0;
                                } else {
                                    tint = safeColorMultiplier(blockColors, layerState, slice, worldPos, ti, scratch);
                                }
                            } else {
                                tint = 0xFFFFFF;
                            }
                            if (ctmEnabled && !isChiselCtmModel) {
                                overrideSprite = CtmEvaluator.evaluate(
                                        slice, layerState,
                                        lx, ly, lz,
                                        baseX + lx, baseY + ly, baseZ + lz,
                                        face, quad.getSprite()
                                );
                            }
                        }
                        emitQuad(
                                slice, opaqueFull18, pass, face, quad,
                                lx, ly, lz, ox, oy, oz,
                                tint, selfBl, selfSl, blockEmitLight, isOpaque, useNeighborLight,
                                aoEnabled, overrideSprite, encoder, scratch
                        );
                        if (bgSprite != null) {
                            break;
                        }
                    }
                }

                List<BakedQuad> generalQuads = model.getQuads(layerState, null, rand);
                if (generalQuads != null && !generalQuads.isEmpty()) {
                    for (int qi = 0, qn = generalQuads.size(); qi < qn; qi++) {
                        BakedQuad quad = generalQuads.get(qi);
                        if (quad == null) {
                            continue;
                        }
                        int tint;
                        if (quad.hasTintIndex()) {
                            int ti = quad.getTintIndex();
                            if (ti == 0) {
                                if (cachedTint0 < 0) {
                                    cachedTint0 = safeColorMultiplier(blockColors, layerState, slice, worldPos, 0, scratch);
                                }
                                tint = cachedTint0;
                            } else {
                                tint = safeColorMultiplier(blockColors, layerState, slice, worldPos, ti, scratch);
                            }
                        } else {
                            tint = 0xFFFFFF;
                        }
                        EnumFacing quadFace = quad.getFace();
                        TextureAtlasSprite overrideSprite = (ctmEnabled && !isChiselCtmModel && quadFace != null)
                                ? CtmEvaluator.evaluate(
                                        slice, layerState,
                                        lx, ly, lz,
                                        baseX + lx, baseY + ly, baseZ + lz,
                                        quadFace, quad.getSprite()
                                )
                                : null;
                        emitQuad(
                                slice, opaqueFull18, pass, null, quad,
                                lx, ly, lz, ox, oy, oz,
                                tint, selfBl, selfSl, blockEmitLight, isOpaque, useNeighborLight,
                                aoEnabled, overrideSprite, encoder, scratch
                        );
                    }
                }
            } catch (RuntimeException | LinkageError e) {
                scratch.needsMainThreadRetry |= handleBlockFailure(block, "getQuads", e);
            } finally {
                ForgeHooksClient.setRenderLayer(null);
            }
        }
    }

    private void emitPreCapturedBlock(
            WorldSlice slice,
            boolean[] opaqueFull18,
            BlockRendererDispatcher dispatcher,
            BlockColors blockColors,
            WorldSlice.PreCapturedBlock pre,
            BlockPos worldPos,
            int baseX, int baseY, int baseZ,
            int lx, int ly, int lz,
            float ox, float oy, float oz,
            long rand,
            int sideMask,
            boolean isOpaque,
            boolean useNeighborLight,
            int blockEmitLight,
            boolean aoEnabled,
            boolean ctmEnabled,
            EngineConfig.BetterGrassMode betterGrassMode,
            QuadEncoder encoder,
            WorkerScratch scratch
    ) {
        int layerMask = pre.layerMask();
        IBlockState state = pre.actualState();
        boolean isExternalCtm = pre.externalCtm();
        int selfBl = Math.max(blockEmitLight, slice.getResolvedBlockLight(lx, ly, lz) * 17);
        int selfSl = slice.getResolvedSkyLight(lx, ly, lz) * 17;
        int cachedBgTint0 = -1;

        for (int li = 0; li < LAYERS.length; li++) {
            if ((layerMask & (1 << li)) == 0) {
                continue;
            }
            RenderPassType pass = QuadEncoder.toPassType(LAYERS[li]);

            List<BakedQuad>[] layerFaces = pre.faceQuadsByLayer()[li];
            if (layerFaces != null) {
                for (int fi = 0; fi < FACINGS.length; fi++) {
                    if ((sideMask & (1 << fi)) == 0) {
                        continue;
                    }
                    List<BakedQuad> quads = layerFaces[fi];
                    if (quads == null || quads.isEmpty()) {
                        continue;
                    }
                    EnumFacing face = FACINGS[fi];
                    IBlockState bgOverride = (!isExternalCtm && betterGrassMode != EngineConfig.BetterGrassMode.OFF)
                            ? BetterGrassSnowEvaluator.resolveBetterGrassOverride(slice, state, lx, ly, lz, face, betterGrassMode)
                            : null;
                    TextureAtlasSprite bgSprite = null;
                    boolean bgUseGrassTint = false;
                    if (bgOverride != null && dispatcher != null) {
                        BakedQuad topQuad = findFirstNonNullTopQuad(slice, dispatcher, bgOverride, rand);
                        if (topQuad != null) {
                            bgSprite = topQuad.getSprite();
                            bgUseGrassTint = topQuad.hasTintIndex();
                        }
                    }
                    for (int qi = 0, qn = quads.size(); qi < qn; qi++) {
                        BakedQuad quad = quads.get(qi);
                        if (quad == null) {
                            continue;
                        }
                        TextureAtlasSprite overrideSprite = bgSprite;
                        int qTint;
                        if (bgSprite != null) {
                            if (bgUseGrassTint) {
                                if (cachedBgTint0 < 0) {
                                    cachedBgTint0 = safeColorMultiplier(blockColors, bgOverride, slice, worldPos, 0, scratch);
                                }
                                qTint = cachedBgTint0;
                            } else {
                                qTint = 0xFFFFFF;
                            }
                        } else {
                            qTint = quad.hasTintIndex() ? pre.resolveTint(li, quad.getTintIndex()) : 0xFFFFFF;
                            if (ctmEnabled && !isExternalCtm) {
                                overrideSprite = CtmEvaluator.evaluate(
                                        slice, state,
                                        lx, ly, lz,
                                        baseX + lx, baseY + ly, baseZ + lz,
                                        face, quad.getSprite()
                                );
                            }
                        }
                        emitQuad(
                                slice, opaqueFull18, pass, face, quad,
                                lx, ly, lz, ox, oy, oz,
                                qTint, selfBl, selfSl, blockEmitLight, isOpaque, useNeighborLight,
                                aoEnabled, overrideSprite, encoder, scratch
                        );
                        if (bgSprite != null) {
                            break;
                        }
                    }
                }
            }

            List<BakedQuad> generalQuads = pre.generalQuadsByLayer()[li];
            if (generalQuads != null && !generalQuads.isEmpty()) {
                for (int qi = 0, qn = generalQuads.size(); qi < qn; qi++) {
                    BakedQuad quad = generalQuads.get(qi);
                    if (quad == null) {
                        continue;
                    }
                    int qTint = quad.hasTintIndex() ? pre.resolveTint(li, quad.getTintIndex()) : 0xFFFFFF;
                    EnumFacing quadFace = quad.getFace();
                    TextureAtlasSprite overrideSprite = (ctmEnabled && !isExternalCtm && quadFace != null)
                            ? CtmEvaluator.evaluate(
                                    slice, state,
                                    lx, ly, lz,
                                    baseX + lx, baseY + ly, baseZ + lz,
                                    quadFace, quad.getSprite()
                            )
                            : null;
                    emitQuad(
                            slice, opaqueFull18, pass, null, quad,
                            lx, ly, lz, ox, oy, oz,
                            qTint, selfBl, selfSl, blockEmitLight, isOpaque, useNeighborLight,
                            aoEnabled, overrideSprite, encoder, scratch
                    );
                }
            }
        }
    }

    private static BakedQuad findFirstNonNullTopQuad(WorldSlice slice, BlockRendererDispatcher dispatcher, IBlockState state, long rand) {
        IBakedModel bgModel = slice.getPrewarmedModel(state);
        if (bgModel == null) {
            bgModel = dispatcher.getModelForState(state);
        }
        if (bgModel == null) {
            return null;
        }
        List<BakedQuad> topQuads = bgModel.getQuads(state, EnumFacing.UP, rand);
        if (topQuads == null || topQuads.isEmpty()) {
            return null;
        }
        for (int i = 0, n = topQuads.size(); i < n; i++) {
            BakedQuad q = topQuads.get(i);
            if (q != null) {
                return q;
            }
        }
        return null;
    }

    private static void emitQuad(
            WorldSlice slice,
            boolean[] opaqueFull18,
            RenderPassType pass,
            EnumFacing cullFace,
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
        EnumFacing lightingFace = cullFace != null ? cullFace : quad.getFace();
        float shade = (quad.shouldApplyDiffuseLighting() && lightingFace != null)
                ? SmoothLightingEngine.faceShade(lightingFace)
                : 1.0f;

        int outerBl = selfBl;
        int outerSl = selfSl;
        boolean outerOpaque = false;
        if (lightingFace != null) {
            int nx = lx + lightingFace.getXOffset();
            int ny = ly + lightingFace.getYOffset();
            int nz = lz + lightingFace.getZOffset();
            outerOpaque = WorldSlice.inBounds(nx, ny, nz) && opaqueFull18[WorldSlice.index(nx, ny, nz)];
            outerBl = Math.max(blockEmitLight, slice.getResolvedBlockLight(nx, ny, nz) * 17);
            outerSl = slice.getResolvedSkyLight(nx, ny, nz) * 17;
        }

        int flatBl;
        int flatSl;
        if (lightingFace == null) {
            flatBl = selfBl;
            flatSl = selfSl;
        } else if (isOpaque) {
            flatBl = outerBl;
            flatSl = outerSl;
        } else if (outerOpaque) {
            flatBl = selfBl;
            flatSl = selfSl;
        } else if (cullFace != null || useNeighborLight) {
            flatBl = Math.max(selfBl, outerBl);
            flatSl = Math.max(selfSl, outerSl);
        } else {
            flatBl = selfBl;
            flatSl = selfSl;
        }

        float[] vAo = null;
        int[] vBl = null;
        int[] vSl = null;
        if (aoEnabled && quad.shouldApplyDiffuseLighting() && lightingFace != null) {
            SmoothLightingEngine.computeQuadSmoothLighting(
                    slice, opaqueFull18,
                    lx, ly, lz, lightingFace, quad,
                    isOpaque,
                    selfBl, selfSl,
                    outerBl, outerSl,
                    blockEmitLight,
                    scratch.aoScratch, scratch.blScratch, scratch.slScratch
            );
            vAo = scratch.aoScratch;
            vBl = scratch.blScratch;
            vSl = scratch.slScratch;
        }
        encoder.encodeQuad(pass, cullFace, quad, lx, ly, lz, ox, oy, oz, tint, flatBl, flatSl, shade, vAo, vBl, vSl, overrideSprite);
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
        IBakedModel snowModel = slice.getPrewarmedModel(snowState);
        if (snowModel == null) {
            snowModel = dispatcher.getModelForState(snowState);
        }
        if (snowModel == null) {
            return;
        }
        int snowBl = Math.max(blockEmitLight, slice.getResolvedBlockLight(lx, ly, lz) * 17);
        int snowSl = slice.getResolvedSkyLight(lx, ly, lz) * 17;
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
                if (sq == null || sq.isEmpty()) {
                    continue;
                }
                for (int qi = 0, qn = sq.size(); qi < qn; qi++) {
                    BakedQuad q = sq.get(qi);
                    if (q == null) {
                        continue;
                    }
                    emitQuad(
                            slice, opaqueFull18, RenderPassType.SOLID, f, q,
                            lx, ly, lz, 0f, 0f, 0f,
                            0xFFFFFF, snowBl, snowSl, blockEmitLight, false, true,
                            useSmoothAo, null, encoder, scratch
                    );
                }
            }
            List<BakedQuad> sGen = snowModel.getQuads(snowState, null, rand);
            if (sGen != null && !sGen.isEmpty()) {
                for (int qi = 0, qn = sGen.size(); qi < qn; qi++) {
                    BakedQuad q = sGen.get(qi);
                    if (q == null) {
                        continue;
                    }
                    emitQuad(
                            slice, opaqueFull18, RenderPassType.SOLID, null, q,
                            lx, ly, lz, 0f, 0f, 0f,
                            0xFFFFFF, snowBl, snowSl, blockEmitLight, false, true,
                            useSmoothAo, null, encoder, scratch
                    );
                }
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

    static boolean isExternalCtmModel(IBakedModel model) {
        return model != null && EXTERNAL_CTM_CACHE.get(model.getClass());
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

    int safeColorMultiplier(
            BlockColors blockColors,
            IBlockState state,
            WorldSlice slice,
            BlockPos pos,
            int tintIndex,
            WorkerScratch scratch
    ) {
        if (tintIndex == 0) {
            int lx = pos.getX() - (slice.getChunkX() << 4);
            int lz = pos.getZ() - (slice.getChunkZ() << 4);
            if (lx >= -1 && lx <= 16 && lz >= -1 && lz <= 16) {
                int customRgb = CustomColormapManager.getInstance().resolveBlockColor(
                        state, slice.getBiomeRaw(WorldSlice.biomeIndex(lx, lz)),
                        pos.getX(), pos.getY(), pos.getZ()
                );
                if (customRgb >= 0) {
                    return customRgb;
                }
            }
        }
        if (blockColors == null) {
            return 0xFFFFFF;
        }
        try {
            int color = blockColors.colorMultiplier(state, slice, pos, tintIndex);
            return color == -1 ? 0xFFFFFF : (color & 0xFFFFFF);
        } catch (RuntimeException | LinkageError e) {
            boolean retry = handleBlockFailure(state.getBlock(), "colorMultiplier", e);
            if (scratch != null) {
                scratch.needsMainThreadRetry |= retry;
            }
            return 0xFFFFFF;
        }
    }

    private void warnOnce(Block block, String stage, Throwable e) {
        if (warnedBlocks.add(block)) {
            AureumMod.LOGGER.warn("Meshing {} failed for block {}: {}", stage, block.getRegistryName(), e.toString());
        }
    }

    static final class WorkerScratch {
        final QuadEncoder encoder = new QuadEncoder();
        final boolean[] opaque = new boolean[4096];
        final boolean[] opaqueFull18 = new boolean[WorldSlice.VOLUME];
        final int[] visQueue = new int[4096];
        final boolean[] visVisited = new boolean[4096];
        final float[] aoScratch = new float[4];
        final int[] blScratch = new int[4];
        final int[] slScratch = new int[4];
        final BlockPos.MutableBlockPos worldPos = new BlockPos.MutableBlockPos();
        boolean needsMainThreadRetry;
    }
}
