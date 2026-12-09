package com.aureum.engine.meshing;

import com.aureum.compat.ecosystem.UniversalTweaksCompatBridge;
import com.aureum.engine.lighting.LightingEngineBridge;
import com.aureum.engine.lighting.LightingEngineRegistry;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;

public final class SmoothLightingEngine {
    private static final float BOUNDARY_HIGH = 0.9999f;
    private static final float BOUNDARY_LOW = 0.0001f;
    private static final ThreadLocal<CornerScratch> CORNER_SCRATCH = ThreadLocal.withInitial(CornerScratch::new);

    private static final class PlaneCache {
        final float[] ao = new float[4];
        final int[] bl = new int[4];
        final int[] sl = new int[4];
        boolean valid = false;
    }

    private static final class SampleOut {
        float ao;
        int bl;
        int sl;
    }

    private static final class CornerScratch {
        final PlaneCache inner = new PlaneCache();
        final PlaneCache outer = new PlaneCache();
        final SampleOut innerSample = new SampleOut();
        final SampleOut outerSample = new SampleOut();
        final float[] singleAo = new float[1];
        final int[] singleBl = new int[1];
        final int[] singleSl = new int[1];
        final BlockPos.MutableBlockPos occlusionPos = new BlockPos.MutableBlockPos();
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

    public static void computeRawQuadSmoothLighting(
            WorldSlice slice,
            boolean[] opaque18,
            int lx, int ly, int lz,
            EnumFacing face,
            float[] vx4, float[] vy4, float[] vz4,
            int innerBl, int innerSl,
            int outerBl, int outerSl,
            int emitBl,
            float[] outAo4,
            int[] outBl4,
            int[] outSl4
    ) {
        int clampedEmit = clampLight255(emitBl);
        int clampedInnerBl = Math.max(clampedEmit, clampLight255(innerBl));
        int clampedInnerSl = clampLight255(innerSl);
        int clampedOuterBl = Math.max(clampedEmit, clampLight255(outerBl));
        int clampedOuterSl = clampLight255(outerSl);
        if (outAo4 == null || outBl4 == null || outSl4 == null
                || outAo4.length < 4 || outBl4.length < 4 || outSl4.length < 4) {
            return;
        }
        if (slice == null || face == null
                || vx4 == null || vy4 == null || vz4 == null
                || vx4.length < 4 || vy4.length < 4 || vz4.length < 4) {
            for (int v = 0; v < 4; v++) {
                outAo4[v] = 1.0f;
                outBl4[v] = clampedInnerBl;
                outSl4[v] = clampedInnerSl;
            }
            return;
        }

        int nx = lx + face.getXOffset();
        int ny = ly + face.getYOffset();
        int nz = lz + face.getZOffset();
        boolean accurateAo = UniversalTweaksCompatBridge.isAccurateSmoothLightingEnabled();
        boolean outerOpaque = isOpaqueAt(slice, opaque18, nx, ny, nz, accurateAo);

        CornerScratch scratch = CORNER_SCRATCH.get();
        scratch.inner.valid = false;
        scratch.outer.valid = false;

        for (int v = 0; v < 4; v++) {
            computeVertexSmoothLighting(
                    slice, opaque18, accurateAo,
                    lx, ly, lz,
                    nx, ny, nz,
                    face, vx4[v], vy4[v], vz4[v],
                    false, outerOpaque,
                    clampedInnerBl, clampedInnerSl,
                    clampedOuterBl, clampedOuterSl,
                    v, outAo4, outBl4, outSl4,
                    scratch
            );
            outAo4[v] = clamp01(outAo4[v]);
            outBl4[v] = Math.max(clampedEmit, clampLight255(outBl4[v]));
            outSl4[v] = clampLight255(outSl4[v]);
        }
    }

