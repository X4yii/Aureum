package com.aureum.engine;

import com.aureum.AureumMod;
import com.aureum.config.ProfileManager;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.engine.backend.RenderPassType;
import com.aureum.engine.backend.gl45.GL45MDIBackend;
import com.aureum.engine.culling.FrustumCuller;
import com.aureum.engine.culling.GraphVisibilityCuller;
import com.aureum.engine.meshing.ChunkMeshingPipeline;
import com.aureum.engine.meshing.QuadEncoder;
import com.aureum.engine.pipeline.CompatibilityFallback;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.ClassInheritanceMultiMap;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.client.MinecraftForgeClient;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Set;

public final class AureumWorldRenderer {
    private static final AureumWorldRenderer INSTANCE = new AureumWorldRenderer();
    private static final long UPLOAD_BUDGET_NS = 2_500_000L;
    private static final long CAPTURE_BUDGET_NS = 1_500_000L;

    private final CompatibilityFallback fallback = new CompatibilityFallback();
    private final FrustumCuller frustumCuller = new FrustumCuller();
    private final GraphVisibilityCuller visibilityCuller = new GraphVisibilityCuller();
    private final LongOpenHashSet scheduledSections = new LongOpenHashSet(4096);
    private final LongOpenHashSet dirtySections = new LongOpenHashSet(512);
    private final Long2IntOpenHashMap sectionVersions = new Long2IntOpenHashMap(4096);
    private final LongArrayList visibleSectionKeys = new LongArrayList(2048);
    private final LongArrayList evictedKeysScratch = new LongArrayList(256);

    private final FloatBuffer projBuf = ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final FloatBuffer mvBuf = ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final FloatBuffer fogColorBuf = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final float[] mvpMatrix = new float[16];

    private GL45MDIBackend backend;
    private ChunkMeshingPipeline meshingPipeline;
    private WorldClient activeWorld;
    private CameraState lastCamera;
    private double lastCullX = Double.NaN, lastCullY = Double.NaN, lastCullZ = Double.NaN;
    private float lastCullYaw = Float.NaN, lastCullPitch = Float.NaN;
    private float lastProj0 = Float.NaN, lastProj5 = Float.NaN;
    private int lastRenderDistance = -1;
    private int globalVersionCounter = 0;
    private int dirtyRetryCooldown = 0;
    private boolean cullingDirty = true;
    private boolean pendingCapturesRemain = true;
    private boolean active = false;

    private AureumWorldRenderer() {
        sectionVersions.defaultReturnValue(0);
    }

    public static AureumWorldRenderer getInstance() {
        return INSTANCE;
    }

    public boolean isActive() {
        return active && backend != null && meshingPipeline != null;
    }

    public void onWorldChanged(WorldClient newWorld) {
        shutdown();
        this.activeWorld = newWorld;
        if (newWorld == null || !AureumMod.getConfig().enableChunkRenderer) {
            return;
        }
        ProfileManager.ResolvedProfile profile = AureumMod.getResolvedProfile();
        if (profile == null || !profile.modernBackendActive()) {
            AureumMod.LOGGER.info("Aureum GL 4.5 MDI not active on this GPU; keeping vanilla chunk renderer until GL33 backend.");
            return;
        }

        try {
            this.backend = new GL45MDIBackend();
            this.backend.setVramBudgetMb(profile.vramBudgetMb());
            this.backend.initialize();
            this.meshingPipeline = new ChunkMeshingPipeline(
                    AureumMod.getOffHeapArenaManager(),
                    fallback,
                    profile.meshingThreads()
            );
            this.fallback.resetStats();
            this.scheduledSections.clear();
            this.dirtySections.clear();
            this.sectionVersions.clear();
            this.visibleSectionKeys.clear();
            this.visibilityCuller.invalidateCache();
            this.cullingDirty = true;
            this.pendingCapturesRemain = true;
            this.active = true;
            AureumMod.LOGGER.info("AureumWorldRenderer activated with {} ({} worker threads).",
                    backend.getName(), profile.meshingThreads());
        } catch (Throwable t) {
            AureumMod.LOGGER.error("Failed to initialize GL45MDIBackend; falling back to vanilla renderer.", t);
            shutdown();
        }
    }

