package com.aureum.engine.meshing;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.util.EnumFacing;

public final class SmoothLightingEngine {
    private static final ThreadLocal<CornerScratch> CORNER_SCRATCH = ThreadLocal.withInitial(CornerScratch::new);

    private static final class CornerScratch {
        final float[] ao = new float[4];
        final int[] bl = new int[4];
        final int[] sl = new int[4];
        boolean valid = false;
    }

    private SmoothLightingEngine() {
    }

    public static float faceShade(EnumFacing face) {
        return switch (face) {
            case DOWN -> 0.5f;
            case UP -> 1.0f;
            case NORTH, SOUTH -> 0.8f;
            case WEST, EAST -> 0.6f;
        };
    }

    public static void computeQuadSmoothLighting(
            WorldSlice slice,
            boolean[] opaque18,
            int nx, int ny, int nz,
            EnumFacing face,
            BakedQuad quad,
            int centerBl, int centerSl,
            float[] outAo4,
            int[] outBl4,
            int[] outSl4
    ) {
        int[] data = quad.getVertexData();
        QuadEncoder.FormatLayout layout = QuadEncoder.resolveLayout(quad.getFormat());
        int strideInts = layout.strideInts();
        int posOff = layout.posIntOffset();
        if (data == null || strideInts <= 0 || posOff < 0 || data.length < strideInts * 4) {
            for (int v = 0; v < 4; v++) {
                outAo4[v] = 1.0f;
                outBl4[v] = centerBl;
                outSl4[v] = centerSl;
            }
            return;
        }
        CornerScratch scratch = CORNER_SCRATCH.get();
        scratch.valid = false;
        for (int v = 0; v < 4; v++) {
            int base = v * strideInts + posOff;
            float vx = Float.intBitsToFloat(data[base]);
            float vy = Float.intBitsToFloat(data[base + 1]);
            float vz = Float.intBitsToFloat(data[base + 2]);
            computeVertexSmoothLighting(
                    slice, opaque18, nx, ny, nz, face, vx, vy, vz,
                    centerBl, centerSl, v, outAo4, outBl4, outSl4, scratch
            );
        }
    }

    private static void computeVertexSmoothLighting(
            WorldSlice slice,
            boolean[] opaque18,
            int nx, int ny, int nz,
            EnumFacing face,
            float vx, float vy, float vz,
            int centerBl, int centerSl,
            int vIdx,
            float[] outAo4,
            int[] outBl4,
            int[] outSl4,
            CornerScratch scratch
    ) {
        float u;
        float w;
        switch (face) {
            case UP, DOWN -> {
                u = clamp01(vx);
                w = clamp01(vz);
            }
            case NORTH, SOUTH -> {
                u = clamp01(vx);
                w = clamp01(vy);
            }
            case WEST, EAST -> {
                u = clamp01(vz);
                w = clamp01(vy);
            }
            default -> {
                outAo4[vIdx] = 1.0f;
                outBl4[vIdx] = centerBl;
                outSl4[vIdx] = centerSl;
                return;
            }
        }

        if ((u <= 0.001f || u >= 0.999f) && (w <= 0.001f || w >= 0.999f)) {
            int du = u < 0.5f ? -1 : 1;
            int dw = w < 0.5f ? -1 : 1;
            sampleCorner(slice, opaque18, nx, ny, nz, face, du, dw, centerBl, centerSl, vIdx, outAo4, outBl4, outSl4);
            return;
        }

        float w00 = (1.0f - u) * (1.0f - w);
        float w10 = u * (1.0f - w);
        float w01 = (1.0f - u) * w;
        float w11 = u * w;

        float[] tmpAo = scratch.ao;
        int[] tmpBl = scratch.bl;
        int[] tmpSl = scratch.sl;
        if (!scratch.valid) {
            sampleCorner(slice, opaque18, nx, ny, nz, face, -1, -1, centerBl, centerSl, 0, tmpAo, tmpBl, tmpSl);
            sampleCorner(slice, opaque18, nx, ny, nz, face, 1, -1, centerBl, centerSl, 1, tmpAo, tmpBl, tmpSl);
            sampleCorner(slice, opaque18, nx, ny, nz, face, -1, 1, centerBl, centerSl, 2, tmpAo, tmpBl, tmpSl);
            sampleCorner(slice, opaque18, nx, ny, nz, face, 1, 1, centerBl, centerSl, 3, tmpAo, tmpBl, tmpSl);
            scratch.valid = true;
        }

        outAo4[vIdx] = tmpAo[0] * w00 + tmpAo[1] * w10 + tmpAo[2] * w01 + tmpAo[3] * w11;
        outBl4[vIdx] = Math.round(tmpBl[0] * w00 + tmpBl[1] * w10 + tmpBl[2] * w01 + tmpBl[3] * w11);
        outSl4[vIdx] = Math.round(tmpSl[0] * w00 + tmpSl[1] * w10 + tmpSl[2] * w01 + tmpSl[3] * w11);
    }