    public static void computeQuadSmoothLighting(
            WorldSlice slice,
            boolean[] opaque18,
            int lx, int ly, int lz,
            EnumFacing face,
            BakedQuad quad,
            boolean isOpaqueBlock,
            int innerBl, int innerSl,
            int outerBl, int outerSl,
            int emitBl,
            float[] outAo4,
            int[] outBl4,
            int[] outSl4
    ) {
        if (outAo4 == null || outBl4 == null || outSl4 == null
                || outAo4.length < 4 || outBl4.length < 4 || outSl4.length < 4) {
            return;
        }
        int clampedEmit = clampLight255(emitBl);
        int clampedInnerBl = Math.max(clampedEmit, clampLight255(innerBl));
        int clampedInnerSl = clampLight255(innerSl);
        int clampedOuterBl = Math.max(clampedEmit, clampLight255(outerBl));
        int clampedOuterSl = clampLight255(outerSl);
        int fallbackBl = isOpaqueBlock ? clampedOuterBl : clampedInnerBl;
        int fallbackSl = isOpaqueBlock ? clampedOuterSl : clampedInnerSl;
        if (slice == null || face == null || quad == null) {
            for (int v = 0; v < 4; v++) {
                outAo4[v] = 1.0f;
                outBl4[v] = fallbackBl;
                outSl4[v] = fallbackSl;
            }
            return;
        }
        int[] data = quad.getVertexData();
        QuadEncoder.FormatLayout layout = QuadEncoder.resolveLayout(quad.getFormat());
        int strideInts = layout.strideInts();
        int posOff = layout.posIntOffset();
        if (data == null || strideInts <= 0 || posOff < 0 || posOff + 2 >= strideInts || data.length < strideInts * 4) {
            for (int v = 0; v < 4; v++) {
                outAo4[v] = 1.0f;
                outBl4[v] = fallbackBl;
                outSl4[v] = fallbackSl;
            }
            return;
        }

        int nx = lx + face.getXOffset();
        int ny = ly + face.getYOffset();
        int nz = lz + face.getZOffset();
        boolean accurateAo = UniversalTweaksCompatBridge.isAccurateSmoothLightingEnabled();
        boolean outerOpaque = !isOpaqueBlock && isOpaqueAt(slice, opaque18, nx, ny, nz, accurateAo);

        CornerScratch scratch = CORNER_SCRATCH.get();
        scratch.inner.valid = false;
        scratch.outer.valid = false;

        for (int v = 0; v < 4; v++) {
            int base = v * strideInts + posOff;
            float vx = Float.intBitsToFloat(data[base]);
            float vy = Float.intBitsToFloat(data[base + 1]);
            float vz = Float.intBitsToFloat(data[base + 2]);
            computeVertexSmoothLighting(
                    slice, opaque18, accurateAo,
                    lx, ly, lz,
                    nx, ny, nz,
                    face, vx, vy, vz,
                    isOpaqueBlock, outerOpaque,
                    clampedInnerBl, clampedInnerSl,
                    clampedOuterBl, clampedOuterSl,
                    v, outAo4, outBl4, outSl4,
                    scratch
            );
            outAo4[v] = clamp01(outAo4[v]);
            outBl4[v] = Math.max(clampedEmit, clampLight255(outBl4[v]));
            outSl4[v] = clampLight255(outSl4[v]);
        }
    }

    private static void computeVertexSmoothLighting(
            WorldSlice slice,
            boolean[] opaque18,
            boolean accurateAo,
            int lx, int ly, int lz,
            int nx, int ny, int nz,
            EnumFacing face,
            float vx, float vy, float vz,
            boolean isOpaqueBlock,
            boolean outerOpaque,
            int innerBl, int innerSl,
            int outerBl, int outerSl,
            int vIdx,
            float[] outAo4,
            int[] outBl4,
            int[] outSl4,
            CornerScratch scratch
    ) {
        float u;
        float w;
        float depth;
        switch (face) {
            case UP -> {
                u = clamp01(vx);
                w = clamp01(vz);
                depth = clamp01(vy);
            }
            case DOWN -> {
                u = clamp01(vx);
                w = clamp01(vz);
                depth = 1.0f - clamp01(vy);
            }
            case SOUTH -> {
                u = clamp01(vx);
                w = clamp01(vy);
                depth = clamp01(vz);
            }
            case NORTH -> {
                u = clamp01(vx);
                w = clamp01(vy);
                depth = 1.0f - clamp01(vz);
            }
            case EAST -> {
                u = clamp01(vz);
                w = clamp01(vy);
                depth = clamp01(vx);
            }
            default -> {
                u = clamp01(vz);
                w = clamp01(vy);
                depth = 1.0f - clamp01(vx);
            }
        }

        if (isOpaqueBlock) {
            samplePlaneVertex(
                    slice, opaque18, accurateAo, nx, ny, nz, face, u, w,
                    outerBl, outerSl, true, scratch.outer, scratch, scratch.outerSample
            );
            outAo4[vIdx] = scratch.outerSample.ao;
            outBl4[vIdx] = scratch.outerSample.bl;
            outSl4[vIdx] = scratch.outerSample.sl;
            return;
        }

        if (outerOpaque || depth <= BOUNDARY_LOW) {
            samplePlaneVertex(
                    slice, opaque18, accurateAo, lx, ly, lz, face, u, w,
                    innerBl, innerSl, false, scratch.inner, scratch, scratch.innerSample
            );
            outAo4[vIdx] = scratch.innerSample.ao;
            outBl4[vIdx] = scratch.innerSample.bl;
            outSl4[vIdx] = scratch.innerSample.sl;
            return;
        }

        if (depth >= BOUNDARY_HIGH) {
            samplePlaneVertex(
                    slice, opaque18, accurateAo, nx, ny, nz, face, u, w,
                    outerBl, outerSl, true, scratch.outer, scratch, scratch.outerSample
            );
            outAo4[vIdx] = scratch.outerSample.ao;
            outBl4[vIdx] = scratch.outerSample.bl;
            outSl4[vIdx] = scratch.outerSample.sl;
            return;
        }

        samplePlaneVertex(
                slice, opaque18, accurateAo, lx, ly, lz, face, u, w,
                innerBl, innerSl, false, scratch.inner, scratch, scratch.innerSample
        );
        samplePlaneVertex(
                slice, opaque18, accurateAo, nx, ny, nz, face, u, w,
                outerBl, outerSl, true, scratch.outer, scratch, scratch.outerSample
        );
        float invDepth = 1.0f - depth;
        outAo4[vIdx] = scratch.innerSample.ao * invDepth + scratch.outerSample.ao * depth;
        outBl4[vIdx] = Math.round(scratch.innerSample.bl * invDepth + scratch.outerSample.bl * depth);
        outSl4[vIdx] = Math.round(scratch.innerSample.sl * invDepth + scratch.outerSample.sl * depth);
    }

