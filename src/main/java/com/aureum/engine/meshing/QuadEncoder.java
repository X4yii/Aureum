package com.aureum.engine.meshing;

import com.aureum.core.memory.OffHeapArenaManager;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.engine.backend.RenderPassType;
import com.aureum.engine.pipeline.CompatibilityFallback;
import com.aureum.features.animations.SmartAnimationTracker;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;

import java.lang.foreign.MemorySegment;
import java.util.Arrays;

public final class QuadEncoder {
    private static final int PASS_COUNT = RenderPassType.values().length;
    private static final int INITIAL_BUCKET_QUADS = 64;
    private static final int SHRINK_THRESHOLD_VERTICES = 65536;

    private final PassAccumulator[] passes = new PassAccumulator[PASS_COUNT];
    private final IntOpenHashSet animatedSprites = new IntOpenHashSet(16);
    private CompatibilityFallback fallback;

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
        return switch (layer) {
            case SOLID -> RenderPassType.SOLID;
            case CUTOUT_MIPPED -> RenderPassType.CUTOUT_MIPPED;
            case CUTOUT -> RenderPassType.CUTOUT;
            case TRANSLUCENT -> RenderPassType.TRANSLUCENT;
        };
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
        int[] data = quad.getVertexData();
        if (data == null || data.length < 28) {
            if (fallback != null) {
                fallback.recordSkippedQuad();
            }
            return;
        }
        int strideInts = data.length / 4;
        TextureAtlasSprite sprite = quad.getSprite();
        if (sprite != null && sprite.hasAnimationMetadata()) {
            recordSprite(sprite);
        }
        EnumFacing face = quad.getFace();
        EnumFacing bucketFace = cullFace != null ? (face != null ? face : cullFace) : null;
        FacingBucket bucket = pass == RenderPassType.TRANSLUCENT ? FacingBucket.UNASSIGNED : toBucket(bucketFace);
        PassAccumulator acc = passes[pass.ordinal()];
        BucketBuilder bb = acc.buckets[bucket.index];

        float rMul = ((tintRgb >> 16) & 0xFF) / 255.0f * shadeMultiplier;
        float gMul = ((tintRgb >> 8) & 0xFF) / 255.0f * shadeMultiplier;
        float bMul = (tintRgb & 0xFF) / 255.0f * shadeMultiplier;

        int normalFlags = VertexFormat20B.packNormalAndFlags(
                face != null ? face.getXOffset() : 0.0f,
                face != null ? face.getYOffset() : 1.0f,
                face != null ? face.getZOffset() : 0.0f,
                quad.shouldApplyDiffuseLighting()
        );

        float cx = 0.0f;
        float cy = 0.0f;
        float cz = 0.0f;

        for (int v = 0; v < 4; v++) {
            int base = v * strideInts;
            float vx = Float.intBitsToFloat(data[base]) + localX + offsetX;
            float vy = Float.intBitsToFloat(data[base + 1]) + localY + offsetY;
            float vz = Float.intBitsToFloat(data[base + 2]) + localZ + offsetZ;
            if (fallback != null && (vx < VertexFormat20B.POS_MIN || vx > VertexFormat20B.POS_MAX
                    || vy < VertexFormat20B.POS_MIN || vy > VertexFormat20B.POS_MAX
                    || vz < VertexFormat20B.POS_MIN || vz > VertexFormat20B.POS_MAX)) {
                fallback.recordClampedVertex();
            }
            int rawColor = data[base + 3];
            float u = Float.intBitsToFloat(data[base + 4]);
            float vv = Float.intBitsToFloat(data[base + 5]);

            float ao = vertexAo != null ? vertexAo[v] : 1.0f;
            int r = Math.min(255, Math.round((rawColor & 0xFF) * rMul * ao));
            int g = Math.min(255, Math.round(((rawColor >> 8) & 0xFF) * gMul * ao));
            int b = Math.min(255, Math.round(((rawColor >> 16) & 0xFF) * bMul * ao));
            int a = (rawColor >>> 24) & 0xFF;
            int rgba = (r & 0xFF) | ((g & 0xFF) << 8) | ((b & 0xFF) << 16) | ((a & 0xFF) << 24);

            int bl = vertexBlockLight != null ? vertexBlockLight[v] : blockLight255;
            int sl = vertexSkyLight != null ? vertexSkyLight[v] : skyLight255;
            bb.addVertex(vx, vy, vz, bl, sl, rgba, u, vv, normalFlags);
            cx += vx;
            cy += vy;
            cz += vz;
        }

        if (acc.trackCentroids) {
            acc.addCentroid(cx * 0.25f, cy * 0.25f, cz * 0.25f);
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
        for (int p = 0; p < PASS_COUNT; p++) {
            out[p] = passes[p].finish(arenaManager);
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
