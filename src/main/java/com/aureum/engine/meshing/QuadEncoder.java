package com.aureum.engine.meshing;

import com.aureum.AureumMod;
import com.aureum.core.memory.OffHeapArenaManager;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.engine.backend.RenderPassType;
import com.aureum.engine.backend.gl45.gpudriven.GpuCullMath;
import com.aureum.engine.lighting.MeshLightContext;
import com.aureum.engine.pipeline.CompatibilityFallback;
import com.aureum.features.animations.SmartAnimationTracker;
import com.aureum.features.emissive.EmissiveTexturesManager;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;

import java.lang.foreign.MemorySegment;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

public final class QuadEncoder {
    private static final int PASS_COUNT = RenderPassType.values().length;
    private static final int INITIAL_BUCKET_QUADS = 64;
    private static final int SHRINK_THRESHOLD_VERTICES = 65536;
    private static final float UV_BOUNDS_EPS = 1e-4f;
    private static final float COPLANAR_AXIS_EPS = 1e-3f;
    private static final ConcurrentHashMap<VertexFormat, FormatLayout> FORMAT_CACHE = new ConcurrentHashMap<>(16);
    private static final FormatLayout DEFAULT_LAYOUT = new FormatLayout(7, 0, 3, 4, -1, -1);
    private static final FormatLayout BLOCK_FORMAT_LAYOUT = inspectFormat(DefaultVertexFormats.BLOCK);
    private static final FormatLayout ITEM_FORMAT_LAYOUT = inspectFormat(DefaultVertexFormats.ITEM);

    private final PassAccumulator[] passes = new PassAccumulator[PASS_COUNT];
    private final IntOpenHashSet animatedSprites = new IntOpenHashSet(16);
    private final float[] vxScratch = new float[4];
    private final float[] vyScratch = new float[4];
    private final float[] vzScratch = new float[4];
    private final float[] uScratch = new float[4];
    private final float[] vScratch = new float[4];
    private final int[] rgbaScratch = new int[4];
    private final int[] blScratch = new int[4];
    private final int[] slScratch = new int[4];
    private final int[] nfScratch = new int[4];
    private final float[] surfaceLightScratch = new float[4];
    private CompatibilityFallback fallback;
    private MeshLightContext lightContext = MeshLightContext.NO_OP;

    record FormatLayout(
            int strideInts,
            int posIntOffset,
            int colorIntOffset,
            int uv0IntOffset,
            int uv2IntOffset,
            int normalIntOffset
    ) {
    }

    public void setFallback(CompatibilityFallback fallback) {
        this.fallback = fallback;
    }

    public void setLightContext(MeshLightContext lightContext) {
        this.lightContext = lightContext != null ? lightContext : MeshLightContext.NO_OP;
    }

    public QuadEncoder() {
        for (int i = 0; i < PASS_COUNT; i++) {
            passes[i] = new PassAccumulator(RenderPassType.values()[i] == RenderPassType.TRANSLUCENT);
        }
    }

    public void reset() {
        for (PassAccumulator p : passes) {
            p.reset();
        }
        animatedSprites.clear();
        lightContext = MeshLightContext.NO_OP;
    }

    public void recordSprite(TextureAtlasSprite sprite) {
        int id = SmartAnimationTracker.getOrAssignId(sprite);
        if (id >= 0) {
            animatedSprites.add(id);
        }
    }

    public static RenderPassType toPassType(BlockRenderLayer layer) {
        if (layer == null) {
            return RenderPassType.SOLID;
        }
        return switch (layer) {
            case SOLID -> RenderPassType.SOLID;
            case CUTOUT_MIPPED -> RenderPassType.CUTOUT_MIPPED;
            case CUTOUT -> RenderPassType.CUTOUT;
            case TRANSLUCENT -> RenderPassType.TRANSLUCENT;
            default -> RenderPassType.CUTOUT;
        };
    }

    public static RenderPassType resolveEmissivePass(RenderPassType basePass) {
        return basePass == RenderPassType.TRANSLUCENT
                ? RenderPassType.TRANSLUCENT
                : RenderPassType.CUTOUT;
    }

    public static FacingBucket toBucket(EnumFacing cullFace) {
        if (cullFace == null) {
            return FacingBucket.UNASSIGNED;
        }
        return switch (cullFace) {
            case NORTH -> FacingBucket.NORTH;
            case SOUTH -> FacingBucket.SOUTH;
            case WEST -> FacingBucket.WEST;
            case EAST -> FacingBucket.EAST;
            case DOWN -> FacingBucket.DOWN;
            case UP -> FacingBucket.UP;
        };
    }

