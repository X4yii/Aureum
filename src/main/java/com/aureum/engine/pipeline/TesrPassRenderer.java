package com.aureum.engine.pipeline;

import com.aureum.AureumMod;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.DestroyBlockProgress;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.Chunk;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class TesrPassRenderer {
    private static final class TesrClassCacheEntry {
        final TileEntitySpecialRenderer<TileEntity> renderer;

        TesrClassCacheEntry(TileEntitySpecialRenderer<TileEntity> renderer) {
            this.renderer = renderer;
        }
    }

    private static final TesrClassCacheEntry NO_TESR = new TesrClassCacheEntry(null);

    private final FastTesrBatcher fastTesrBatcher = new FastTesrBatcher();
    private final Long2IntOpenHashMap damagedStages = new Long2IntOpenHashMap(16);
    private final List<TileEntity> pass1TileEntities = new ArrayList<>(16);
    private final ReferenceOpenHashSet<TileEntity> globalTesrScratch = new ReferenceOpenHashSet<>(32);
    private final ReferenceOpenHashSet<TileEntity> trackedGlobalTesrs = new ReferenceOpenHashSet<>(32);
    private final ReferenceOpenHashSet<TileEntity> trackedOversizedTesrs = new ReferenceOpenHashSet<>(32);
    private final IdentityHashMap<Class<?>, TesrClassCacheEntry> tesrClassCache = new IdentityHashMap<>(64);
    private final Set<Class<?>> warnedTesrClasses = Collections.newSetFromMap(new IdentityHashMap<>());
    private final List<TileEntity> damagedTesrs = new ArrayList<>(8);

    public TesrPassRenderer() {
        damagedStages.defaultReturnValue(-1);
    }

    public int getTrackedGlobalTesrCount() {
        return trackedGlobalTesrs.size();
    }

    public int getTrackedOversizedTesrCount() {
        return trackedOversizedTesrs.size();
    }

    public boolean hasPass1TileEntities() {
        return !pass1TileEntities.isEmpty();
    }

    public void clearPass1TileEntities() {
        pass1TileEntities.clear();
    }

    public void reset() {
        damagedStages.clear();
        pass1TileEntities.clear();
        globalTesrScratch.clear();
        trackedGlobalTesrs.clear();
        trackedOversizedTesrs.clear();
        tesrClassCache.clear();
        damagedTesrs.clear();
    }

    public void clearFrameScratch() {
        globalTesrScratch.clear();
        damagedTesrs.clear();
    }

    public void onChunkLoaded(WorldClient world, int chunkX, int chunkZ) {
        if (world == null || world.getChunkProvider() == null) {
            return;
        }
        Chunk chunk = world.getChunkProvider().getLoadedChunk(chunkX, chunkZ);
        if (chunk == null || chunk.isEmpty() || chunk.getTileEntityMap().isEmpty()) {
            return;
        }
        TileEntityRendererDispatcher dispatcher = TileEntityRendererDispatcher.instance;
        if (dispatcher == null) {
            return;
        }
        for (TileEntity te : chunk.getTileEntityMap().values()) {
            if (te == null || te.isInvalid()) {
                continue;
            }
            TileEntitySpecialRenderer<TileEntity> renderer = resolveCachedRenderer(dispatcher, te);
            if (renderer == null) {
                continue;
            }
            if (isGlobalTesr(te, renderer)) {
                trackedGlobalTesrs.add(te);
            } else if (isOversizedTesr(te)) {
                trackedOversizedTesrs.add(te);
            }
        }
    }

    public static boolean isOversizedTesr(TileEntity te) {
        if (te == null) {
            return false;
        }
        AxisAlignedBB box = te.getRenderBoundingBox();
        if (box == null) {
            return false;
        }
        if (box == TileEntity.INFINITE_EXTENT_AABB) {
            return true;
        }
        BlockPos pos = te.getPos();
        if (pos == null) {
            return false;
        }
        long secMinX = ((long) (pos.getX() >> 4)) << 4;
        long secMinY = ((long) (pos.getY() >> 4)) << 4;
        long secMinZ = ((long) (pos.getZ() >> 4)) << 4;
        return box.minX < secMinX || box.maxX > secMinX + 16L
                || box.minY < secMinY || box.maxY > secMinY + 16L
                || box.minZ < secMinZ || box.maxZ > secMinZ + 16L;
    }

    public static boolean isGlobalTesr(TileEntity te, TileEntitySpecialRenderer<TileEntity> renderer) {
        if (te == null || renderer == null) {
            return false;
        }
        return renderer.isGlobalRenderer(te)
                || te.getRenderBoundingBox() == TileEntity.INFINITE_EXTENT_AABB;
    }

    public void collectDamagedBlocks(WorldClient world, Map<Integer, DestroyBlockProgress> damagedBlocks) {
        damagedStages.clear();
        if (damagedBlocks == null || damagedBlocks.isEmpty()) {
            return;
        }
        for (DestroyBlockProgress progress : damagedBlocks.values()) {
            if (progress == null || progress.getPosition() == null) {
                continue;
            }
            BlockPos pos = progress.getPosition();
            int stage = progress.getPartialBlockDamage();
            if (stage < 0 || stage > 9) {
                continue;
            }
            recordDamagedStage(pos.toLong(), stage);
            if (world != null && world.isBlockLoaded(pos, false)) {
                TileEntity te = world.getTileEntity(pos);
                if (te instanceof TileEntityChest chest) {
                    chest.checkForAdjacentChests();
                    if (chest.adjacentChestXNeg != null && chest.adjacentChestXNeg.getPos() != null) {
                        recordDamagedStage(chest.adjacentChestXNeg.getPos().toLong(), stage);
                    }
                    if (chest.adjacentChestZNeg != null && chest.adjacentChestZNeg.getPos() != null) {
                        recordDamagedStage(chest.adjacentChestZNeg.getPos().toLong(), stage);
                    }
                }
            }
        }
    }

    public int getDamagedStageForPos(BlockPos pos) {
        return pos == null ? -1 : damagedStages.get(pos.toLong());
    }

    public record RenderResult(boolean glLightingReady, boolean fastTesrFlushed) {
    }

    public RenderResult renderPass(
            Minecraft mc,
            WorldClient world,
            ICamera camera,
            double camX, double camY, double camZ,
            int pass,
            float partialTicks,
            boolean batching,
            boolean glLightingReady,
            Set<TileEntity> globalTileEntities,
            Chunk[] visibleChunks,
            int[] visibleMasks,
            int visibleChunkCount
    ) {
        fastTesrBatcher.beginPass();
        globalTesrScratch.clear();
        damagedTesrs.clear();

        TileEntityRendererDispatcher teDispatcher = TileEntityRendererDispatcher.instance;
        int baseTesrMvDepth = GL11.glGetInteger(GL11.GL_MODELVIEW_STACK_DEPTH);
        boolean lightingReady = glLightingReady;

        if (pass == 0) {
            if (globalTileEntities != null) {
                synchronized (globalTileEntities) {
                    for (TileEntity te : globalTileEntities) {
                        if (te != null && !te.isInvalid()) {
                            globalTesrScratch.add(te);
                        }
                    }
                }
            }
            pruneAndCollectTrackedTesrs(world, trackedGlobalTesrs, globalTesrScratch);
            pruneAndCollectTrackedTesrs(world, trackedOversizedTesrs, globalTesrScratch);

            for (int ci = 0; ci < visibleChunkCount; ci++) {
                Chunk chunk = visibleChunks[ci];
                int syMask = visibleMasks[ci];
                for (TileEntity te : chunk.getTileEntityMap().values()) {
                    if (te == null || te.isInvalid()) {
                        continue;
                    }
                    TileEntitySpecialRenderer<TileEntity> renderer = resolveCachedRenderer(teDispatcher, te);
                    if (renderer == null) {
                        continue;
                    }
                    if (isGlobalTesr(te, renderer)) {
                        trackedGlobalTesrs.add(te);
                        globalTesrScratch.add(te);
                        continue;
                    }
                    if (isOversizedTesr(te)) {
                        trackedOversizedTesrs.add(te);
                        globalTesrScratch.add(te);
                        continue;
                    }
                    int sy = te.getPos().getY() >> 4;
                    boolean sectionVisible = sy >= 0 && sy < 16 && (syMask & (1 << sy)) != 0;
                    if (!sectionVisible || globalTesrScratch.contains(te)) {
                        continue;
                    }
                    if (te.shouldRenderInPass(1)) {
                        pass1TileEntities.add(te);
                    }
                    if (!lightingReady) {
                        mc.entityRenderer.enableLightmap();
                        RenderHelper.enableStandardItemLighting();
                        lightingReady = true;
                    }
                    renderOrQueueTesr(te, renderer, camera, camX, camY, camZ, pass, partialTicks, batching, false, baseTesrMvDepth);
                }
            }

            for (TileEntity te : globalTesrScratch) {
                TileEntitySpecialRenderer<TileEntity> renderer = resolveCachedRenderer(teDispatcher, te);
                if (renderer != null) {
                    if (te.shouldRenderInPass(1)) {
                        pass1TileEntities.add(te);
                    }
                    if (!lightingReady) {
                        mc.entityRenderer.enableLightmap();
                        RenderHelper.enableStandardItemLighting();
                        lightingReady = true;
                    }
                    renderOrQueueTesr(te, renderer, camera, camX, camY, camZ, pass, partialTicks, batching, true, baseTesrMvDepth);
                }
            }
        } else {
            for (int i = 0, n = pass1TileEntities.size(); i < n; i++) {
                TileEntity te = pass1TileEntities.get(i);
                if (te != null && !te.isInvalid()) {
                    TileEntitySpecialRenderer<TileEntity> renderer = resolveCachedRenderer(teDispatcher, te);
                    if (renderer != null) {
                        if (!lightingReady) {
                            mc.entityRenderer.enableLightmap();
                            RenderHelper.enableStandardItemLighting();
                            lightingReady = true;
                        }
                        renderOrQueueTesr(te, renderer, camera, camX, camY, camZ, pass, partialTicks, batching, true, baseTesrMvDepth);
                    }
                }
            }
        }

        boolean fastTesrFlushed = false;
        if (batching && lightingReady) {
            fastTesrBatcher.flush(world, camX, camY, camZ, partialTicks, pass);
            fastTesrFlushed = fastTesrBatcher.getLastBatchedCount() > 0;
        }

        if (pass == 0 && !damagedTesrs.isEmpty()) {
            renderDamagedTesrOverlay(partialTicks, baseTesrMvDepth);
        }
        return new RenderResult(lightingReady, fastTesrFlushed);
    }

    private TileEntitySpecialRenderer<TileEntity> resolveCachedRenderer(
            TileEntityRendererDispatcher dispatcher,
            TileEntity te
    ) {
        Class<?> cls = te.getClass();
        TesrClassCacheEntry entry = tesrClassCache.get(cls);
        if (entry != null) {
            return entry.renderer;
        }
        TileEntitySpecialRenderer<TileEntity> renderer = dispatcher.getRenderer(te);
        tesrClassCache.put(cls, renderer != null ? new TesrClassCacheEntry(renderer) : NO_TESR);
        return renderer;
    }

    private void recordDamagedStage(long key, int stage) {
        if (stage > damagedStages.get(key)) {
            damagedStages.put(key, stage);
        }
    }

    private static void pruneAndCollectTrackedTesrs(
            WorldClient world,
            ReferenceOpenHashSet<TileEntity> tracked,
            ReferenceOpenHashSet<TileEntity> out
    ) {
        if (tracked.isEmpty()) {
            return;
        }
        var it = tracked.iterator();
        while (it.hasNext()) {
            TileEntity te = it.next();
            if (te == null || te.isInvalid() || te.getWorld() != world || !world.isBlockLoaded(te.getPos(), false)) {
                it.remove();
            } else {
                out.add(te);
            }
        }
    }

    private void renderOrQueueTesr(
            TileEntity te,
            TileEntitySpecialRenderer<TileEntity> renderer,
            ICamera camera,
            double camX, double camY, double camZ,
            int pass,
            float partialTicks,
            boolean batching,
            boolean needsLoadCheck,
            int baseMvDepth
    ) {
        if (!te.shouldRenderInPass(pass)
                || te.getDistanceSq(camX, camY, camZ) >= te.getMaxRenderDistanceSquared()) {
            return;
        }
        AxisAlignedBB renderBox = te.getRenderBoundingBox();
        if (renderBox != TileEntity.INFINITE_EXTENT_AABB && !camera.isBoundingBoxInFrustum(renderBox)) {
            return;
        }
        if (pass == 0 && !damagedStages.isEmpty() && te.canRenderBreaking() && damagedStages.get(te.getPos().toLong()) >= 0) {
            damagedTesrs.add(te);
        }
        if (!batching || !fastTesrBatcher.tryEnqueue(te, renderer, needsLoadCheck)) {
            try {
                TileEntityRendererDispatcher.instance.render(te, partialTicks, -1);
            } catch (Throwable t) {
                if (t instanceof OutOfMemoryError oom) {
                    throw oom;
                }
                EntityBatchRenderer.restoreModelViewStackDepth(baseMvDepth);
                if (warnedTesrClasses.add(te.getClass())) {
                    AureumMod.LOGGER.warn("TESR {} threw during pass; isolating tile entity.", te.getClass().getName(), t);
                }
            }
        }
    }

    private void renderDamagedTesrOverlay(float partialTicks, int baseMvDepth) {
        GlStateManager.tryBlendFuncSeparate(
                GlStateManager.SourceFactor.DST_COLOR,
                GlStateManager.DestFactor.SRC_COLOR,
                GlStateManager.SourceFactor.ONE,
                GlStateManager.DestFactor.ZERO
        );
        GlStateManager.enableBlend();
        GlStateManager.color(1.0f, 1.0f, 1.0f, 0.5f);
        GlStateManager.doPolygonOffset(-3.0f, -3.0f);
        GlStateManager.enablePolygonOffset();
        GlStateManager.alphaFunc(GL11.GL_GREATER, 0.1f);
        GlStateManager.enableAlpha();
        GlStateManager.pushMatrix();
        try {
            int pushedDepth = baseMvDepth + 1;
            for (int i = 0, n = damagedTesrs.size(); i < n; i++) {
                TileEntity te = damagedTesrs.get(i);
                int stage = damagedStages.get(te.getPos().toLong());
                if (stage >= 0 && stage <= 9) {
                    try {
                        TileEntityRendererDispatcher.instance.render(te, partialTicks, stage);
                    } catch (Throwable t) {
                        if (t instanceof OutOfMemoryError oom) {
                            throw oom;
                        }
                        EntityBatchRenderer.restoreModelViewStackDepth(pushedDepth);
                        if (warnedTesrClasses.add(te.getClass())) {
                            AureumMod.LOGGER.warn("Damaged TESR overlay {} threw; isolating tile entity.", te.getClass().getName(), t);
                        }
                    }
                }
            }
        } finally {
            GlStateManager.disableAlpha();
            GlStateManager.doPolygonOffset(0.0f, 0.0f);
            GlStateManager.disablePolygonOffset();
            GlStateManager.enableAlpha();
            GlStateManager.depthMask(true);
            GlStateManager.popMatrix();
            GlStateManager.disableBlend();
        }
    }
}
