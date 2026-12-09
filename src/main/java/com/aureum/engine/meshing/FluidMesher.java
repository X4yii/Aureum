package com.aureum.engine.meshing;

import com.aureum.AureumMod;
import com.aureum.engine.backend.RenderPassType;
import com.aureum.features.water.WaterClarityController;
import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.BlockFaceShape;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.fluids.BlockFluidBase;
import net.minecraftforge.fluids.BlockFluidFinite;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.IFluidBlock;

import java.util.concurrent.ConcurrentHashMap;

public final class FluidMesher {
    private static final float SURFACE_EPS = 0.001f;
    private static final float FLAT_EPS = 1e-4f;
    private static final EnumFacing[] HORIZONTAL = {
            EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.WEST, EnumFacing.EAST
    };
    private static final ConcurrentHashMap<Fluid, TextureAtlasSprite[]> FLUID_SPRITE_CACHE = new ConcurrentHashMap<>(32);
    private static final ThreadLocal<BlockPos.MutableBlockPos> SCRATCH_POS = ThreadLocal.withInitial(BlockPos.MutableBlockPos::new);
    private static final ThreadLocal<LightScratch> LIGHT_SCRATCH = ThreadLocal.withInitial(LightScratch::new);
    private static volatile TextureAtlasSprite[] cachedVanillaWater;
    private static volatile TextureAtlasSprite[] cachedVanillaLava;

    private static final class LightScratch {
        final float[] vx = new float[4];
        final float[] vy = new float[4];
        final float[] vz = new float[4];
        final float[] ao = new float[4];
        final int[] bl = new int[4];
        final int[] sl = new int[4];
        final int[] rgba = new int[4];
        final float[] revAo = new float[4];
        final int[] revBl = new int[4];
        final int[] revSl = new int[4];
        final int[] revRgba = new int[4];
    }

    private FluidMesher() {
    }

    public static void clearSpriteCache() {
        FLUID_SPRITE_CACHE.clear();
        cachedVanillaWater = null;
        cachedVanillaLava = null;
    }

    public static float computeLiquidSlopeAngle(WorldSlice slice, int lx, int ly, int lz, Material mat, IBlockState centerState) {
        int centerDepth = getVanillaRenderedDepth(centerState, mat);
        if (centerDepth < 0) {
            return -1000.0f;
        }
        double vx = 0.0;
        double vz = 0.0;
        for (int i = 0; i < HORIZONTAL.length; i++) {
            EnumFacing f = HORIZONTAL[i];
            int dx = f.getXOffset();
            int dz = f.getZOffset();
            int nx = lx + dx;
            int nz = lz + dz;
            IBlockState nState = slice.getBlockState(nx, ly, nz);
            int nDepth = getVanillaRenderedDepth(nState, mat);
            if (nDepth < 0) {
                if (nState != null && !nState.getMaterial().blocksMovement()) {
                    IBlockState belowState = slice.getBlockState(nx, ly - 1, nz);
                    int belowDepth = getVanillaRenderedDepth(belowState, mat);
                    if (belowDepth >= 0) {
                        int diff = belowDepth - (centerDepth - 8);
                        vx += dx * diff;
                        vz += dz * diff;
                    }
                }
            } else {
                int diff = nDepth - centerDepth;
                vx += dx * diff;
                vz += dz * diff;
            }
        }
        if (vx == 0.0 && vz == 0.0) {
            return -1000.0f;
        }
        return (float) net.minecraft.util.math.MathHelper.atan2(vz, vx) - ((float) Math.PI / 2.0f);
    }

    private static int getVanillaRenderedDepth(IBlockState state, Material mat) {
        if (state == null || state.getMaterial() != mat || !(state.getBlock() instanceof BlockLiquid)) {
            return -1;
        }
        int level = state.getValue(BlockLiquid.LEVEL);
        return level >= 8 ? 0 : level;
    }