    public static boolean shouldFlipDiagonal(float[] ao4, int[] bl4, int[] sl4) {
        if (ao4 != null && ao4.length >= 4) {
            float d02 = sanitizeFinite(ao4[0]) + sanitizeFinite(ao4[2]);
            float d13 = sanitizeFinite(ao4[1]) + sanitizeFinite(ao4[3]);
            float diff = d02 - d13;
            if (Math.abs(diff) > 1e-4f) {
                return diff < 0.0f;
            }
        }
        boolean hasBl = bl4 != null && bl4.length >= 4;
        boolean hasSl = sl4 != null && sl4.length >= 4;
        if (hasBl || hasSl) {
            long l0 = Math.max(hasBl ? bl4[0] : 0L, hasSl ? sl4[0] : 0L);
            long l1 = Math.max(hasBl ? bl4[1] : 0L, hasSl ? sl4[1] : 0L);
            long l2 = Math.max(hasBl ? bl4[2] : 0L, hasSl ? sl4[2] : 0L);
            long l3 = Math.max(hasBl ? bl4[3] : 0L, hasSl ? sl4[3] : 0L);
            return (l0 + l2) < (l1 + l3);
        }
        return false;
    }

    private static float sanitizeFinite(float v) {
        return Float.isFinite(v) ? v : 1.0f;
    }

    static boolean isAxisCoplanar(EnumFacing face, float[] vx, float[] vy, float[] vz) {
        float[] axisCoords = switch (face.getAxis()) {
            case X -> vx;
            case Y -> vy;
            case Z -> vz;
        };
        float min = axisCoords[0];
        float max = axisCoords[0];
        if (!Float.isFinite(min)) {
            return false;
        }
        for (int i = 1; i < 4; i++) {
            float c = axisCoords[i];
            if (!Float.isFinite(c)) {
                return false;
            }
            if (c < min) min = c;
            if (c > max) max = c;
        }
        return (max - min) <= COPLANAR_AXIS_EPS;
    }

    static FormatLayout resolveLayout(VertexFormat fmt) {
        if (fmt == null) {
            return DEFAULT_LAYOUT;
        }
        if (fmt == DefaultVertexFormats.BLOCK) {
            return BLOCK_FORMAT_LAYOUT;
        }
        if (fmt == DefaultVertexFormats.ITEM) {
            return ITEM_FORMAT_LAYOUT;
        }
        return FORMAT_CACHE.computeIfAbsent(fmt, QuadEncoder::inspectFormat);
    }

    private static FormatLayout resolveLayout(BakedQuad quad, int[] data) {
        VertexFormat fmt = quad.getFormat();
        if (fmt == null) {
            int stride = data.length / 4;
            return stride >= 7 ? DEFAULT_LAYOUT : new FormatLayout(stride, 0, -1, stride >= 5 ? 3 : -1, -1, -1);
        }
        if (fmt == DefaultVertexFormats.BLOCK) {
            return BLOCK_FORMAT_LAYOUT;
        }
        if (fmt == DefaultVertexFormats.ITEM) {
            return ITEM_FORMAT_LAYOUT;
        }
        return FORMAT_CACHE.computeIfAbsent(fmt, QuadEncoder::inspectFormat);
    }

    private static FormatLayout inspectFormat(VertexFormat fmt) {
        int strideInts = Math.max(1, fmt.getSize() / 4);
        int posOff = -1;
        int colorOff = -1;
        int uv0Off = -1;
        int uv2Off = -1;
        int normalOff = -1;
        List<VertexFormatElement> elements = fmt.getElements();
        for (int i = 0, n = elements.size(); i < n; i++) {
            VertexFormatElement e = elements.get(i);
            int byteOff = fmt.getOffset(i);
            if ((byteOff & 3) != 0) {
                continue;
            }
            int intOff = byteOff >>> 2;
            switch (e.getUsage()) {
                case POSITION -> posOff = intOff;
                case COLOR -> colorOff = intOff;
                case UV -> {
                    if (e.getIndex() == 0 && e.getType() == VertexFormatElement.EnumType.FLOAT) {
                        uv0Off = intOff;
                    } else if (e.getIndex() == 1 && e.getType() == VertexFormatElement.EnumType.SHORT) {
                        uv2Off = intOff;
                    }
                }
                case NORMAL -> normalOff = intOff;
                default -> {
                }
            }
        }
        return new FormatLayout(strideInts, posOff, colorOff, uv0Off, uv2Off, normalOff);
    }

    public void encodeQuad(
            RenderPassType pass,
            EnumFacing cullFace,
            BakedQuad quad,
            int localX, int localY, int localZ,
            int tintRgb,
            int blockLight255, int skyLight255,
            float shadeMultiplier
    ) {
        encodeQuad(pass, cullFace, quad, localX, localY, localZ, 0f, 0f, 0f,
                tintRgb, blockLight255, skyLight255, shadeMultiplier, null, null, null);
    }

    public void encodeQuad(
            RenderPassType pass,
            EnumFacing cullFace,
            BakedQuad quad,
            int localX, int localY, int localZ,
            float offsetX, float offsetY, float offsetZ,
            int tintRgb,
            int blockLight255, int skyLight255,
            float shadeMultiplier,
            float[] vertexAo,
            int[] vertexBlockLight,
            int[] vertexSkyLight
    ) {
        encodeQuad(
                pass, cullFace, quad,
                localX, localY, localZ,
                offsetX, offsetY, offsetZ,
                tintRgb, blockLight255, skyLight255,
                shadeMultiplier, vertexAo, vertexBlockLight, vertexSkyLight,
                null
        );
    }