    private static void sampleCorner(
            WorldSlice slice,
            boolean[] opaque18,
            int nx, int ny, int nz,
            EnumFacing face,
            int du, int dw,
            int centerBl, int centerSl,
            int outIdx,
            float[] outAo,
            int[] outBl,
            int[] outSl
    ) {
        int s1x, s1y, s1z, s2x, s2y, s2z, cx, cy, cz;
        switch (face) {
            case UP, DOWN -> {
                s1x = nx + du; s1y = ny; s1z = nz;
                s2x = nx; s2y = ny; s2z = nz + dw;
                cx = nx + du; cy = ny; cz = nz + dw;
            }
            case NORTH, SOUTH -> {
                s1x = nx + du; s1y = ny; s1z = nz;
                s2x = nx; s2y = ny + dw; s2z = nz;
                cx = nx + du; cy = ny + dw; cz = nz;
            }
            default -> {
                s1x = nx; s1y = ny; s1z = nz + du;
                s2x = nx; s2y = ny + dw; s2z = nz;
                cx = nx; cy = ny + dw; cz = nz + du;
            }
        }

        boolean o1 = isOpaqueAt(slice, opaque18, s1x, s1y, s1z);
        boolean o2 = isOpaqueAt(slice, opaque18, s2x, s2y, s2z);
        boolean oc = (o1 && o2) || isOpaqueAt(slice, opaque18, cx, cy, cz);

        float ao1 = o1 ? aoLightValueAt(slice, s1x, s1y, s1z) : 1.0f;
        float ao2 = o2 ? aoLightValueAt(slice, s2x, s2y, s2z) : 1.0f;
        float aoc;
        if (o1 && o2) {
            aoc = Math.min(ao1, ao2);
        } else if (oc) {
            aoc = aoLightValueAt(slice, cx, cy, cz);
        } else {
            aoc = 1.0f;
        }
        outAo[outIdx] = (1.0f + ao1 + ao2 + aoc) * 0.25f;

        int blSum = centerBl;
        int slSum = centerSl;
        int count = 1;
        if (!o1) {
            blSum += slice.getBlockLight(s1x, s1y, s1z) * 17;
            slSum += slice.getSkyLight(s1x, s1y, s1z) * 17;
            count++;
        }
        if (!o2) {
            blSum += slice.getBlockLight(s2x, s2y, s2z) * 17;
            slSum += slice.getSkyLight(s2x, s2y, s2z) * 17;
            count++;
        }
        if (!oc) {
            blSum += slice.getBlockLight(cx, cy, cz) * 17;
            slSum += slice.getSkyLight(cx, cy, cz) * 17;
            count++;
        }
        outBl[outIdx] = blSum / count;
        outSl[outIdx] = slSum / count;
    }

    private static float aoLightValueAt(WorldSlice slice, int lx, int ly, int lz) {
        if (!WorldSlice.inBounds(lx, ly, lz)) {
            return 1.0f;
        }
        return slice.getBlockState(lx, ly, lz).getAmbientOcclusionLightValue();
    }

    private static boolean isOpaqueAt(WorldSlice slice, boolean[] opaque18, int lx, int ly, int lz) {
        if (!WorldSlice.inBounds(lx, ly, lz)) {
            return false;
        }
        if (opaque18 != null) {
            return opaque18[WorldSlice.index(lx, ly, lz)];
        }
        return slice.getBlockState(lx, ly, lz).isOpaqueCube();
    }

    private static float clamp01(float v) {
        return Math.max(0.0f, Math.min(1.0f, v));
    }
}