    private static void samplePlaneVertex(
            WorldSlice slice,
            boolean[] opaque18,
            boolean accurateAo,
            int px, int py, int pz,
            EnumFacing face,
            float u, float w,
            int centerBl, int centerSl,
            boolean offsetPlane,
            PlaneCache cache,
            CornerScratch scratch,
            SampleOut out
    ) {
        if ((u <= 0.001f || u >= 0.999f) && (w <= 0.001f || w >= 0.999f)) {
            int du = u < 0.5f ? -1 : 1;
            int dw = w < 0.5f ? -1 : 1;
            sampleCorner(
                    slice, opaque18, accurateAo, px, py, pz, face, du, dw,
                    centerBl, centerSl, offsetPlane, 0,
                    scratch.singleAo, scratch.singleBl, scratch.singleSl, scratch.occlusionPos
            );
            out.ao = scratch.singleAo[0];
            out.bl = scratch.singleBl[0];
            out.sl = scratch.singleSl[0];
            return;
        }

        float w00 = (1.0f - u) * (1.0f - w);
        float w10 = u * (1.0f - w);
        float w01 = (1.0f - u) * w;
        float w11 = u * w;

        float[] tmpAo = cache.ao;
        int[] tmpBl = cache.bl;
        int[] tmpSl = cache.sl;
        if (!cache.valid) {
            sampleCorner(slice, opaque18, accurateAo, px, py, pz, face, -1, -1, centerBl, centerSl, offsetPlane, 0, tmpAo, tmpBl, tmpSl, scratch.occlusionPos);
            sampleCorner(slice, opaque18, accurateAo, px, py, pz, face, 1, -1, centerBl, centerSl, offsetPlane, 1, tmpAo, tmpBl, tmpSl, scratch.occlusionPos);
            sampleCorner(slice, opaque18, accurateAo, px, py, pz, face, -1, 1, centerBl, centerSl, offsetPlane, 2, tmpAo, tmpBl, tmpSl, scratch.occlusionPos);
            sampleCorner(slice, opaque18, accurateAo, px, py, pz, face, 1, 1, centerBl, centerSl, offsetPlane, 3, tmpAo, tmpBl, tmpSl, scratch.occlusionPos);
            cache.valid = true;
        }

        out.ao = tmpAo[0] * w00 + tmpAo[1] * w10 + tmpAo[2] * w01 + tmpAo[3] * w11;
        out.bl = Math.round(tmpBl[0] * w00 + tmpBl[1] * w10 + tmpBl[2] * w01 + tmpBl[3] * w11);
        out.sl = Math.round(tmpSl[0] * w00 + tmpSl[1] * w10 + tmpSl[2] * w01 + tmpSl[3] * w11);
    }