    public void onReloadRenderers() {
        if (activeWorld != null) {
            onWorldChanged(activeWorld);
        }
    }

    public void markSectionDirty(int chunkX, int sectionY, int chunkZ) {
        if (!isActive() || activeWorld == null || sectionY < 0 || sectionY >= 16) {
            return;
        }
        dirtySections.add(GraphVisibilityCuller.packKey(chunkX, sectionY, chunkZ));
        dirtyRetryCooldown = 0;
    }

    public void onChunkLoaded(int chunkX, int chunkZ) {
        if (!isActive()) {
            return;
        }
        cullingDirty = true;
        pendingCapturesRemain = true;
        dirtyRetryCooldown = 0;
    }

    public void onChunkUnloaded(int chunkX, int chunkZ) {
        if (!isActive()) {
            return;
        }
        for (int sy = 0; sy < 16; sy++) {
            long key = GraphVisibilityCuller.packKey(chunkX, sy, chunkZ);
            scheduledSections.remove(key);
            dirtySections.remove(key);
            sectionVersions.remove(key);
            backend.removeSection(chunkX, sy, chunkZ);
        }
        cullingDirty = true;
    }

    public void setupTerrain(Entity viewEntity, double partialTicks) {
        if (!isActive() || viewEntity == null || activeWorld == null) {
            return;
        }
        double camX = viewEntity.lastTickPosX + (viewEntity.posX - viewEntity.lastTickPosX) * partialTicks;
        double camY = viewEntity.lastTickPosY + (viewEntity.posY - viewEntity.lastTickPosY) * partialTicks;
        double camZ = viewEntity.lastTickPosZ + (viewEntity.posZ - viewEntity.lastTickPosZ) * partialTicks;
        float yaw = viewEntity.rotationYaw;
        float pitch = viewEntity.rotationPitch;

        lastCamera = new CameraState(
                camX, camY, camZ,
                yaw, pitch,
                (int) Math.floor(camX) >> 4,
                (int) Math.floor(camY) >> 4,
                (int) Math.floor(camZ) >> 4
        );

        captureMatrices();
        backend.prepareFrame(lastCamera);

        int uploaded = meshingPipeline.drainCompletedToBackend(
                backend,
                UPLOAD_BUDGET_NS,
                sectionVersions,
                this::isSectionChunkLoaded
        );
        if (uploaded > 0) {
            cullingDirty = true;
        }

        evictedKeysScratch.clear();
        backend.enforceVramBudget(lastCamera, evictedKeysScratch);
        if (!evictedKeysScratch.isEmpty()) {
            for (int i = 0, n = evictedKeysScratch.size(); i < n; i++) {
                long k = evictedKeysScratch.getLong(i);
                scheduledSections.remove(k);
                sectionVersions.remove(k);
            }
            cullingDirty = true;
        }

        long captureDeadline = System.nanoTime() + CAPTURE_BUDGET_NS;
        boolean hitBudget = false;
        if (!dirtySections.isEmpty() && dirtyRetryCooldown <= 0) {
            hitBudget = drainDirtySections(captureDeadline);
            if (!dirtySections.isEmpty() && !hitBudget) {
                dirtyRetryCooldown = 20;
            }
        } else if (dirtyRetryCooldown > 0) {
            dirtyRetryCooldown--;
        }

        int renderDist = Minecraft.getMinecraft().gameSettings.renderDistanceChunks;
        float proj0 = projBuf.get(0);
        float proj5 = projBuf.get(5);
        boolean cameraChanged = Double.isNaN(lastCullX)
                || Math.abs(camX - lastCullX) + Math.abs(camY - lastCullY) + Math.abs(camZ - lastCullZ) > 1e-3
                || Math.abs(yaw - lastCullYaw) + Math.abs(pitch - lastCullPitch) > 1e-2
                || Math.abs(proj0 - lastProj0) + Math.abs(proj5 - lastProj5) > 1e-4f
                || renderDist != lastRenderDistance;

        if (cameraChanged || cullingDirty || pendingCapturesRemain) {
            frustumCuller.setFromMatrix(mvpMatrix);
            backend.beginVisibleCollection();
            visibleSectionKeys.clear();
            final boolean[] visHitBudget = {hitBudget};
            final boolean rebuildBfs = cullingDirty;

            visibilityCuller.collectVisibleSections(
                    lastCamera,
                    frustumCuller,
                    renderDist,
                    backend::getVisibilityMask,
                    (cx, sy, cz, facingMask) -> {
                        long key = GraphVisibilityCuller.packKey(cx, sy, cz);
                        visibleSectionKeys.add(key);
                        backend.acceptVisibleSection(cx, sy, cz, facingMask);
                        if (!visHitBudget[0]) {
                            if (!scheduledSections.contains(key) && areNeighborsLoaded(activeWorld, cx, cz)) {
                                int version = nextSectionVersion(key);
                                scheduledSections.add(key);
                                meshingPipeline.scheduleSection(activeWorld, cx, sy, cz, distanceSq(cx, sy, cz), version);
                                if (System.nanoTime() >= captureDeadline) {
                                    visHitBudget[0] = true;
                                }
                            }
                        }
                    },
                    rebuildBfs
            );

            if (!visHitBudget[0]) {
                visibilityCuller.forEachBfsSection((cx, sy, cz) -> {
                    if (visHitBudget[0]) {
                        return;
                    }
                    long key = GraphVisibilityCuller.packKey(cx, sy, cz);
                    if (!scheduledSections.contains(key) && areNeighborsLoaded(activeWorld, cx, cz)) {
                        int version = nextSectionVersion(key);
                        scheduledSections.add(key);
                        meshingPipeline.scheduleSection(activeWorld, cx, sy, cz, distanceSq(cx, sy, cz) + 1_000_000.0, version);
                        if (System.nanoTime() >= captureDeadline) {
                            visHitBudget[0] = true;
                        }
                    }
                });
            }

            lastCullX = camX;
            lastCullY = camY;
            lastCullZ = camZ;
            lastCullYaw = yaw;
            lastCullPitch = pitch;
            lastProj0 = proj0;
            lastProj5 = proj5;
            lastRenderDistance = renderDist;
            cullingDirty = false;
            pendingCapturesRemain = visHitBudget[0];
        }

        backend.setFrameMvp(mvpMatrix);
    }