    private static TextureAtlasSprite[] resolveVanillaFluidSprites(TextureMap atlas, boolean isLava) {
        TextureAtlasSprite[] cached = isLava ? cachedVanillaLava : cachedVanillaWater;
        if (cached != null) {
            return cached;
        }
        TextureAtlasSprite[] loaded = new TextureAtlasSprite[]{
                atlas.getAtlasSprite(isLava ? "minecraft:blocks/lava_still" : "minecraft:blocks/water_still"),
                atlas.getAtlasSprite(isLava ? "minecraft:blocks/lava_flow" : "minecraft:blocks/water_flow"),
                isLava ? null : atlas.getAtlasSprite("minecraft:blocks/water_overlay")
        };
        if (isLava) {
            cachedVanillaLava = loaded;
        } else {
            cachedVanillaWater = loaded;
        }
        return loaded;
    }

    private static TextureAtlasSprite[] resolveModFluidSprites(TextureMap atlas, Fluid fluid, boolean isLava) {
        return FLUID_SPRITE_CACHE.computeIfAbsent(fluid, f -> {
            ResourceLocation stillLoc = f.getStill();
            ResourceLocation flowLoc = f.getFlowing();
            ResourceLocation overlayLoc = f.getOverlay();
            TextureAtlasSprite still = stillLoc != null
                    ? atlas.getAtlasSprite(stillLoc.toString())
                    : atlas.getAtlasSprite(isLava ? "minecraft:blocks/lava_still" : "minecraft:blocks/water_still");
            TextureAtlasSprite flow = flowLoc != null
                    ? atlas.getAtlasSprite(flowLoc.toString())
                    : still;
            TextureAtlasSprite overlay = overlayLoc != null
                    ? atlas.getAtlasSprite(overlayLoc.toString())
                    : null;
            return new TextureAtlasSprite[]{still, flow, overlay};
        });
    }