    private static void sampleCorner(
            WorldSlice slice,
            boolean[] opaque18,
            boolean accurateAo,
            int nx, int ny, int nz,
            EnumFacing face,
            int du, int dw,
            int centerBl, int centerSl,
            boolean offsetPlane,
            int outIdx,
            float[] outAo,
            int[] outBl,
            int[] outSl,
            BlockPos.MutableBlockPos scratchPos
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

        boolean o1 = isOpaqueAt(slice, opaque18, s1x, s1y, s1z, accurateAo);
        boolean o2 = isOpaqueAt(slice, opaque18, s2x, s2y, s2z, accurateAo);
        boolean oc = (o1 && o2) || isOpaqueAt(slice, opaque18, cx, cy, cz, accurateAo);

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

        LightingEngineBridge lighting = LightingEngineRegistry.active();
        int hiddenMask = 0;
        if (offsetPlane && lighting.hasSmoothLightOcclusion()) {
            int cornerIdx = resolvePulsarCornerIndex(face, du, dw);
            hiddenMask = lighting.hiddenSmoothLightSamples(
                    slice,
                    slice.getBaseX() + nx,
                    slice.getBaseY() + ny,
                    slice.getBaseZ() + nz,
                    face,
                    cornerIdx,
                    0,
                    scratchPos
            );
        }

        int blSum = centerBl;
        int slSum = centerSl;
        int count = 1;
        if (!o1 && WorldSlice.inBounds(s1x, s1y, s1z)) {
            int sBl = slice.getResolvedBlockLight(s1x, s1y, s1z) * 17;
            int sSl = slice.getResolvedSkyLight(s1x, s1y, s1z) * 17;
            if ((hiddenMask & 1) != 0) {
                sBl = Math.min(sBl, centerBl);
                sSl = Math.min(sSl, centerSl);
            }
            blSum += sBl;
            slSum += sSl;
            count++;
        }
        if (!o2 && WorldSlice.inBounds(s2x, s2y, s2z)) {
            int sBl = slice.getResolvedBlockLight(s2x, s2y, s2z) * 17;
            int sSl = slice.getResolvedSkyLight(s2x, s2y, s2z) * 17;
            if ((hiddenMask & 2) != 0) {
                sBl = Math.min(sBl, centerBl);
                sSl = Math.min(sSl, centerSl);
            }
            blSum += sBl;
            slSum += sSl;
            count++;
        }
        if (!oc && WorldSlice.inBounds(cx, cy, cz)) {
            int sBl = slice.getResolvedBlockLight(cx, cy, cz) * 17;
            int sSl = slice.getResolvedSkyLight(cx, cy, cz) * 17;
            if ((hiddenMask & 4) != 0) {
                sBl = Math.min(sBl, centerBl);
                sSl = Math.min(sSl, centerSl);
            }
            blSum += sBl;
            slSum += sSl;
            count++;
        }
        outBl[outIdx] = blSum / count;
        outSl[outIdx] = slSum / count;
    }

    static int resolvePulsarCornerIndex(EnumFacing face, int du, int dw) {
        return switch (face) {
            case DOWN -> du < 0 ? (dw > 0 ? 0 : 1) : (dw > 0 ? 3 : 2);
            case UP -> du > 0 ? (dw > 0 ? 0 : 1) : (dw > 0 ? 3 : 2);
            case NORTH -> dw > 0 ? (du < 0 ? 0 : 1) : (du < 0 ? 3 : 2);
            case SOUTH -> du < 0 ? (dw > 0 ? 0 : 1) : (dw > 0 ? 3 : 2);
            case WEST -> dw > 0 ? (du > 0 ? 0 : 1) : (du > 0 ? 3 : 2);
            case EAST -> dw < 0 ? (du > 0 ? 0 : 1) : (du > 0 ? 3 : 2);
        };
    }

    private static float aoLightValueAt(WorldSlice slice, int lx, int ly, int lz) {
        if (!WorldSlice.inBounds(lx, ly, lz)) {
            return 1.0f;
        }
        IBlockState st = slice.getBlockState(lx, ly, lz);
        return st != null ? st.getAmbientOcclusionLightValue() : 1.0f;
    }

    private static boolean isOpaqueAt(WorldSlice slice, boolean[] opaque18, int lx, int ly, int lz, boolean accurateAo) {
        if (!WorldSlice.inBounds(lx, ly, lz)) {
            return false;
        }
        if (accurateAo) {
            IBlockState st = slice.getBlockState(lx, ly, lz);
            return st != null && st.causesSuffocation() && st.getLightOpacity() > 0;
        }
        if (opaque18 != null && opaque18.length >= WorldSlice.VOLUME) {
            return opaque18[WorldSlice.index(lx, ly, lz)];
        }
        IBlockState st = slice.getBlockState(lx, ly, lz);
        return st != null && st.isOpaqueCube();
    }

    private static float clamp01(float v) {
        if (!(v > 0.0f)) {
            return 0.0f;
        }
        return v >= 1.0f ? 1.0f : v;
    }

    private static int clampLight255(int v) {
        return Math.max(0, Math.min(255, v));
    }
}