    public void encodeQuad(
            RenderPassType pass,
            EnumFacing cullFace,
            BakedQuad quad,
            int localX, int localY, int localZ,
            float offsetX, float offsetY, float offsetZ,
            int tintRgb,
            int blockLight255, int skyLight255,
            float shadeMultiplier,
            float[] vertexAo,
            int[] vertexBlockLight,
            int[] vertexSkyLight,
            TextureAtlasSprite overrideSprite
    ) {
        encodeQuad(
                pass, cullFace, quad,
                localX, localY, localZ,
                offsetX, offsetY, offsetZ,
                tintRgb, blockLight255, skyLight255,
                shadeMultiplier, vertexAo, vertexBlockLight, vertexSkyLight,
                overrideSprite, false
        );
    }

    private void encodeQuad(
            RenderPassType pass,
            EnumFacing cullFace,
            BakedQuad quad,
            int localX, int localY, int localZ,
            float offsetX, float offsetY, float offsetZ,
            int tintRgb,
            int blockLight255, int skyLight255,
            float shadeMultiplier,
            float[] vertexAo,
            int[] vertexBlockLight,
            int[] vertexSkyLight,
            TextureAtlasSprite overrideSprite,
            boolean emissiveOverlay
    ) {
        int[] data = quad.getVertexData();
        if (data == null || data.length < 12) {
            if (fallback != null) {
                fallback.recordSkippedQuad();
            }
            return;
        }
        FormatLayout layout = resolveLayout(quad, data);
        int strideInts = layout.strideInts();
        if (layout.posIntOffset() < 0 || data.length < strideInts * 4 || layout.posIntOffset() + 2 >= strideInts) {
            if (fallback != null) {
                fallback.recordSkippedQuad();
            }
            return;
        }

        TextureAtlasSprite origSprite = quad.getSprite();
        TextureAtlasSprite activeSprite = overrideSprite != null ? overrideSprite : origSprite;
        if (activeSprite != null && activeSprite.hasAnimationMetadata()) {
            recordSprite(activeSprite);
        }
        boolean remapUv = overrideSprite != null && origSprite != null && overrideSprite != origSprite;
        float origMinU = remapUv ? origSprite.getMinU() : 0.0f;
        float origMinV = remapUv ? origSprite.getMinV() : 0.0f;
        float origSpanU = remapUv ? (origSprite.getMaxU() - origMinU) : 1.0f;
        float origSpanV = remapUv ? (origSprite.getMaxV() - origMinV) : 1.0f;
        float newMinU = remapUv ? overrideSprite.getMinU() : 0.0f;
        float newMinV = remapUv ? overrideSprite.getMinV() : 0.0f;
        float newSpanU = remapUv ? (overrideSprite.getMaxU() - newMinU) : 1.0f;
        float newSpanV = remapUv ? (overrideSprite.getMaxV() - newMinV) : 1.0f;
        if (remapUv && (Math.abs(origSpanU) < 1e-7f || Math.abs(origSpanV) < 1e-7f)) {
            remapUv = false;
        }

        float spMinU = activeSprite != null ? activeSprite.getMinU() : 0.0f;
        float spMaxU = activeSprite != null ? activeSprite.getMaxU() : 0.0f;
        float spMinV = activeSprite != null ? activeSprite.getMinV() : 0.0f;
        float spMaxV = activeSprite != null ? activeSprite.getMaxV() : 0.0f;
        boolean boundToSprite = activeSprite != null && spMaxU > spMinU && spMaxV > spMinV && layout.uv0IntOffset() >= 0;

        EnumFacing face = quad.getFace();
        boolean applyDiffuse = !emissiveOverlay && quad.shouldApplyDiffuseLighting();
        int fnx = face != null ? face.getXOffset() : 0;
        int fny = face != null ? face.getYOffset() : 1;
        int fnz = face != null ? face.getZOffset() : 0;
        float fx = fnx;
        float fy = fny;
        float fz = fnz;
        int fallbackNormalFlags = VertexFormat20B.packNormalAndFlags(fx, fy, fz, applyDiffuse, emissiveOverlay);
        int fullbrightNormalFlags = VertexFormat20B.packNormalAndFlags(fx, fy, fz, false, true);

        float rTint = ((tintRgb >> 16) & 0xFF) / 255.0f;
        float gTint = ((tintRgb >> 8) & 0xFF) / 255.0f;
        float bTint = (tintRgb & 0xFF) / 255.0f;

        MeshLightContext lightCtx = this.lightContext;
        boolean applyExternalLight = !emissiveOverlay && lightCtx.hasPerVertexShading();
        boolean sampleDynSurface = applyExternalLight && lightCtx.hasDynamicSurfaceLight();
        boolean applyRgbTint = applyExternalLight && lightCtx.hasRgbTint();
        int baseX = lightCtx.baseX();
        int baseY = lightCtx.baseY();
        int baseZ = lightCtx.baseZ();

        boolean withinSectionBounds = true;
        boolean hasCustomNormal = false;
        float cx = 0.0f;
        float cy = 0.0f;
        float cz = 0.0f;

        for (int v = 0; v < 4; v++) {
            int base = v * strideInts;
            int pOff = base + layout.posIntOffset();
            float vx = Float.intBitsToFloat(data[pOff]) + localX + offsetX;
            float vy = Float.intBitsToFloat(data[pOff + 1]) + localY + offsetY;
            float vz = Float.intBitsToFloat(data[pOff + 2]) + localZ + offsetZ;
            if (!(vx >= -0.01f && vx <= 16.01f && vy >= -0.01f && vy <= 16.01f && vz >= -0.01f && vz <= 16.01f)) {
                withinSectionBounds = false;
            }
            if (fallback != null && (!(vx >= VertexFormat20B.POS_MIN && vx <= VertexFormat20B.POS_MAX)
                    || !(vy >= VertexFormat20B.POS_MIN && vy <= VertexFormat20B.POS_MAX)
                    || !(vz >= VertexFormat20B.POS_MIN && vz <= VertexFormat20B.POS_MAX))) {
                fallback.recordClampedVertex();
            }

            int rawColor = (!emissiveOverlay && layout.colorIntOffset() >= 0) ? data[base + layout.colorIntOffset()] : 0xFFFFFFFF;
            float u = layout.uv0IntOffset() >= 0 ? Float.intBitsToFloat(data[base + layout.uv0IntOffset()]) : 0.0f;
            float vv = layout.uv0IntOffset() >= 0 ? Float.intBitsToFloat(data[base + layout.uv0IntOffset() + 1]) : 0.0f;
            if (remapUv) {
                u = newMinU + ((u - origMinU) / origSpanU) * newSpanU;
                vv = newMinV + ((vv - origMinV) / origSpanV) * newSpanV;
            }
            if (boundToSprite && (u < spMinU - UV_BOUNDS_EPS || u > spMaxU + UV_BOUNDS_EPS
                    || vv < spMinV - UV_BOUNDS_EPS || vv > spMaxV + UV_BOUNDS_EPS)) {
                boundToSprite = false;
            }

            int bl = vertexBlockLight != null ? vertexBlockLight[v] : blockLight255;
            int sl = vertexSkyLight != null ? vertexSkyLight[v] : skyLight255;
            boolean vertexFullbright = emissiveOverlay;
            if (layout.uv2IntOffset() >= 0) {
                int packedLm = data[base + layout.uv2IntOffset()];
                int lmBl = Math.max(0, Math.min(240, packedLm & 0xFFFF));
                int lmSl = Math.max(0, Math.min(240, (packedLm >>> 16) & 0xFFFF));
                if (lmBl >= 240 && lmSl >= 240) {
                    vertexFullbright = true;
                    bl = 255;
                    sl = 255;
                } else {
                    if (lmBl > 0) {
                        bl = Math.max(bl, (lmBl * 255 + 120) / 240);
                    }
                    if (lmSl > 0) {
                        sl = Math.max(sl, (lmSl * 255 + 120) / 240);
                    }
                }
            }

            float vShade = vertexFullbright ? 1.0f : shadeMultiplier;
            float ao = (vertexFullbright || vertexAo == null) ? 1.0f : vertexAo[v];
            float rMul = rTint * vShade * ao;
            float gMul = gTint * vShade * ao;
            float bMul = bTint * vShade * ao;
            int r = Math.max(0, Math.min(255, Math.round((rawColor & 0xFF) * rMul)));
            int g = Math.max(0, Math.min(255, Math.round(((rawColor >> 8) & 0xFF) * gMul)));
            int b = Math.max(0, Math.min(255, Math.round(((rawColor >> 16) & 0xFF) * bMul)));
            int a = (rawColor >>> 24) & 0xFF;
            int rgba = (r & 0xFF) | ((g & 0xFF) << 8) | ((b & 0xFF) << 16) | ((a & 0xFF) << 24);

            if (applyExternalLight && !vertexFullbright) {
                double wx = baseX + vx;
                double wy = baseY + vy;
                double wz = baseZ + vz;
                if (sampleDynSurface) {
                    float dynLevel = lightCtx.sampleSurfaceLight(wx, wy, wz, fnx, fny, fnz, surfaceLightScratch);
                    int dynBl = Math.max(0, Math.min(255, Math.round(dynLevel * 17.0f)));
                    if (dynBl > bl) {
                        bl = dynBl;
                    }
                }
                if (applyRgbTint) {
                    rgba = lightCtx.tintVertexAbgr(rgba, wx, wy, wz, sampleDynSurface ? surfaceLightScratch : null, bl, sl);
                }
            }

            int nf = vertexFullbright ? fullbrightNormalFlags : fallbackNormalFlags;
            if (layout.normalIntOffset() >= 0) {
                int packedNormal = data[base + layout.normalIntOffset()];
                int nxByte = (byte) (packedNormal & 0xFF);
                int nyByte = (byte) ((packedNormal >> 8) & 0xFF);
                int nzByte = (byte) ((packedNormal >> 16) & 0xFF);
                if (nxByte != 0 || nyByte != 0 || nzByte != 0) {
                    hasCustomNormal = true;
                    int bf = vertexFullbright ? ((-127) & 0xFF) : (applyDiffuse ? 127 : 0);
                    nf = (nxByte & 0xFF) | ((nyByte & 0xFF) << 8) | ((nzByte & 0xFF) << 16) | (bf << 24);
                }
            }

            vxScratch[v] = vx;
            vyScratch[v] = vy;
            vzScratch[v] = vz;
            uScratch[v] = u;
            vScratch[v] = vv;
            rgbaScratch[v] = rgba;
            blScratch[v] = bl;
            slScratch[v] = sl;
            nfScratch[v] = nf;
            cx += vx;
            cy += vy;
            cz += vz;
        }

        EnumFacing bucketFace = (cullFace != null && withinSectionBounds && !hasCustomNormal)
                ? (face != null ? face : cullFace)
                : null;
        if (bucketFace != null && !isAxisCoplanar(bucketFace, vxScratch, vyScratch, vzScratch)) {
            bucketFace = null;
        }
        FacingBucket bucket = pass == RenderPassType.TRANSLUCENT ? FacingBucket.UNASSIGNED : toBucket(bucketFace);
        PassAccumulator acc = passes[pass.ordinal()];
        BucketBuilder bb = acc.buckets[bucket.index];

        boolean flipDiagonal = shouldFlipDiagonal(vertexAo, blScratch, slScratch);
        int startV = flipDiagonal ? 1 : 0;
        if (boundToSprite) {
            int qMinU = VertexFormat20B.quantizeUvMinBound(spMinU, spMaxU);
            int qMaxU = VertexFormat20B.quantizeUvMaxBound(spMinU, spMaxU);
            int qMinV = VertexFormat20B.quantizeUvMinBound(spMinV, spMaxV);
            int qMaxV = VertexFormat20B.quantizeUvMaxBound(spMinV, spMaxV);
            for (int i = 0; i < 4; i++) {
                int v = (startV + i) & 3;
                bb.addVertexQuantizedUv(
                        vxScratch[v], vyScratch[v], vzScratch[v],
                        blScratch[v], slScratch[v], rgbaScratch[v],
                        VertexFormat20B.quantizeUvBounded(uScratch[v], qMinU, qMaxU),
                        VertexFormat20B.quantizeUvBounded(vScratch[v], qMinV, qMaxV),
                        nfScratch[v]
                );
            }
        } else {
            for (int i = 0; i < 4; i++) {
                int v = (startV + i) & 3;
                bb.addVertex(
                        vxScratch[v], vyScratch[v], vzScratch[v],
                        blScratch[v], slScratch[v], rgbaScratch[v],
                        uScratch[v], vScratch[v], nfScratch[v]
                );
            }
        }

        if (acc.trackCentroids) {
            acc.addCentroid(cx * 0.25f, cy * 0.25f, cz * 0.25f);
        }

        if (!emissiveOverlay
                && activeSprite != null
                && AureumMod.getConfig().enableEmissiveTextures
                && EmissiveTexturesManager.getInstance().hasActiveBlockEmissives()) {
            TextureAtlasSprite emissiveSprite = EmissiveTexturesManager.getInstance().getBlockEmissiveSprite(activeSprite);
            if (emissiveSprite != null) {
                float eps = VertexFormat20B.POS_INV_SCALE;
                float epsX = face != null ? face.getXOffset() * eps : 0.0f;
                float epsY = face != null ? face.getYOffset() * eps : 0.0f;
                float epsZ = face != null ? face.getZOffset() * eps : 0.0f;
                RenderPassType emissivePass = resolveEmissivePass(pass);
                encodeQuad(
                        emissivePass,
                        cullFace,
                        quad,
                        localX, localY, localZ,
                        offsetX + epsX, offsetY + epsY, offsetZ + epsZ,
                        0xFFFFFF,
                        255, 255,
                        1.0f,
                        null,
                        null,
                        null,
                        emissiveSprite,
                        true
                );
            }
        }
    }