    private boolean isSectionChunkLoaded(long key) {
        if (activeWorld == null) {
            return false;
        }
        int cx = GraphVisibilityCuller.unpackChunkX(key);
        int cz = GraphVisibilityCuller.unpackChunkZ(key);
        Chunk c = activeWorld.getChunkProvider().getLoadedChunk(cx, cz);
        return c != null && !c.isEmpty();
    }

    private int nextSectionVersion(long key) {
        int next = ++globalVersionCounter;
        if (next <= 0) {
            globalVersionCounter = 1;
            next = 1;
        }
        sectionVersions.put(key, next);
        return next;
    }

    private boolean drainDirtySections(long deadline) {
        if (dirtySections.isEmpty()) {
            return false;
        }
        LongIterator it = dirtySections.iterator();
        while (it.hasNext()) {
            if (System.nanoTime() >= deadline) {
                return true;
            }
            long key = it.nextLong();
            int cx = GraphVisibilityCuller.unpackChunkX(key);
            int sy = GraphVisibilityCuller.unpackSectionY(key);
            int cz = GraphVisibilityCuller.unpackChunkZ(key);
            if (!areNeighborsLoaded(activeWorld, cx, cz)) {
                continue;
            }
            it.remove();
            int version = nextSectionVersion(key);
            scheduledSections.add(key);
            meshingPipeline.scheduleSection(activeWorld, cx, sy, cz, distanceSq(cx, sy, cz), version);
        }
        return false;
    }

