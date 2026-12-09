package com.aureum.engine.meshing;

import com.aureum.features.colormaps.CustomColormapManager;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BlockRendererDispatcher;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.color.BlockColors;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.client.ForgeHooksClient;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

final class PreCapturedBlockCapture {
    private static final EnumFacing[] FACINGS = EnumFacing.values();
    private static final BlockRenderLayer[] LAYERS = BlockRenderLayer.values();

    private PreCapturedBlockCapture() {
    }

    @SuppressWarnings("unchecked")
    @Nullable
    static WorldSlice.PreCapturedBlock captureOnClientThread(
            World world,
            BlockRendererDispatcher dispatcher,
            BlockColors blockColors,
            IBlockState rawState,
            BlockPos pos
    ) {
        try {
            IBlockState actualState = rawState.getActualState(world, pos);
            EnumBlockRenderType renderType = actualState.getRenderType();
            if (renderType != EnumBlockRenderType.MODEL) {
                return null;
            }
            Block block = actualState.getBlock();
            int layerMask = 0;
            for (int li = 0; li < LAYERS.length; li++) {
                if (block.canRenderInLayer(actualState, LAYERS[li])) {
                    layerMask |= (1 << li);
                }
            }
            if (layerMask == 0) {
                return null;
            }
            IBakedModel model = dispatcher.getModelForState(actualState);
            if (model == null) {
                return null;
            }
            boolean ao = model.isAmbientOcclusion(actualState);
            boolean externalCtm = SectionMeshBuilder.isExternalCtmModel(model);
            long rand = MathHelper.getPositionRandom(pos);
            int blockEmitLight = Math.max(0, Math.min(15, actualState.getLightValue(world, pos))) * 17;
            Vec3d offset = actualState.getOffset(world, pos);
            float ox = offset != null ? (float) offset.x : 0.0f;
            float oy = offset != null ? (float) offset.y : 0.0f;
            float oz = offset != null ? (float) offset.z : 0.0f;
            int visibleFaceMask = 0;
            for (int fi = 0; fi < FACINGS.length; fi++) {
                if (actualState.shouldSideBeRendered(world, pos, FACINGS[fi])) {
                    visibleFaceMask |= (1 << fi);
                }
            }

            List<BakedQuad>[][] faceQuads = new List[LAYERS.length][];
            List<BakedQuad>[] genQuads = new List[LAYERS.length];
            int[] tint0ByLayer = null;
            Int2IntOpenHashMap[] extraTints = null;
            Biome biome = world.getBiome(pos);

            for (int li = 0; li < LAYERS.length; li++) {
                if ((layerMask & (1 << li)) == 0) {
                    continue;
                }
                ForgeHooksClient.setRenderLayer(LAYERS[li]);
                try {
                    IBlockState extState = block.getExtendedState(actualState, world, pos);
                    List<BakedQuad>[] layerFaceQuads = new List[FACINGS.length];
                    faceQuads[li] = layerFaceQuads;
                    int t0 = -1;
                    Int2IntOpenHashMap layerExtraTints = null;
                    for (int fi = 0; fi < FACINGS.length; fi++) {
                        if ((visibleFaceMask & (1 << fi)) == 0) {
                            continue;
                        }
                        List<BakedQuad> copy = copyNonNullQuads(model.getQuads(extState, FACINGS[fi], rand));
                        if (copy != null) {
                            layerFaceQuads[fi] = copy;
                            for (int qi = 0, qn = copy.size(); qi < qn; qi++) {
                                BakedQuad quad = copy.get(qi);
                                if (!quad.hasTintIndex()) {
                                    continue;
                                }
                                int ti = quad.getTintIndex();
                                if (ti == 0) {
                                    if (t0 < 0) {
                                        t0 = resolveSingleTint(0, world, blockColors, extState, biome, pos);
                                    }
                                } else {
                                    if (layerExtraTints == null) {
                                        layerExtraTints = new Int2IntOpenHashMap(4);
                                    }
                                    if (!layerExtraTints.containsKey(ti)) {
                                        layerExtraTints.put(ti, resolveSingleTint(ti, world, blockColors, extState, biome, pos));
                                    }
                                }
                            }
                        }
                    }
                    List<BakedQuad> gqCopy = copyNonNullQuads(model.getQuads(extState, null, rand));
                    if (gqCopy != null) {
                        genQuads[li] = gqCopy;
                        for (int qi = 0, qn = gqCopy.size(); qi < qn; qi++) {
                            BakedQuad quad = gqCopy.get(qi);
                            if (!quad.hasTintIndex()) {
                                continue;
                            }
                            int ti = quad.getTintIndex();
                            if (ti == 0) {
                                if (t0 < 0) {
                                    t0 = resolveSingleTint(0, world, blockColors, extState, biome, pos);
                                }
                            } else {
                                if (layerExtraTints == null) {
                                    layerExtraTints = new Int2IntOpenHashMap(4);
                                }
                                if (!layerExtraTints.containsKey(ti)) {
                                    layerExtraTints.put(ti, resolveSingleTint(ti, world, blockColors, extState, biome, pos));
                                }
                            }
                        }
                    }
                    if (t0 >= 0) {
                        if (tint0ByLayer == null) {
                            tint0ByLayer = new int[LAYERS.length];
                            Arrays.fill(tint0ByLayer, -1);
                        }
                        tint0ByLayer[li] = t0;
                    }
                    if (layerExtraTints != null) {
                        if (extraTints == null) {
                            extraTints = new Int2IntOpenHashMap[LAYERS.length];
                        }
                        extraTints[li] = layerExtraTints;
                    }
                } finally {
                    ForgeHooksClient.setRenderLayer(null);
                }
            }
            return new WorldSlice.PreCapturedBlock(
                    actualState, ao, externalCtm, layerMask, visibleFaceMask,
                    blockEmitLight, ox, oy, oz,
                    faceQuads, genQuads, tint0ByLayer, extraTints
            );
        } catch (RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    @Nullable
    static List<BakedQuad> copyNonNullQuads(@Nullable List<BakedQuad> raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        int n = raw.size();
        if (n == 1) {
            BakedQuad single = raw.get(0);
            return single != null ? Collections.singletonList(single) : null;
        }
        ArrayList<BakedQuad> filtered = null;
        for (int i = 0; i < n; i++) {
            BakedQuad quad = raw.get(i);
            if (quad == null) {
                if (filtered == null) {
                    filtered = new ArrayList<>(n - 1);
                    for (int j = 0; j < i; j++) {
                        filtered.add(raw.get(j));
                    }
                }
            } else if (filtered != null) {
                filtered.add(quad);
            }
        }
        if (filtered == null) {
            return List.copyOf(raw);
        }
        return filtered.isEmpty() ? null : Collections.unmodifiableList(filtered);
    }

    static int resolveSingleTint(
            int tintIndex,
            World world,
            BlockColors blockColors,
            IBlockState extState,
            Biome biome,
            BlockPos pos
    ) {
        int custom = tintIndex == 0
                ? CustomColormapManager.getInstance()
                        .resolveBlockColor(extState, biome, pos.getX(), pos.getY(), pos.getZ())
                : -1;
        if (custom >= 0) {
            return custom & 0xFFFFFF;
        }
        if (blockColors != null) {
            int c = blockColors.colorMultiplier(extState, world, pos, tintIndex);
            return c == -1 ? 0xFFFFFF : (c & 0xFFFFFF);
        }
        return 0xFFFFFF;
    }
}