    public void emitRawQuad(
            RenderPassType pass,
            FacingBucket bucket,
            float x0, float y0, float z0, float u0, float v0,
            float x1, float y1, float z1, float u1, float v1,
            float x2, float y2, float z2, float u2, float v2,
            float x3, float y3, float z3, float u3, float v3,
            int rgbaColor,
            int blockLight255, int skyLight255,
            int normalFlags
    ) {
        emitRawQuad(
                pass, bucket,
                x0, y0, z0, u0, v0,
                x1, y1, z1, u1, v1,
                x2, y2, z2, u2, v2,
                x3, y3, z3, u3, v3,
                rgbaColor, blockLight255, skyLight255, normalFlags,
                null
        );
    }

    public void emitRawQuad(
            RenderPassType pass,
            FacingBucket bucket,
            float x0, float y0, float z0, float u0, float v0,
            float x1, float y1, float z1, float u1, float v1,
            float x2, float y2, float z2, float u2, float v2,
            float x3, float y3, float z3, float u3, float v3,
            int rgbaColor,
            int blockLight255, int skyLight255,
            int normalFlags,
            TextureAtlasSprite sprite
    ) {
        Arrays.fill(rgbaScratch, rgbaColor);
        Arrays.fill(blScratch, blockLight255);
        Arrays.fill(slScratch, skyLight255);
        emitRawQuadInternal(
                pass, bucket,
                x0, y0, z0, u0, v0,
                x1, y1, z1, u1, v1,
                x2, y2, z2, u2, v2,
                x3, y3, z3, u3, v3,
                rgbaScratch, blScratch, slScratch, false,
                normalFlags, sprite
        );
    }