    private static boolean areNeighborsLoaded(WorldClient world, int cx, int cz) {
        var provider = world.getChunkProvider();
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                Chunk c = provider.getLoadedChunk(cx + dx, cz + dz);
                if (c == null || c.isEmpty()) {
                    return false;
                }
            }
        }
        return true;
    }

    public void updateChunks(long finishTimeNano) {
    }

    public void renderBlockLayer(BlockRenderLayer layer) {
        if (!isActive() || lastCamera == null) {
            return;
        }
        captureFogState();
        RenderPassType pass = QuadEncoder.toPassType(layer);
        backend.renderPass(pass, lastCamera);
        if (layer == BlockRenderLayer.TRANSLUCENT) {
            backend.finishFrame();
        }
    }

    public void renderEntitiesAndTileEntities(
            Entity viewEntity,
            ICamera camera,
            float partialTicks,
            Set<TileEntity> globalTileEntities
    ) {
        if (!isActive() || activeWorld == null || viewEntity == null) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        RenderManager renderManager = mc.getRenderManager();
        int pass = MinecraftForgeClient.getRenderPass();

        double camX = viewEntity.lastTickPosX + (viewEntity.posX - viewEntity.lastTickPosX) * partialTicks;
        double camY = viewEntity.lastTickPosY + (viewEntity.posY - viewEntity.lastTickPosY) * partialTicks;
        double camZ = viewEntity.lastTickPosZ + (viewEntity.posZ - viewEntity.lastTickPosZ) * partialTicks;

        if (pass == 0) {
            TileEntityRendererDispatcher.instance.prepare(
                    activeWorld, mc.getTextureManager(), mc.fontRenderer,
                    viewEntity, mc.objectMouseOver, partialTicks);
            renderManager.cacheActiveRenderInfo(
                    activeWorld, mc.fontRenderer, viewEntity,
                    mc.pointedEntity, mc.gameSettings, partialTicks);
        }

        TileEntityRendererDispatcher.staticPlayerX = camX;
        TileEntityRendererDispatcher.staticPlayerY = camY;
        TileEntityRendererDispatcher.staticPlayerZ = camZ;
        renderManager.setRenderPosition(camX, camY, camZ);
        mc.entityRenderer.enableLightmap();

        RenderHelper.enableStandardItemLighting();
        for (int i = 0, n = visibleSectionKeys.size(); i < n; i++) {
            long key = visibleSectionKeys.getLong(i);
            int cx = GraphVisibilityCuller.unpackChunkX(key);
            int sy = GraphVisibilityCuller.unpackSectionY(key);
            int cz = GraphVisibilityCuller.unpackChunkZ(key);
            Chunk chunk = activeWorld.getChunkProvider().getLoadedChunk(cx, cz);
            if (chunk == null || chunk.isEmpty()) {
                continue;
            }

            for (TileEntity te : chunk.getTileEntityMap().values()) {
                if ((te.getPos().getY() >> 4) != sy) {
                    continue;
                }
                if (te.shouldRenderInPass(pass) && camera.isBoundingBoxInFrustum(te.getRenderBoundingBox())) {
                    TileEntityRendererDispatcher.instance.render(te, partialTicks, -1);
                }
            }
        }

        if (globalTileEntities != null) {
            synchronized (globalTileEntities) {
                for (TileEntity te : globalTileEntities) {
                    if (te.shouldRenderInPass(pass) && camera.isBoundingBoxInFrustum(te.getRenderBoundingBox())) {
                        TileEntityRendererDispatcher.instance.render(te, partialTicks, -1);
                    }
                }
            }
        }
        RenderHelper.disableStandardItemLighting();

        boolean thirdPersonOrSleeping = mc.gameSettings.thirdPersonView != 0
                || (viewEntity instanceof EntityLivingBase && ((EntityLivingBase) viewEntity).isPlayerSleeping());

        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
        for (int i = 0, n = visibleSectionKeys.size(); i < n; i++) {
            long key = visibleSectionKeys.getLong(i);
            int cx = GraphVisibilityCuller.unpackChunkX(key);
            int sy = GraphVisibilityCuller.unpackSectionY(key);
            int cz = GraphVisibilityCuller.unpackChunkZ(key);
            Chunk chunk = activeWorld.getChunkProvider().getLoadedChunk(cx, cz);
            if (chunk == null || chunk.isEmpty()) {
                continue;
            }
            ClassInheritanceMultiMap<Entity>[] lists = chunk.getEntityLists();
            if (sy < 0 || sy >= lists.length) {
                continue;
            }
            for (Entity entity : lists[sy]) {
                if (!entity.shouldRenderInPass(pass)) {
                    continue;
                }
                if (entity == viewEntity && !thirdPersonOrSleeping) {
                    continue;
                }
                if (entity.ignoreFrustumCheck
                        || renderManager.shouldRender(entity, camera, camX, camY, camZ)
                        || entity.isRidingOrBeingRiddenBy(mc.player)) {
                    renderManager.renderEntityStatic(entity, partialTicks, false);
                }
            }
        }

        for (int i = 0, n = activeWorld.weatherEffects.size(); i < n; i++) {
            Entity weather = activeWorld.weatherEffects.get(i);
            if (weather.shouldRenderInPass(pass) && weather.isInRangeToRender3d(camX, camY, camZ)) {
                renderManager.renderEntityStatic(weather, partialTicks, false);
            }
        }

        mc.entityRenderer.disableLightmap();
    }

    public ChunkRenderBackend.BackendStats getBackendStats() {
        return backend != null ? backend.getDebugStats() : ChunkRenderBackend.BackendStats.EMPTY;
    }

    public long getFallbackBlockCount() {
        return fallback.getFallbackBlockCount();
    }

    public long getBuiltSectionsTotal() {
        return meshingPipeline != null ? meshingPipeline.getBuiltSectionsTotal() : 0L;
    }

    private double distanceSq(int chunkX, int sectionY, int chunkZ) {
        if (lastCamera == null) {
            return 0.0;
        }
        double dx = ((chunkX << 4) + 8.0) - lastCamera.x();
        double dy = ((sectionY << 4) + 8.0) - lastCamera.y();
        double dz = ((chunkZ << 4) + 8.0) - lastCamera.z();
        return dx * dx + dy * dy + dz * dz;
    }

    private void captureMatrices() {
        projBuf.clear();
        mvBuf.clear();
        GL11.glGetFloatv(GL11.GL_PROJECTION_MATRIX, projBuf);
        GL11.glGetFloatv(GL11.GL_MODELVIEW_MATRIX, mvBuf);

        for (int col = 0; col < 4; col++) {
            for (int row = 0; row < 4; row++) {
                float sum = 0.0f;
                for (int k = 0; k < 4; k++) {
                    sum += projBuf.get(k * 4 + row) * mvBuf.get(col * 4 + k);
                }
                mvpMatrix[col * 4 + row] = sum;
            }
        }
    }

    private void captureFogState() {
        if (!GL11.glIsEnabled(GL11.GL_FOG)) {
            backend.setFogState(0, 0f, 0f, 0f, 0f, 0f, 0f);
            return;
        }
        fogColorBuf.clear();
        GL11.glGetFloatv(GL11.GL_FOG_COLOR, fogColorBuf);
        int glMode = GL11.glGetInteger(GL11.GL_FOG_MODE);
        int mode = switch (glMode) {
            case GL11.GL_LINEAR -> 1;
            case GL11.GL_EXP -> 2;
            case GL11.GL_EXP2 -> 3;
            default -> 0;
        };
        backend.setFogState(
                mode,
                fogColorBuf.get(0), fogColorBuf.get(1), fogColorBuf.get(2),
                GL11.glGetFloat(GL11.GL_FOG_START),
                GL11.glGetFloat(GL11.GL_FOG_END),
                GL11.glGetFloat(GL11.GL_FOG_DENSITY)
        );
    }

    public void shutdown() {
        active = false;
        cullingDirty = true;
        pendingCapturesRemain = true;
        lastCullX = Double.NaN;
        dirtyRetryCooldown = 0;
        scheduledSections.clear();
        dirtySections.clear();
        sectionVersions.clear();
        visibleSectionKeys.clear();
        visibilityCuller.invalidateCache();
        if (meshingPipeline != null) {
            meshingPipeline.close();
            meshingPipeline = null;
        }
        if (backend != null) {
            backend.destroy();
            backend = null;
        }
        activeWorld = null;
        lastCamera = null;
    }
}
