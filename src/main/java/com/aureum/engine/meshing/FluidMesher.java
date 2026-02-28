package com.aureum.engine.meshing;

import com.aureum.engine.backend.RenderPassType;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;

public final class FluidMesher {
    private static final EnumFacing[] HORIZONTAL = {
            EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.WEST, EnumFacing.EAST
    };

    private FluidMesher() {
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
        Material mat = state.getMaterial();
        boolean isLava = (mat == Material.LAVA);

        TextureMap atlas = Minecraft.getMinecraft().getTextureMapBlocks();
        TextureAtlasSprite stillSprite = atlas.getAtlasSprite(isLava ? "minecraft:blocks/lava_still" : "minecraft:blocks/water_still");
        TextureAtlasSprite flowSprite = atlas.getAtlasSprite(isLava ? "minecraft:blocks/lava_flow" : "minecraft:blocks/water_flow");

        boolean renderUp = state.shouldSideBeRendered(slice, worldPos, EnumFacing.UP);
        boolean renderDown = state.shouldSideBeRendered(slice, worldPos, EnumFacing.DOWN);

        float h00 = getFluidHeight(slice, lx, ly, lz, mat);
        float h01 = getFluidHeight(slice, lx, ly, lz + 1, mat);
        float h11 = getFluidHeight(slice, lx + 1, ly, lz + 1, mat);
        float h10 = getFluidHeight(slice, lx + 1, ly, lz, mat);

        int bl = isLava ? 255 : slice.getBlockLight(lx, ly, lz) * 17;
        int sl = slice.getSkyLight(lx, ly, lz) * 17;
        int color = packTintRgb(tintRgb, 1.0f);

        if (renderUp) {
            float flowAngle = BlockLiquid.getSlopeAngle(slice, worldPos, mat, state);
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
            int nfUp = VertexFormat20B.packNormalAndFlags(0f, 1f, 0f, 1);

            encoder.emitRawQuad(pass, FacingBucket.UNASSIGNED,
                    lx, ly + h00 - 0.001f, lz, u0, v0,
                    lx, ly + h01 - 0.001f, lz + 1, u1, v1,
                    lx + 1, ly + h11 - 0.001f, lz + 1, u2, v2,
                    lx + 1, ly + h10 - 0.001f, lz, u3, v3,
                    color, bl, sl, nfUp);

            if (!isLava) {
                int nfDown = VertexFormat20B.packNormalAndFlags(0f, -1f, 0f, 1);
                int underColor = packTintRgb(tintRgb, 0.8f);
                encoder.emitRawQuad(pass, FacingBucket.UNASSIGNED,
                        lx, ly + h00 - 0.001f, lz, u0, v0,
                        lx + 1, ly + h10 - 0.001f, lz, u3, v3,
                        lx + 1, ly + h11 - 0.001f, lz + 1, u2, v2,
                        lx, ly + h01 - 0.001f, lz + 1, u1, v1,
                        underColor, bl, sl, nfDown);
            }
        }

        if (renderDown) {
            float u0 = stillSprite.getMinU();
            float v0 = stillSprite.getMinV();
            float u1 = stillSprite.getMaxU();
            float v1 = stillSprite.getMaxV();
            int nf = VertexFormat20B.packNormalAndFlags(0f, -1f, 0f, 1);
            int downColor = packTintRgb(tintRgb, 0.5f);

            encoder.emitRawQuad(pass, FacingBucket.DOWN,
                    lx, ly, lz, u0, v0,
                    lx + 1, ly, lz, u1, v0,
                    lx + 1, ly, lz + 1, u1, v1,
                    lx, ly, lz + 1, u0, v1,
                    downColor, bl, sl, nf);
        }

        for (EnumFacing side : HORIZONTAL) {
            if (!state.shouldSideBeRendered(slice, worldPos, side)) {
                continue;
            }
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

            int sideBl = isLava ? 255 : Math.max(bl, slice.getBlockLight(lx + side.getXOffset(), ly, lz + side.getZOffset()) * 17);
            int sideSl = Math.max(sl, slice.getSkyLight(lx + side.getXOffset(), ly, lz + side.getZOffset()) * 17);
            int sideColor = packTintRgb(tintRgb, shade);
            int nf = VertexFormat20B.packNormalAndFlags(side.getXOffset(), 0f, side.getZOffset(), 1);

            encoder.emitRawQuad(pass, FacingBucket.UNASSIGNED,
                    x1, ly + yTop1, z1, u0, v1,
                    x1, ly, z1, u0, vBot,
                    x2, ly, z2, u1, vBot,
                    x2, ly + yTop2, z2, u1, v2,
                    sideColor, sideBl, sideSl, nf);
        }
    }

    private static float getFluidHeight(WorldSlice slice, int lx, int ly, int lz, Material mat) {
        int count = 0;
        float sum = 0.0f;
        for (int dx = 0; dx < 2; dx++) {
            for (int dz = 0; dz < 2; dz++) {
                int nx = lx - dx;
                int nz = lz - dz;
                IBlockState above = slice.getBlockState(nx, ly + 1, nz);
                if (above.getMaterial() == mat) {
                    return 1.0f;
                }
                IBlockState cur = slice.getBlockState(nx, ly, nz);
                if (cur.getMaterial() == mat) {
                    int level = cur.getValue(BlockLiquid.LEVEL);
                    if (level >= 8 || level == 0) {
                        sum += BlockLiquid.getLiquidHeightPercent(level) * 10.0f;
                        count += 10;
                    }
                    sum += BlockLiquid.getLiquidHeightPercent(level);
                    count++;
                } else if (!cur.getMaterial().isSolid()) {
                    sum += 1.0f;
                    count++;
                }
            }
        }
        return 1.0f - (sum / Math.max(1, count));
    }

    private static int packTintRgb(int tintRgb, float shade) {
        int r = Math.min(255, Math.round(((tintRgb >> 16) & 0xFF) * shade));
        int g = Math.min(255, Math.round(((tintRgb >> 8) & 0xFF) * shade));
        int b = Math.min(255, Math.round((tintRgb & 0xFF) * shade));
        return (r & 0xFF) | ((g & 0xFF) << 8) | ((b & 0xFF) << 16) | (0xFF << 24);
    }
}