    public void emitRawQuad(
            RenderPassType pass,
            FacingBucket bucket,
            float x0, float y0, float z0, float u0, float v0,
            float x1, float y1, float z1, float u1, float v1,
            float x2, float y2, float z2, float u2, float v2,
            float x3, float y3, float z3, float u3, float v3,
            int[] rgba4,
            int[] blockLight4,
            int[] skyLight4,
            float[] ao4,
            int normalFlags,
            TextureAtlasSprite sprite
    ) {
        for (int i = 0; i < 4; i++) {
            rgbaScratch[i] = (rgba4 != null && i < rgba4.length) ? rgba4[i] : 0xFFFFFFFF;
            blScratch[i] = (blockLight4 != null && i < blockLight4.length) ? blockLight4[i] : 0;
            slScratch[i] = (skyLight4 != null && i < skyLight4.length) ? skyLight4[i] : 0;
        }
        boolean flipDiagonal = shouldFlipDiagonal(ao4, blScratch, slScratch);
        emitRawQuadInternal(
                pass, bucket,
                x0, y0, z0, u0, v0,
                x1, y1, z1, u1, v1,
                x2, y2, z2, u2, v2,
                x3, y3, z3, u3, v3,
                rgbaScratch, blScratch, slScratch, flipDiagonal,
                normalFlags, sprite
        );
    }

