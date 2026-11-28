package com.aureum.engine.meshing;

import com.aureum.engine.backend.RenderPassType;
import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.fluids.BlockFluidBase;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.IFluidBlock;

import java.util.concurrent.ConcurrentHashMap;

public final class FluidMesher {
    private static final EnumFacing[] HORIZONTAL = {
            EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.WEST, EnumFacing.EAST
    };
    private static final ConcurrentHashMap<Fluid, TextureAtlasSprite[]> FLUID_SPRITE_CACHE = new ConcurrentHashMap<>(32);
    private static final ThreadLocal<BlockPos.MutableBlockPos> SCRATCH_POS = ThreadLocal.withInitial(BlockPos.MutableBlockPos::new);
    private static volatile TextureAtlasSprite[] cachedVanillaWater;
    private static volatile TextureAtlasSprite[] cachedVanillaLava;

    private FluidMesher() {
    }

    public static void clearSpriteCache() {
        FLUID_SPRITE_CACHE.clear();
        cachedVanillaWater = null;
        cachedVanillaLava = null;
    }

    private static TextureAtlasSprite[] resolveVanillaFluidSprites(TextureMap atlas, boolean isLava) {
        TextureAtlasSprite[] cached = isLava ? cachedVanillaLava : cachedVanillaWater;
        if (cached != null) {
            return cached;
        }
        TextureAtlasSprite[] loaded = new TextureAtlasSprite[]{
                atlas.getAtlasSprite(isLava ? "minecraft:blocks/lava_still" : "minecraft:blocks/water_still"),
                atlas.getAtlasSprite(isLava ? "minecraft:blocks/lava_flow" : "minecraft:blocks/water_flow")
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
            TextureAtlasSprite still = stillLoc != null
                    ? atlas.getAtlasSprite(stillLoc.toString())
                    : atlas.getAtlasSprite(isLava ? "minecraft:blocks/lava_still" : "minecraft:blocks/water_still");
            TextureAtlasSprite flow = flowLoc != null
                    ? atlas.getAtlasSprite(flowLoc.toString())
                    : still;
            return new TextureAtlasSprite[]{still, flow};
        });
    }

    public static void meshLiquid(
            WorldSlice slice,
            IBlockState state,
            BlockPos worldPos,
            int lx, int ly, int lz,
            RenderPassType pass,
            int tintRgb,
            QuadEncoder encoder
    ) {
        boolean renderUp = state.shouldSideBeRendered(slice, worldPos, EnumFacing.UP);
        boolean renderDown = state.shouldSideBeRendered(slice, worldPos, EnumFacing.DOWN);
        int sideMask = 0;
        for (int i = 0; i < HORIZONTAL.length; i++) {
            if (state.shouldSideBeRendered(slice, worldPos, HORIZONTAL[i])) {
                sideMask |= (1 << i);
            }
        }
        if (!renderUp && !renderDown && sideMask == 0) {
            return;
        }

        Material mat = state.getMaterial();
        Block block = state.getBlock();
        boolean isLava = (mat == Material.LAVA);
        boolean isVanillaLiquid = block instanceof BlockLiquid;
        boolean isGaseous = (block instanceof IFluidBlock fb && fb.getFluid() != null && fb.getFluid().getDensity() < 0);

        TextureMap atlas = Minecraft.getMinecraft().getTextureMapBlocks();
        TextureAtlasSprite stillSprite;
        TextureAtlasSprite flowSprite;
        int emitLuminosity = isLava ? 15 : 0;
        int effectiveTint = tintRgb;

        if (block instanceof IFluidBlock fluidBlock && fluidBlock.getFluid() != null) {
            Fluid fluid = fluidBlock.getFluid();
            TextureAtlasSprite[] sprites = resolveModFluidSprites(atlas, fluid, isLava);
            stillSprite = sprites[0];
            flowSprite = sprites[1];
            emitLuminosity = Math.max(emitLuminosity, Math.min(15, fluid.getLuminosity()));
            if (effectiveTint == 0xFFFFFF) {
                int fluidColor = fluid.getColor() & 0xFFFFFF;
                if (fluidColor != 0 && fluidColor != 0xFFFFFF) {
                    effectiveTint = fluidColor;
                }
            }
        } else {
            TextureAtlasSprite[] vanilla = resolveVanillaFluidSprites(atlas, isLava);
            stillSprite = vanilla[0];
            flowSprite = vanilla[1];
        }
        encoder.recordSprite(stillSprite);
        encoder.recordSprite(flowSprite);

        float h00 = getFluidHeight(slice, lx, ly, lz, mat, block, isGaseous);
        float h01 = getFluidHeight(slice, lx, ly, lz + 1, mat, block, isGaseous);
        float h11 = getFluidHeight(slice, lx + 1, ly, lz + 1, mat, block, isGaseous);
        float h10 = getFluidHeight(slice, lx + 1, ly, lz, mat, block, isGaseous);

        int bl = Math.max(emitLuminosity * 17, slice.getBlockLight(lx, ly, lz) * 17);
        int sl = slice.getSkyLight(lx, ly, lz) * 17;
        int color = packTintRgb(effectiveTint, 1.0f);
        boolean doubleSided = pass == RenderPassType.TRANSLUCENT;

        if (renderUp) {
            float flowAngle = -1000.0f;
            if (isVanillaLiquid) {
                flowAngle = BlockLiquid.getSlopeAngle(slice, worldPos, mat, state);
            } else if (block instanceof BlockFluidBase fluidBase) {
                net.minecraft.util.math.Vec3d flow = fluidBase.getFlowVector(slice, worldPos);
                if (flow.x != 0.0 || flow.z != 0.0) {
                    flowAngle = (float) Math.atan2(flow.z, flow.x) - ((float) Math.PI / 2.0f);
                }
            }
            TextureAtlasSprite topSprite = flowAngle < -900.0f ? stillSprite : flowSprite;
            float u0, v0, u1, v1, u2, v2, u3, v3;
            if (flowAngle < -900.0f) {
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
            int topBl = Math.max(bl, slice.getBlockLight(lx, ly + 1, lz) * 17);
            int topSl = Math.max(sl, slice.getSkyLight(lx, ly + 1, lz) * 17);
            FacingBucket topBucket = doubleSided ? FacingBucket.UNASSIGNED : FacingBucket.UP;

            encoder.emitRawQuad(pass, topBucket,
                    lx, ly + h00 - 0.001f, lz, u0, v0,
                    lx, ly + h01 - 0.001f, lz + 1, u1, v1,
                    lx + 1, ly + h11 - 0.001f, lz + 1, u2, v2,
                    lx + 1, ly + h10 - 0.001f, lz, u3, v3,
                    color, topBl, topSl, nfUp);

            if (doubleSided) {
                int nfDown = VertexFormat20B.packNormalAndFlags(0f, -1f, 0f, true);
                int underColor = packTintRgb(effectiveTint, 0.8f);
                encoder.emitRawQuad(pass, FacingBucket.UNASSIGNED,
                        lx, ly + h00 - 0.001f, lz, u0, v0,
                        lx + 1, ly + h10 - 0.001f, lz, u3, v3,
                        lx + 1, ly + h11 - 0.001f, lz + 1, u2, v2,
                        lx, ly + h01 - 0.001f, lz + 1, u1, v1,
                        underColor, topBl, topSl, nfDown);
            }
        }

        if (renderDown) {
            float u0 = stillSprite.getMinU();
            float v0 = stillSprite.getMinV();
            float u1 = stillSprite.getMaxU();
            float v1 = stillSprite.getMaxV();
            int nf = VertexFormat20B.packNormalAndFlags(0f, -1f, 0f, true);
            int downColor = packTintRgb(effectiveTint, 0.5f);
            int downBl = Math.max(emitLuminosity * 17, Math.max(bl, slice.getBlockLight(lx, ly - 1, lz) * 17));
            int downSl = Math.max(sl, slice.getSkyLight(lx, ly - 1, lz) * 17);

            encoder.emitRawQuad(pass, FacingBucket.DOWN,
                    lx, ly, lz, u0, v0,
                    lx + 1, ly, lz, u1, v0,
                    lx + 1, ly, lz + 1, u1, v1,
                    lx, ly, lz + 1, u0, v1,
                    downColor, downBl, downSl, nf);
        }

        for (int i = 0; i < HORIZONTAL.length; i++) {
            if ((sideMask & (1 << i)) == 0) {
                continue;
            }
            EnumFacing side = HORIZONTAL[i];
            float x1, z1, x2, z2, yTop1, yTop2;
            float shade;
            switch (side) {
                case NORTH -> {
                    x1 = lx + 1; z1 = lz; yTop1 = h10;
                    x2 = lx; z2 = lz; yTop2 = h00;
                    shade = 0.8f;
                }
                case SOUTH -> {
                    x1 = lx; z1 = lz + 1; yTop1 = h01;
                    x2 = lx + 1; z2 = lz + 1; yTop2 = h11;
                    shade = 0.8f;
                }
                case WEST -> {
                    x1 = lx; z1 = lz; yTop1 = h00;
                    x2 = lx; z2 = lz + 1; yTop2 = h01;
                    shade = 0.6f;
                }
                default -> {
                    x1 = lx + 1; z1 = lz + 1; yTop1 = h11;
                    x2 = lx + 1; z2 = lz; yTop2 = h10;
                    shade = 0.6f;
                }
            }

            float u0 = flowSprite.getInterpolatedU(0.0);
            float u1 = flowSprite.getInterpolatedU(8.0);
            float v1 = flowSprite.getInterpolatedV((1.0f - yTop1) * 16.0f * 0.5f);
            float v2 = flowSprite.getInterpolatedV((1.0f - yTop2) * 16.0f * 0.5f);
            float vBot = flowSprite.getInterpolatedV(8.0);

            int sideBl = Math.max(emitLuminosity * 17, Math.max(bl, slice.getBlockLight(lx + side.getXOffset(), ly, lz + side.getZOffset()) * 17));
            int sideSl = Math.max(sl, slice.getSkyLight(lx + side.getXOffset(), ly, lz + side.getZOffset()) * 17);
            int sideColor = packTintRgb(effectiveTint, shade);
            int nf = VertexFormat20B.packNormalAndFlags(side.getXOffset(), 0f, side.getZOffset(), true);

            FacingBucket sideBucket = doubleSided ? FacingBucket.UNASSIGNED : QuadEncoder.toBucket(side);
            encoder.emitRawQuad(pass, sideBucket,
                    x1, ly + yTop1, z1, u0, v1,
                    x1, ly, z1, u0, vBot,
                    x2, ly, z2, u1, vBot,
                    x2, ly + yTop2, z2, u1, v2,
                    sideColor, sideBl, sideSl, nf);

            if (doubleSided) {
                int nfBack = VertexFormat20B.packNormalAndFlags(-side.getXOffset(), 0f, -side.getZOffset(), true);
                encoder.emitRawQuad(pass, FacingBucket.UNASSIGNED,
                        x2, ly + yTop2, z2, u1, v2,
                        x2, ly, z2, u1, vBot,
                        x1, ly, z1, u0, vBot,
                        x1, ly + yTop1, z1, u0, v1,
                        sideColor, sideBl, sideSl, nfBack);
            }
        }
    }

    private static float getFluidHeight(WorldSlice slice, int lx, int ly, int lz, Material mat, Block selfBlock, boolean isGaseous) {
        if (isGaseous) {
            return 1.0f;
        }
        int count = 0;
        float sum = 0.0f;
        for (int dx = 0; dx < 2; dx++) {
            for (int dz = 0; dz < 2; dz++) {
                int nx = lx - dx;
                int nz = lz - dz;
                IBlockState above = slice.getBlockState(nx, ly + 1, nz);
                if (isSameFluid(above, mat, selfBlock)) {
                    return 1.0f;
                }
                IBlockState cur = slice.getBlockState(nx, ly, nz);
                if (isSameFluid(cur, mat, selfBlock)) {
                    float emptyFrac;
                    if (cur.getBlock() instanceof BlockFluidBase fluidBase) {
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
                        if (level == 0) {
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
                } else if (!cur.getMaterial().isSolid()) {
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

    private static int packTintRgb(int tintRgb, float shade) {
        int r = Math.min(255, Math.round(((tintRgb >> 16) & 0xFF) * shade));
        int g = Math.min(255, Math.round(((tintRgb >> 8) & 0xFF) * shade));
        int b = Math.min(255, Math.round((tintRgb & 0xFF) * shade));
        return (r & 0xFF) | ((g & 0xFF) << 8) | ((b & 0xFF) << 16) | (0xFF << 24);
    }
}
