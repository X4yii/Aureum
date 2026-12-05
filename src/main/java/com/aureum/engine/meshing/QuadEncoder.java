package com.aureum.engine.meshing;

import com.aureum.AureumMod;
import com.aureum.core.memory.OffHeapArenaManager;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.engine.backend.RenderPassType;
import com.aureum.engine.pipeline.CompatibilityFallback;
import com.aureum.features.animations.SmartAnimationTracker;
import com.aureum.features.emissive.EmissiveTexturesManager;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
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
    private static final ConcurrentHashMap<VertexFormat, FormatLayout> FORMAT_CACHE = new ConcurrentHashMap<>(16);
    private static final FormatLayout DEFAULT_LAYOUT = new FormatLayout(7, 0, 3, 4, -1, -1);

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
    private CompatibilityFallback fallback;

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

    static FormatLayout resolveLayout(VertexFormat fmt) {
        if (fmt == null) {
            return DEFAULT_LAYOUT;
        }
        return FORMAT_CACHE.computeIfAbsent(fmt, QuadEncoder::inspectFormat);
    }

    private static FormatLayout resolveLayout(BakedQuad quad, int[] data) {
        VertexFormat fmt = quad.getFormat();
        if (fmt == null) {
            int stride = data.length / 4;
            return stride >= 7 ? DEFAULT_LAYOUT : new FormatLayout(stride, 0, -1, stride >= 5 ? 3 : -1, -1, -1);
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

        EnumFacing face = quad.getFace();
        boolean applyDiffuse = !emissiveOverlay && quad.shouldApplyDiffuseLighting();
        int fallbackNormalFlags = VertexFormat20B.packNormalAndFlags(
                face != null ? face.getXOffset() : 0.0f,
                face != null ? face.getYOffset() : 1.0f,
                face != null ? face.getZOffset() : 0.0f,
                applyDiffuse,
                emissiveOverlay
        );

        float rMul = ((tintRgb >> 16) & 0xFF) / 255.0f * shadeMultiplier;
        float gMul = ((tintRgb >> 8) & 0xFF) / 255.0f * shadeMultiplier;
        float bMul = (tintRgb & 0xFF) / 255.0f * shadeMultiplier;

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
            if (vx < -0.01f || vx > 16.01f || vy < -0.01f || vy > 16.01f || vz < -0.01f || vz > 16.01f) {
                withinSectionBounds = false;
            }
            if (fallback != null && (vx < VertexFormat20B.POS_MIN || vx > VertexFormat20B.POS_MAX
                    || vy < VertexFormat20B.POS_MIN || vy > VertexFormat20B.POS_MAX
                    || vz < VertexFormat20B.POS_MIN || vz > VertexFormat20B.POS_MAX)) {
                fallback.recordClampedVertex();
            }

            int rawColor = (!emissiveOverlay && layout.colorIntOffset() >= 0) ? data[base + layout.colorIntOffset()] : 0xFFFFFFFF;
            float u = layout.uv0IntOffset() >= 0 ? Float.intBitsToFloat(data[base + layout.uv0IntOffset()]) : 0.0f;
            float vv = layout.uv0IntOffset() >= 0 ? Float.intBitsToFloat(data[base + layout.uv0IntOffset() + 1]) : 0.0f;
            if (remapUv) {
                u = newMinU + ((u - origMinU) / origSpanU) * newSpanU;
                vv = newMinV + ((vv - origMinV) / origSpanV) * newSpanV;
            }

            float ao = vertexAo != null ? vertexAo[v] : 1.0f;
            int r = Math.max(0, Math.min(255, Math.round((rawColor & 0xFF) * rMul * ao)));
            int g = Math.max(0, Math.min(255, Math.round(((rawColor >> 8) & 0xFF) * gMul * ao)));
            int b = Math.max(0, Math.min(255, Math.round(((rawColor >> 16) & 0xFF) * bMul * ao)));
            int a = (rawColor >>> 24) & 0xFF;
            int rgba = (r & 0xFF) | ((g & 0xFF) << 8) | ((b & 0xFF) << 16) | ((a & 0xFF) << 24);

            int bl = vertexBlockLight != null ? vertexBlockLight[v] : blockLight255;
            int sl = vertexSkyLight != null ? vertexSkyLight[v] : skyLight255;
            if (layout.uv2IntOffset() >= 0) {
                int packedLm = data[base + layout.uv2IntOffset()];
                int lmBl = Math.max(0, Math.min(240, packedLm & 0xFFFF));
                int lmSl = Math.max(0, Math.min(240, (packedLm >>> 16) & 0xFFFF));
                if (lmBl > 0) {
                    bl = Math.max(bl, (lmBl * 255 + 120) / 240);
                }
                if (lmSl > 0) {
                    sl = Math.max(sl, (lmSl * 255 + 120) / 240);
                }
            }

            int nf = fallbackNormalFlags;
            if (layout.normalIntOffset() >= 0) {
                int packedNormal = data[base + layout.normalIntOffset()];
                int nxByte = (byte) (packedNormal & 0xFF);
                int nyByte = (byte) ((packedNormal >> 8) & 0xFF);
                int nzByte = (byte) ((packedNormal >> 16) & 0xFF);
                if (nxByte != 0 || nyByte != 0 || nzByte != 0) {
                    hasCustomNormal = true;
                    int bf = emissiveOverlay ? ((-127) & 0xFF) : (applyDiffuse ? 127 : 0);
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
        FacingBucket bucket = pass == RenderPassType.TRANSLUCENT ? FacingBucket.UNASSIGNED : toBucket(bucketFace);
        PassAccumulator acc = passes[pass.ordinal()];
        BucketBuilder bb = acc.buckets[bucket.index];

        boolean flipDiagonal = vertexAo != null && (vertexAo[0] + vertexAo[2] < vertexAo[1] + vertexAo[3]);
        int startV = flipDiagonal ? 1 : 0;
        for (int i = 0; i < 4; i++) {
            int v = (startV + i) & 3;
            bb.addVertex(
                    vxScratch[v], vyScratch[v], vzScratch[v],
                    blScratch[v], slScratch[v], rgbaScratch[v],
                    uScratch[v], vScratch[v], nfScratch[v]
            );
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
        FacingBucket targetBucket = pass == RenderPassType.TRANSLUCENT ? FacingBucket.UNASSIGNED : bucket;
        PassAccumulator acc = passes[pass.ordinal()];
        BucketBuilder bb = acc.buckets[targetBucket.index];
        bb.addVertex(x0, y0, z0, blockLight255, skyLight255, rgbaColor, u0, v0, normalFlags);
        bb.addVertex(x1, y1, z1, blockLight255, skyLight255, rgbaColor, u1, v1, normalFlags);
        bb.addVertex(x2, y2, z2, blockLight255, skyLight255, rgbaColor, u2, v2, normalFlags);
        bb.addVertex(x3, y3, z3, blockLight255, skyLight255, rgbaColor, u3, v3, normalFlags);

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
            for (BucketBuilder b : buckets) {
                totalVertices += b.vertexCount;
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
            return new ChunkRenderBackend.PassMeshData(buffer, offsets, counts, totalVertices, outCentroids);
        }
    }

    private static final class BucketBuilder {
        private static final int INITIAL_BYTES = INITIAL_BUCKET_QUADS * 4 * VertexFormat20B.STRIDE;
        private static final int SHRINK_THRESHOLD_BYTES = SHRINK_THRESHOLD_VERTICES * VertexFormat20B.STRIDE;

        byte[] data = new byte[INITIAL_BYTES];
        MemorySegment segment = MemorySegment.ofArray(data);
        int vertexCount = 0;

        void reset() {
            vertexCount = 0;
            if (data.length > SHRINK_THRESHOLD_BYTES) {
                data = new byte[INITIAL_BYTES];
                segment = MemorySegment.ofArray(data);
            }
        }

        void addVertex(
                float vx, float vy, float vz,
                int bl, int sl, int rgba,
                float tu, float tv, int nf
        ) {
            int byteOff = vertexCount * VertexFormat20B.STRIDE;
            if (byteOff + VertexFormat20B.STRIDE > data.length) {
                int nextBytes = Math.max(data.length * 2, byteOff + VertexFormat20B.STRIDE);
                data = Arrays.copyOf(data, nextBytes);
                segment = MemorySegment.ofArray(data);
            }
            VertexFormat20B.writeVertex(segment, byteOff, vx, vy, vz, bl, sl, rgba, tu, tv, nf);
            vertexCount++;
        }
    }
}