    private void emitRawQuadInternal(
            RenderPassType pass,
            FacingBucket bucket,
            float x0, float y0, float z0, float u0, float v0,
            float x1, float y1, float z1, float u1, float v1,
            float x2, float y2, float z2, float u2, float v2,
            float x3, float y3, float z3, float u3, float v3,
            int[] rgba4,
            int[] bl4,
            int[] sl4,
            boolean flipDiagonal,
            int normalFlags,
            TextureAtlasSprite sprite
    ) {
        if (pass == null) {
            return;
        }
        vxScratch[0] = x0; vyScratch[0] = y0; vzScratch[0] = z0; uScratch[0] = u0; vScratch[0] = v0;
        vxScratch[1] = x1; vyScratch[1] = y1; vzScratch[1] = z1; uScratch[1] = u1; vScratch[1] = v1;
        vxScratch[2] = x2; vyScratch[2] = y2; vzScratch[2] = z2; uScratch[2] = u2; vScratch[2] = v2;
        vxScratch[3] = x3; vyScratch[3] = y3; vzScratch[3] = z3; uScratch[3] = u3; vScratch[3] = v3;

        MeshLightContext lightCtx = this.lightContext;
        if (lightCtx.hasPerVertexShading()) {
            boolean sampleDynSurface = lightCtx.hasDynamicSurfaceLight();
            boolean applyRgbTint = lightCtx.hasRgbTint();
            int baseX = lightCtx.baseX();
            int baseY = lightCtx.baseY();
            int baseZ = lightCtx.baseZ();
            int nx = Integer.signum((byte) (normalFlags & 0xFF));
            int ny = Integer.signum((byte) ((normalFlags >> 8) & 0xFF));
            int nz = Integer.signum((byte) ((normalFlags >> 16) & 0xFF));
            for (int v = 0; v < 4; v++) {
                double wx = baseX + vxScratch[v];
                double wy = baseY + vyScratch[v];
                double wz = baseZ + vzScratch[v];
                if (sampleDynSurface) {
                    float dynLevel = lightCtx.sampleSurfaceLight(wx, wy, wz, nx, ny, nz, surfaceLightScratch);
                    int dynBl = Math.max(0, Math.min(255, Math.round(dynLevel * 17.0f)));
                    if (dynBl > bl4[v]) {
                        bl4[v] = dynBl;
                    }
                }
                if (applyRgbTint) {
                    rgba4[v] = lightCtx.tintVertexAbgr(
                            rgba4[v], wx, wy, wz,
                            sampleDynSurface ? surfaceLightScratch : null,
                            bl4[v], sl4[v]
                    );
                }
            }
        }

        FacingBucket targetBucket = (pass == RenderPassType.TRANSLUCENT || bucket == null) ? FacingBucket.UNASSIGNED : bucket;
        PassAccumulator acc = passes[pass.ordinal()];
        BucketBuilder bb = acc.buckets[targetBucket.index];
        int startV = flipDiagonal ? 1 : 0;
        if (sprite != null && sprite.getMaxU() > sprite.getMinU() && sprite.getMaxV() > sprite.getMinV()) {
            int qMinU = VertexFormat20B.quantizeUvMinBound(sprite.getMinU(), sprite.getMaxU());
            int qMaxU = VertexFormat20B.quantizeUvMaxBound(sprite.getMinU(), sprite.getMaxU());
            int qMinV = VertexFormat20B.quantizeUvMinBound(sprite.getMinV(), sprite.getMaxV());
            int qMaxV = VertexFormat20B.quantizeUvMaxBound(sprite.getMinV(), sprite.getMaxV());
            for (int i = 0; i < 4; i++) {
                int v = (startV + i) & 3;
                bb.addVertexQuantizedUv(
                        vxScratch[v], vyScratch[v], vzScratch[v],
                        bl4[v], sl4[v], rgba4[v],
                        VertexFormat20B.quantizeUvBounded(uScratch[v], qMinU, qMaxU),
                        VertexFormat20B.quantizeUvBounded(vScratch[v], qMinV, qMaxV),
                        normalFlags
                );
            }
        } else {
            for (int i = 0; i < 4; i++) {
                int v = (startV + i) & 3;
                bb.addVertex(
                        vxScratch[v], vyScratch[v], vzScratch[v],
                        bl4[v], sl4[v], rgba4[v],
                        uScratch[v], vScratch[v], normalFlags
                );
            }
        }

        if (acc.trackCentroids) {
            acc.addCentroid((x0 + x1 + x2 + x3) * 0.25f, (y0 + y1 + y2 + y3) * 0.25f, (z0 + z1 + z2 + z3) * 0.25f);
        }
    }