    public static void meshLiquid(
            WorldSlice slice,
            boolean[] opaque18,
            IBlockState state,
            BlockPos worldPos,
            int lx, int ly, int lz,
            RenderPassType pass,
            int tintRgb,
            boolean smoothLighting,
            QuadEncoder encoder
    ) {
        Material mat = state.getMaterial();
        Block block = state.getBlock();
        boolean isLava = (mat == Material.LAVA);
        boolean isVanillaLiquid = block instanceof BlockLiquid;
        boolean renderUp;
        boolean renderDown;
        int sideMask = 0;
        if (isVanillaLiquid) {
            renderUp = slice.getBlockState(lx, ly + 1, lz).getMaterial() != mat;
            IBlockState downState = slice.getBlockState(lx, ly - 1, lz);
            if (downState.getMaterial() == mat) {
                renderDown = false;
            } else if (opaque18 != null && WorldSlice.inBounds(lx, ly - 1, lz) && opaque18[WorldSlice.index(lx, ly - 1, lz)]) {
                renderDown = false;
            } else {
                renderDown = state.shouldSideBeRendered(slice, worldPos, EnumFacing.DOWN);
            }
            for (int i = 0; i < HORIZONTAL.length; i++) {
                EnumFacing f = HORIZONTAL[i];
                int nx = lx + f.getXOffset();
                int nz = lz + f.getZOffset();
                IBlockState ns = slice.getBlockState(nx, ly, nz);
                if (ns.getMaterial() == mat) {
                    continue;
                }
                if (opaque18 != null && WorldSlice.inBounds(nx, ly, nz) && opaque18[WorldSlice.index(nx, ly, nz)]) {
                    continue;
                }
                if (state.shouldSideBeRendered(slice, worldPos, f)) {
                    sideMask |= (1 << i);
                }
            }
        } else {
            renderUp = state.shouldSideBeRendered(slice, worldPos, EnumFacing.UP);
            renderDown = state.shouldSideBeRendered(slice, worldPos, EnumFacing.DOWN);
            for (int i = 0; i < HORIZONTAL.length; i++) {
                if (state.shouldSideBeRendered(slice, worldPos, HORIZONTAL[i])) {
                    sideMask |= (1 << i);
                }
            }
        }
        if (!renderUp && !renderDown && sideMask == 0) {
            return;
        }

        boolean isGaseous = (block instanceof IFluidBlock fb && fb.getFluid() != null && fb.getFluid().getDensity() < 0);

        TextureMap atlas = Minecraft.getMinecraft().getTextureMapBlocks();
        TextureAtlasSprite stillSprite;
        TextureAtlasSprite flowSprite;
        TextureAtlasSprite overlaySprite;
        int emitLuminosity = isLava ? 15 : 0;
        int effectiveTint = tintRgb;
        int fluidAlpha = 0xFF;

        if (block instanceof IFluidBlock fluidBlock && fluidBlock.getFluid() != null) {
            Fluid fluid = fluidBlock.getFluid();
            TextureAtlasSprite[] sprites = resolveModFluidSprites(atlas, fluid, isLava);
            stillSprite = sprites[0];
            flowSprite = sprites[1];
            overlaySprite = sprites[2];
            emitLuminosity = Math.max(emitLuminosity, Math.min(15, fluid.getLuminosity()));
            int rawFluidColor = fluid.getColor();
            int rawAlpha = (rawFluidColor >>> 24) & 0xFF;
            if (rawAlpha > 0) {
                fluidAlpha = rawAlpha;
            }
            if (effectiveTint == 0xFFFFFF) {
                int fluidRgb = rawFluidColor & 0xFFFFFF;
                if (fluidRgb != 0 && fluidRgb != 0xFFFFFF) {
                    effectiveTint = fluidRgb;
                }
            }
        } else {
            TextureAtlasSprite[] vanilla = resolveVanillaFluidSprites(atlas, isLava);
            stillSprite = vanilla[0];
            flowSprite = vanilla[1];
            overlaySprite = vanilla[2];
            if (mat == Material.WATER) {
                fluidAlpha = WaterClarityController.resolveWaterSurfaceAlpha(
                        fluidAlpha, true, WaterClarityController.isEffectiveEnabled(AureumMod.getConfig()));
            }
        }
        encoder.recordSprite(stillSprite);
        encoder.recordSprite(flowSprite);
        if (overlaySprite != null) {
            encoder.recordSprite(overlaySprite);
        }

        float h00 = getFluidHeight(slice, lx, ly, lz, mat, block, isGaseous);
        float h01 = getFluidHeight(slice, lx, ly, lz + 1, mat, block, isGaseous);
        float h11 = getFluidHeight(slice, lx + 1, ly, lz + 1, mat, block, isGaseous);
        float h10 = getFluidHeight(slice, lx + 1, ly, lz, mat, block, isGaseous);
        boolean flatSurface = Math.abs(h00 - h01) < FLAT_EPS
                && Math.abs(h00 - h11) < FLAT_EPS
                && Math.abs(h00 - h10) < FLAT_EPS;

        int emitBl = emitLuminosity * 17;
        int bl = Math.max(emitBl, slice.getResolvedBlockLight(lx, ly, lz) * 17);
        int sl = slice.getResolvedSkyLight(lx, ly, lz) * 17;
        boolean doubleSided = pass == RenderPassType.TRANSLUCENT;
        BlockPos.MutableBlockPos mpos = SCRATCH_POS.get();
        LightScratch ls = smoothLighting ? LIGHT_SCRATCH.get() : null;

        float flowAngle = -1000.0f;
        if ((renderUp && !isGaseous) || (renderDown && isGaseous)) {
            if (isVanillaLiquid) {
                flowAngle = computeLiquidSlopeAngle(slice, lx, ly, lz, mat, state);
            } else if (block instanceof BlockFluidBase fluidBase) {
                net.minecraft.util.math.Vec3d flow = fluidBase.getFlowVector(slice, worldPos);
                if (flow.x != 0.0 || flow.z != 0.0) {
                    flowAngle = (float) Math.atan2(flow.z, flow.x) - ((float) Math.PI / 2.0f);
                }
            }
        }

        if (renderUp) {
            float y00 = isGaseous ? 1.0f : (h00 - SURFACE_EPS);
            float y01 = isGaseous ? 1.0f : (h01 - SURFACE_EPS);
            float y11 = isGaseous ? 1.0f : (h11 - SURFACE_EPS);
            float y10 = isGaseous ? 1.0f : (h10 - SURFACE_EPS);

            TextureAtlasSprite topSprite = (!isGaseous && flowAngle >= -900.0f) ? flowSprite : stillSprite;
            float u0, v0, u1, v1, u2, v2, u3, v3;
            if (isGaseous || flowAngle < -900.0f) {
                u0 = topSprite.getMinU();
                v0 = topSprite.getMinV();
                u1 = u0;
                v1 = topSprite.getMaxV();
                u2 = topSprite.getMaxU();
                v2 = v1;
                u3 = u2;
                v3 = v0;
            } else {
                float sin = (float) Math.sin(flowAngle) * 0.25f;
                float cos = (float) Math.cos(flowAngle) * 0.25f;
                u0 = topSprite.getInterpolatedU(8.0f + (-cos - sin) * 16.0f);
                v0 = topSprite.getInterpolatedV(8.0f + (-cos + sin) * 16.0f);
                u1 = topSprite.getInterpolatedU(8.0f + (-cos + sin) * 16.0f);
                v1 = topSprite.getInterpolatedV(8.0f + (cos + sin) * 16.0f);
                u2 = topSprite.getInterpolatedU(8.0f + (cos + sin) * 16.0f);
                v2 = topSprite.getInterpolatedV(8.0f + (cos - sin) * 16.0f);
                u3 = topSprite.getInterpolatedU(8.0f + (cos - sin) * 16.0f);
                v3 = topSprite.getInterpolatedV(8.0f + (-cos - sin) * 16.0f);
            }
            int nfUp = VertexFormat20B.packNormalAndFlags(0f, 1f, 0f, true);
            int aboveBl = slice.getResolvedBlockLight(lx, ly + 1, lz) * 17;
            int aboveSl = slice.getResolvedSkyLight(lx, ly + 1, lz) * 17;
            int topBl = Math.max(bl, aboveBl);
            int topSl = Math.max(sl, aboveSl);
            int topColor = packTintRgba(effectiveTint, fluidAlpha, 1.0f);
            FacingBucket topBucket = (doubleSided || (!isGaseous && !flatSurface)) ? FacingBucket.UNASSIGNED : FacingBucket.UP;
            boolean renderUnderside = doubleSided && !isGaseous && (!isVanillaLiquid
                    || ((BlockLiquid) block).shouldRenderSides(slice, mpos.setPos(worldPos.getX(), worldPos.getY() + 1, worldPos.getZ())));

            if (smoothLighting) {
                computeSmoothFluidFace(
                        slice, opaque18, lx, ly, lz, EnumFacing.UP,
                        0.0f, y00, 0.0f,
                        0.0f, y01, 1.0f,
                        1.0f, y11, 1.0f,
                        1.0f, y10, 0.0f,
                        bl, sl, Math.max(emitBl, aboveBl), aboveSl, emitBl,
                        effectiveTint, fluidAlpha, 1.0f, ls
                );
                encoder.emitRawQuad(pass, topBucket,
                        lx, ly + y00, lz, u0, v0,
                        lx, ly + y01, lz + 1, u1, v1,
                        lx + 1, ly + y11, lz + 1, u2, v2,
                        lx + 1, ly + y10, lz, u3, v3,
                        ls.rgba, ls.bl, ls.sl, ls.ao, nfUp, topSprite);
                if (renderUnderside) {
                    reorder(ls, 0, 3, 2, 1);
                    int nfDown = VertexFormat20B.packNormalAndFlags(0f, -1f, 0f, true);
                    encoder.emitRawQuad(pass, FacingBucket.UNASSIGNED,
                            lx, ly + y00, lz, u0, v0,
                            lx + 1, ly + y10, lz, u3, v3,
                            lx + 1, ly + y11, lz + 1, u2, v2,
                            lx, ly + y01, lz + 1, u1, v1,
                            ls.revRgba, ls.revBl, ls.revSl, ls.revAo, nfDown, topSprite);
                }
            } else {
                encoder.emitRawQuad(pass, topBucket,
                        lx, ly + y00, lz, u0, v0,
                        lx, ly + y01, lz + 1, u1, v1,
                        lx + 1, ly + y11, lz + 1, u2, v2,
                        lx + 1, ly + y10, lz, u3, v3,
                        topColor, topBl, topSl, nfUp, topSprite);
                if (renderUnderside) {
                    int nfDown = VertexFormat20B.packNormalAndFlags(0f, -1f, 0f, true);
                    encoder.emitRawQuad(pass, FacingBucket.UNASSIGNED,
                            lx, ly + y00, lz, u0, v0,
                            lx + 1, ly + y10, lz, u3, v3,
                            lx + 1, ly + y11, lz + 1, u2, v2,
                            lx, ly + y01, lz + 1, u1, v1,
                            topColor, topBl, topSl, nfDown, topSprite);
                }
            }
        }

        if (renderDown) {
            float y00 = isGaseous ? (1.0f - h00 + SURFACE_EPS) : 0.0f;
            float y10 = isGaseous ? (1.0f - h10 + SURFACE_EPS) : 0.0f;
            float y11 = isGaseous ? (1.0f - h11 + SURFACE_EPS) : 0.0f;
            float y01 = isGaseous ? (1.0f - h01 + SURFACE_EPS) : 0.0f;

            TextureAtlasSprite downSprite = (isGaseous && flowAngle >= -900.0f) ? flowSprite : stillSprite;
            float u0, v0, u1, v1, u2, v2, u3, v3;
            if (!isGaseous || flowAngle < -900.0f) {
                u0 = downSprite.getMinU();
                v0 = downSprite.getMinV();
                u1 = downSprite.getMaxU();
                v1 = v0;
                u2 = u1;
                v2 = downSprite.getMaxV();
                u3 = u0;
                v3 = v2;
            } else {
                float sin = (float) Math.sin(flowAngle) * 0.25f;
                float cos = (float) Math.cos(flowAngle) * 0.25f;
                u0 = downSprite.getInterpolatedU(8.0f + (-cos - sin) * 16.0f);
                v0 = downSprite.getInterpolatedV(8.0f + (-cos + sin) * 16.0f);
                u1 = downSprite.getInterpolatedU(8.0f + (cos - sin) * 16.0f);
                v1 = downSprite.getInterpolatedV(8.0f + (-cos - sin) * 16.0f);
                u2 = downSprite.getInterpolatedU(8.0f + (cos + sin) * 16.0f);
                v2 = downSprite.getInterpolatedV(8.0f + (cos - sin) * 16.0f);
                u3 = downSprite.getInterpolatedU(8.0f + (-cos + sin) * 16.0f);
                v3 = downSprite.getInterpolatedV(8.0f + (cos + sin) * 16.0f);
            }
            int nf = VertexFormat20B.packNormalAndFlags(0f, -1f, 0f, true);
            int downColor = packTintRgba(effectiveTint, fluidAlpha, 0.5f);
            int belowBl = slice.getResolvedBlockLight(lx, ly - 1, lz) * 17;
            int belowSl = slice.getResolvedSkyLight(lx, ly - 1, lz) * 17;
            int downBl = Math.max(emitBl, Math.max(bl, belowBl));
            int downSl = Math.max(sl, belowSl);
            FacingBucket downBucket = (doubleSided || (isGaseous && !flatSurface)) ? FacingBucket.UNASSIGNED : FacingBucket.DOWN;
            boolean renderGasInnerTop = doubleSided && isGaseous;

            if (smoothLighting) {
                computeSmoothFluidFace(
                        slice, opaque18, lx, ly, lz, EnumFacing.DOWN,
                        0.0f, y00, 0.0f,
                        1.0f, y10, 0.0f,
                        1.0f, y11, 1.0f,
                        0.0f, y01, 1.0f,
                        bl, sl, Math.max(emitBl, belowBl), belowSl, emitBl,
                        effectiveTint, fluidAlpha, 0.5f, ls
                );
                encoder.emitRawQuad(pass, downBucket,
                        lx, ly + y00, lz, u0, v0,
                        lx + 1, ly + y10, lz, u1, v1,
                        lx + 1, ly + y11, lz + 1, u2, v2,
                        lx, ly + y01, lz + 1, u3, v3,
                        ls.rgba, ls.bl, ls.sl, ls.ao, nf, downSprite);
                if (renderGasInnerTop) {
                    reorder(ls, 0, 3, 2, 1);
                    int nfUp = VertexFormat20B.packNormalAndFlags(0f, 1f, 0f, true);
                    encoder.emitRawQuad(pass, FacingBucket.UNASSIGNED,
                            lx, ly + y00, lz, u0, v0,
                            lx, ly + y01, lz + 1, u3, v3,
                            lx + 1, ly + y11, lz + 1, u2, v2,
                            lx + 1, ly + y10, lz, u1, v1,
                            ls.revRgba, ls.revBl, ls.revSl, ls.revAo, nfUp, downSprite);
                }
            } else {
                encoder.emitRawQuad(pass, downBucket,
                        lx, ly + y00, lz, u0, v0,
                        lx + 1, ly + y10, lz, u1, v1,
                        lx + 1, ly + y11, lz + 1, u2, v2,
                        lx, ly + y01, lz + 1, u3, v3,
                        downColor, downBl, downSl, nf, downSprite);
                if (renderGasInnerTop) {
                    int nfUp = VertexFormat20B.packNormalAndFlags(0f, 1f, 0f, true);
                    encoder.emitRawQuad(pass, FacingBucket.UNASSIGNED,
                            lx, ly + y00, lz, u0, v0,
                            lx, ly + y01, lz + 1, u3, v3,
                            lx + 1, ly + y11, lz + 1, u2, v2,
                            lx + 1, ly + y10, lz, u1, v1,
                            downColor, downBl, downSl, nfUp, downSprite);
                }
            }
        }

        for (int i = 0; i < HORIZONTAL.length; i++) {
            if ((sideMask & (1 << i)) == 0) {
                continue;
            }
            EnumFacing side = HORIZONTAL[i];
            int sx = lx + side.getXOffset();
            int sz = lz + side.getZOffset();

            TextureAtlasSprite sideSprite = flowSprite;
            boolean isOverlay = false;
            if (!isLava && overlaySprite != null) {
                IBlockState neighborState = slice.getBlockState(sx, ly, sz);
                if (neighborState != null) {
                    mpos.setPos(worldPos.getX() + side.getXOffset(), worldPos.getY(), worldPos.getZ() + side.getZOffset());
                    if (neighborState.getBlockFaceShape(slice, mpos, side.getOpposite()) == BlockFaceShape.SOLID) {
                        sideSprite = overlaySprite;
                        isOverlay = true;
                    }
                }
            }

            float x1, z1, x2, z2, h1, h2;
            float shade;
            switch (side) {
                case NORTH -> {
                    x1 = lx + 1; z1 = lz + SURFACE_EPS; h1 = h10;
                    x2 = lx; z2 = lz + SURFACE_EPS; h2 = h00;
                    shade = 0.8f;
                }
                case SOUTH -> {
                    x1 = lx; z1 = lz + 1.0f - SURFACE_EPS; h1 = h01;
                    x2 = lx + 1; z2 = lz + 1.0f - SURFACE_EPS; h2 = h11;
                    shade = 0.8f;
                }
                case WEST -> {
                    x1 = lx + SURFACE_EPS; z1 = lz; h1 = h00;
                    x2 = lx + SURFACE_EPS; z2 = lz + 1; h2 = h01;
                    shade = 0.6f;
                }
                default -> {
                    x1 = lx + 1.0f - SURFACE_EPS; z1 = lz + 1; h1 = h11;
                    x2 = lx + 1.0f - SURFACE_EPS; z2 = lz; h2 = h10;
                    shade = 0.6f;
                }
            }

            float yTop1 = isGaseous ? 1.0f : h1;
            float yTop2 = isGaseous ? 1.0f : h2;
            float yBot1 = isGaseous ? (1.0f - h1) : 0.0f;
            float yBot2 = isGaseous ? (1.0f - h2) : 0.0f;

            double uvScale = isOverlay ? 16.0 : 8.0;
            float u0 = sideSprite.getInterpolatedU(0.0);
            float u1 = sideSprite.getInterpolatedU(uvScale);
            float vTop1;
            float vTop2;
            float vBot1;
            float vBot2;
            if (isGaseous) {
                vTop1 = sideSprite.getInterpolatedV(0.0);
                vTop2 = vTop1;
                vBot1 = sideSprite.getInterpolatedV(h1 * uvScale);
                vBot2 = sideSprite.getInterpolatedV(h2 * uvScale);
            } else {
                vTop1 = sideSprite.getInterpolatedV((1.0f - h1) * uvScale);
                vTop2 = sideSprite.getInterpolatedV((1.0f - h2) * uvScale);
                vBot1 = sideSprite.getInterpolatedV(uvScale);
                vBot2 = vBot1;
            }

            int outerSideBl = slice.getResolvedBlockLight(sx, ly, sz) * 17;
            int outerSideSl = slice.getResolvedSkyLight(sx, ly, sz) * 17;
            int sideBl = Math.max(emitBl, Math.max(bl, outerSideBl));
            int sideSl = Math.max(sl, outerSideSl);
            int sideColor = packTintRgba(effectiveTint, fluidAlpha, shade);
            int nf = VertexFormat20B.packNormalAndFlags(side.getXOffset(), 0f, side.getZOffset(), true);
            FacingBucket sideBucket = doubleSided ? FacingBucket.UNASSIGNED : QuadEncoder.toBucket(side);

            if (smoothLighting) {
                computeSmoothFluidFace(
                        slice, opaque18, lx, ly, lz, side,
                        x1 - lx, yTop1, z1 - lz,
                        x1 - lx, yBot1, z1 - lz,
                        x2 - lx, yBot2, z2 - lz,
                        x2 - lx, yTop2, z2 - lz,
                        bl, sl, Math.max(emitBl, outerSideBl), outerSideSl, emitBl,
                        effectiveTint, fluidAlpha, shade, ls
                );
                encoder.emitRawQuad(pass, sideBucket,
                        x1, ly + yTop1, z1, u0, vTop1,
                        x1, ly + yBot1, z1, u0, vBot1,
                        x2, ly + yBot2, z2, u1, vBot2,
                        x2, ly + yTop2, z2, u1, vTop2,
                        ls.rgba, ls.bl, ls.sl, ls.ao, nf, sideSprite);
                if (doubleSided && !isOverlay) {
                    reorder(ls, 3, 2, 1, 0);
                    int nfBack = VertexFormat20B.packNormalAndFlags(-side.getXOffset(), 0f, -side.getZOffset(), true);
                    encoder.emitRawQuad(pass, FacingBucket.UNASSIGNED,
                            x2, ly + yTop2, z2, u1, vTop2,
                            x2, ly + yBot2, z2, u1, vBot2,
                            x1, ly + yBot1, z1, u0, vBot1,
                            x1, ly + yTop1, z1, u0, vTop1,
                            ls.revRgba, ls.revBl, ls.revSl, ls.revAo, nfBack, sideSprite);
                }
            } else {
                encoder.emitRawQuad(pass, sideBucket,
                        x1, ly + yTop1, z1, u0, vTop1,
                        x1, ly + yBot1, z1, u0, vBot1,
                        x2, ly + yBot2, z2, u1, vBot2,
                        x2, ly + yTop2, z2, u1, vTop2,
                        sideColor, sideBl, sideSl, nf, sideSprite);
                if (doubleSided && !isOverlay) {
                    int nfBack = VertexFormat20B.packNormalAndFlags(-side.getXOffset(), 0f, -side.getZOffset(), true);
                    encoder.emitRawQuad(pass, FacingBucket.UNASSIGNED,
                            x2, ly + yTop2, z2, u1, vTop2,
                            x2, ly + yBot2, z2, u1, vBot2,
                            x1, ly + yBot1, z1, u0, vBot1,
                            x1, ly + yTop1, z1, u0, vTop1,
                            sideColor, sideBl, sideSl, nfBack, sideSprite);
                }
            }
        }
    }

    private static void computeSmoothFluidFace(
            WorldSlice slice,
            boolean[] opaque18,
            int lx, int ly, int lz,
            EnumFacing face,
            float vx0, float vy0, float vz0,
            float vx1, float vy1, float vz1,
            float vx2, float vy2, float vz2,
            float vx3, float vy3, float vz3,
            int innerBl, int innerSl,
            int outerBl, int outerSl,
            int emitBl,
            int tintRgb,
            int alpha,
            float shade,
            LightScratch ls
    ) {
        ls.vx[0] = vx0; ls.vy[0] = vy0; ls.vz[0] = vz0;
        ls.vx[1] = vx1; ls.vy[1] = vy1; ls.vz[1] = vz1;
        ls.vx[2] = vx2; ls.vy[2] = vy2; ls.vz[2] = vz2;
        ls.vx[3] = vx3; ls.vy[3] = vy3; ls.vz[3] = vz3;
        SmoothLightingEngine.computeRawQuadSmoothLighting(
                slice, opaque18, lx, ly, lz, face,
                ls.vx, ls.vy, ls.vz,
                innerBl, innerSl, outerBl, outerSl, emitBl,
                ls.ao, ls.bl, ls.sl
        );
        for (int v = 0; v < 4; v++) {
            ls.rgba[v] = packTintRgba(tintRgb, alpha, shade * ls.ao[v]);
        }
    }