    public ChunkRenderBackend.SectionMeshData build(
            OffHeapArenaManager arenaManager,
            int chunkX, int sectionY, int chunkZ,
            long visibilityMask
    ) {
        return build(arenaManager, chunkX, sectionY, chunkZ, visibilityMask, 0);
    }

    public ChunkRenderBackend.SectionMeshData build(
            OffHeapArenaManager arenaManager,
            int chunkX, int sectionY, int chunkZ,
            long visibilityMask,
            int version
    ) {
        ChunkRenderBackend.PassMeshData[] out = new ChunkRenderBackend.PassMeshData[PASS_COUNT];
        int builtPasses = 0;
        try {
            for (int p = 0; p < PASS_COUNT; p++) {
                out[p] = passes[p].finish(arenaManager);
                builtPasses = p + 1;
            }
        } catch (Throwable t) {
            for (int p = 0; p < builtPasses; p++) {
                if (out[p] != null && out[p].vertexBuffer != null) {
                    out[p].vertexBuffer.release();
                }
            }
            throw t;
        }
        int[] spriteIds = animatedSprites.isEmpty() ? null : animatedSprites.toIntArray();
        return new ChunkRenderBackend.SectionMeshData(chunkX, sectionY, chunkZ, out, visibilityMask, version, spriteIds);
    }

    private static final class PassAccumulator {
        final BucketBuilder[] buckets = new BucketBuilder[FacingBucket.COUNT];
        final boolean trackCentroids;
        float[] centroids = new float[0];
        int centroidCount = 0;

        PassAccumulator(boolean trackCentroids) {
            this.trackCentroids = trackCentroids;
            for (int i = 0; i < FacingBucket.COUNT; i++) {
                buckets[i] = new BucketBuilder();
            }
        }

        void reset() {
            for (BucketBuilder b : buckets) {
                b.reset();
            }
            centroidCount = 0;
            if (centroids.length > 49152) {
                centroids = new float[0];
            }
        }

        void addCentroid(float x, float y, float z) {
            int needed = (centroidCount + 1) * 3;
            if (centroids.length < needed) {
                centroids = Arrays.copyOf(centroids, Math.max(48, needed * 2));
            }
            int idx = centroidCount * 3;
            centroids[idx] = x;
            centroids[idx + 1] = y;
            centroids[idx + 2] = z;
            centroidCount++;
        }