    private static void reorder(LightScratch ls, int i0, int i1, int i2, int i3) {
        ls.revAo[0] = ls.ao[i0]; ls.revBl[0] = ls.bl[i0]; ls.revSl[0] = ls.sl[i0]; ls.revRgba[0] = ls.rgba[i0];
        ls.revAo[1] = ls.ao[i1]; ls.revBl[1] = ls.bl[i1]; ls.revSl[1] = ls.sl[i1]; ls.revRgba[1] = ls.rgba[i1];
        ls.revAo[2] = ls.ao[i2]; ls.revBl[2] = ls.bl[i2]; ls.revSl[2] = ls.sl[i2]; ls.revRgba[2] = ls.rgba[i2];
        ls.revAo[3] = ls.ao[i3]; ls.revBl[3] = ls.bl[i3]; ls.revSl[3] = ls.sl[i3]; ls.revRgba[3] = ls.rgba[i3];
    }

    static float getFluidHeight(WorldSlice slice, int lx, int ly, int lz, Material mat, Block selfBlock, boolean isGaseous) {
        int verticalCheckDy = isGaseous ? -1 : 1;
        int count = 0;
        float sum = 0.0f;
        for (int dx = 0; dx < 2; dx++) {
            for (int dz = 0; dz < 2; dz++) {
                int nx = lx - dx;
                int nz = lz - dz;
                IBlockState adjacentVertical = slice.getBlockState(nx, ly + verticalCheckDy, nz);
                if (adjacentVertical != null && isSameFluid(adjacentVertical, mat, selfBlock)) {
                    return 1.0f;
                }
                IBlockState cur = slice.getBlockState(nx, ly, nz);
                if (cur != null && isSameFluid(cur, mat, selfBlock)) {
                    float emptyFrac;
                    if (cur.getBlock() instanceof BlockFluidBase fluidBase) {
                        boolean isFinite = fluidBase instanceof BlockFluidFinite;
                        int level = cur.getProperties().containsKey(BlockFluidBase.LEVEL)
                                ? cur.getValue(BlockFluidBase.LEVEL)
                                : 0;
                        BlockPos.MutableBlockPos mpos = SCRATCH_POS.get();
                        mpos.setPos(
                                (slice.getChunkX() << 4) + nx,
                                (slice.getSectionY() << 4) + ly,
                                (slice.getChunkZ() << 4) + nz);
                        float filled = fluidBase.getQuantaPercentage(slice, mpos);
                        emptyFrac = Math.max(0.0f, Math.min(1.0f, 1.0f - filled));
                        if (!isFinite && level == 0) {
                            sum += emptyFrac * 10.0f;
                            count += 10;
                        }
                    } else {
                        int level = cur.getProperties().containsKey(BlockLiquid.LEVEL)
                                ? cur.getValue(BlockLiquid.LEVEL)
                                : 0;
                        emptyFrac = BlockLiquid.getLiquidHeightPercent(level);
                        if (level >= 8 || level == 0) {
                            sum += emptyFrac * 10.0f;
                            count += 10;
                        }
                    }
                    sum += emptyFrac;
                    count++;
                } else if (cur == null || !cur.getMaterial().isSolid()) {
                    sum += 1.0f;
                    count++;
                }
            }
        }
        return 1.0f - (sum / Math.max(1, count));
    }

    private static boolean isSameFluid(IBlockState state, Material mat, Block selfBlock) {
        if (selfBlock instanceof IFluidBlock) {
            return state.getBlock() == selfBlock;
        }
        return state.getMaterial() == mat;
    }

    static int packTintRgba(int tintRgb, int alpha, float shade) {
        float clampedShade = Float.isFinite(shade) ? Math.max(0.0f, shade) : 1.0f;
        int r = Math.max(0, Math.min(255, Math.round(((tintRgb >> 16) & 0xFF) * clampedShade)));
        int g = Math.max(0, Math.min(255, Math.round(((tintRgb >> 8) & 0xFF) * clampedShade)));
        int b = Math.max(0, Math.min(255, Math.round((tintRgb & 0xFF) * clampedShade)));
        int a = Math.max(0, Math.min(255, alpha));
        return (r & 0xFF) | ((g & 0xFF) << 8) | ((b & 0xFF) << 16) | ((a & 0xFF) << 24);
    }
}