        ChunkRenderBackend.PassMeshData finish(OffHeapArenaManager arenaManager) {
            int totalVertices = 0;
            float minX = Float.POSITIVE_INFINITY;
            float minY = Float.POSITIVE_INFINITY;
            float minZ = Float.POSITIVE_INFINITY;
            float maxX = Float.NEGATIVE_INFINITY;
            float maxY = Float.NEGATIVE_INFINITY;
            float maxZ = Float.NEGATIVE_INFINITY;
            for (BucketBuilder b : buckets) {
                if (b.vertexCount > 0) {
                    totalVertices += b.vertexCount;
                    if (b.hasFiniteBounds) {
                        if (b.minX < minX) minX = b.minX;
                        if (b.minY < minY) minY = b.minY;
                        if (b.minZ < minZ) minZ = b.minZ;
                        if (b.maxX > maxX) maxX = b.maxX;
                        if (b.maxY > maxY) maxY = b.maxY;
                        if (b.maxZ > maxZ) maxZ = b.maxZ;
                    }
                }
            }
            if (totalVertices == 0) {
                return ChunkRenderBackend.SectionMeshData.emptyPass();
            }

            int totalBytes = totalVertices * VertexFormat20B.STRIDE;
            OffHeapArenaManager.Buffer buffer = arenaManager.acquire(totalBytes);
            MemorySegment seg = buffer.segment();

            int[] offsets = new int[FacingBucket.COUNT];
            int[] counts = new int[FacingBucket.COUNT];
            int cursorVertices = 0;

            for (int i = 0; i < FacingBucket.COUNT; i++) {
                BucketBuilder b = buckets[i];
                offsets[i] = cursorVertices;
                counts[i] = b.vertexCount;
                if (b.vertexCount > 0) {
                    long bucketBytes = (long) b.vertexCount * VertexFormat20B.STRIDE;
                    MemorySegment.copy(b.segment, 0L, seg, (long) cursorVertices * VertexFormat20B.STRIDE, bucketBytes);
                    cursorVertices += b.vertexCount;
                }
            }
            buffer.setUsedBytes(totalBytes);

            float[] outCentroids = trackCentroids && centroidCount > 0
                    ? Arrays.copyOf(centroids, centroidCount * 3)
                    : null;
            int minPacked = minX <= maxX
                    ? GpuCullMath.packLocalBoundsMin(minX, minY, minZ)
                    : GpuCullMath.DEFAULT_AABB_MIN_PACKED;
            int maxPacked = minX <= maxX
                    ? GpuCullMath.packLocalBoundsMax(maxX, maxY, maxZ)
                    : GpuCullMath.DEFAULT_AABB_MAX_PACKED;
            return new ChunkRenderBackend.PassMeshData(
                    buffer, offsets, counts, totalVertices, outCentroids, minPacked, maxPacked);
        }
    }

    private static final class BucketBuilder {
        private static final int INITIAL_BYTES = INITIAL_BUCKET_QUADS * 4 * VertexFormat20B.STRIDE;
        private static final int SHRINK_THRESHOLD_BYTES = SHRINK_THRESHOLD_VERTICES * VertexFormat20B.STRIDE;

        byte[] data = new byte[INITIAL_BYTES];
        MemorySegment segment = MemorySegment.ofArray(data);
        int vertexCount = 0;
        float minX = Float.POSITIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY;
        float minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY;
        float maxY = Float.NEGATIVE_INFINITY;
        float maxZ = Float.NEGATIVE_INFINITY;
        boolean hasFiniteBounds = false;

        void reset() {
            vertexCount = 0;
            minX = Float.POSITIVE_INFINITY;
            minY = Float.POSITIVE_INFINITY;
            minZ = Float.POSITIVE_INFINITY;
            maxX = Float.NEGATIVE_INFINITY;
            maxY = Float.NEGATIVE_INFINITY;
            maxZ = Float.NEGATIVE_INFINITY;
            hasFiniteBounds = false;
            if (data.length > SHRINK_THRESHOLD_BYTES) {
                data = new byte[INITIAL_BYTES];
                segment = MemorySegment.ofArray(data);
            }
        }

        private void ensureCapacityForOneVertex() {
            int required = (vertexCount + 1) * VertexFormat20B.STRIDE;
            if (required > data.length) {
                int newCap = Math.max(required, data.length << 1);
                data = Arrays.copyOf(data, newCap);
                segment = MemorySegment.ofArray(data);
            }
        }

        private void expandBounds(float x, float y, float z) {
            float sx = VertexFormat20B.decodePos(VertexFormat20B.quantizePos(x));
            float sy = VertexFormat20B.decodePos(VertexFormat20B.quantizePos(y));
            float sz = VertexFormat20B.decodePos(VertexFormat20B.quantizePos(z));
            hasFiniteBounds = true;
            if (sx < minX) minX = sx;
            if (sy < minY) minY = sy;
            if (sz < minZ) minZ = sz;
            if (sx > maxX) maxX = sx;
            if (sy > maxY) maxY = sy;
            if (sz > maxZ) maxZ = sz;
        }

        void addVertex(float x, float y, float z, int bl, int sl, int rgba, float u, float v, int nf) {
            ensureCapacityForOneVertex();
            expandBounds(x, y, z);
            VertexFormat20B.writeVertex(
                    segment, (long) vertexCount * VertexFormat20B.STRIDE,
                    x, y, z, bl, sl, rgba, u, v, nf
            );
            vertexCount++;
        }

        void addVertexQuantizedUv(float x, float y, float z, int bl, int sl, int rgba, int qU, int qV, int nf) {
            ensureCapacityForOneVertex();
            expandBounds(x, y, z);
            VertexFormat20B.writeVertexQuantizedUv(
                    segment, (long) vertexCount * VertexFormat20B.STRIDE,
                    x, y, z, bl, sl, rgba, qU, qV, nf
            );
            vertexCount++;
        }
    }
}
