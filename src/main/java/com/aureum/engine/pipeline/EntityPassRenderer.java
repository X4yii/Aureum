package com.aureum.engine.pipeline;

import com.aureum.AureumMod;
import it.unimi.dsi.fastutil.longs.Long2IntMaps;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.DestroyBlockProgress;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.client.shader.ShaderGroup;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ClassInheritanceMultiMap;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.client.MinecraftForgeClient;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class EntityPassRenderer {
    private final FastTesrBatcher fastTesrBatcher = new FastTesrBatcher();
    private final EntityBatchRenderer entityBatchRenderer = new EntityBatchRenderer();
    private final Long2IntOpenHashMap damagedStages = new Long2IntOpenHashMap(16);
    private final List<Entity> outlineEntities = new ArrayList<>(32);
    private final List<Entity> multipassEntities = new ArrayList<>(16);
    private final List<Entity> pass1Entities = new ArrayList<>(16);
    private final List<TileEntity> pass1TileEntities = new ArrayList<>(16);
    private final it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet<Entity> enqueuedEntities = new it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet<>(128);
    private final IdentityHashMap<TileEntity, Boolean> globalTesrScratch = new IdentityHashMap<>(32);
    private final IdentityHashMap<TileEntity, Boolean> trackedGlobalTesrs = new IdentityHashMap<>(32);
    private final Set<Class<?>> warnedTesrClasses = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
    private final List<TileEntity> damagedTesrs = new ArrayList<>(8);
    private boolean renderingEntities = false;
    private boolean entityOutlinesRendered = false;

    public EntityPassRenderer() {
        damagedStages.defaultReturnValue(-1);
    }

    public boolean isRenderingEntities() {
        return renderingEntities;
    }

    public void reset() {
        renderingEntities = false;
        entityOutlinesRendered = false;
        damagedStages.clear();
        outlineEntities.clear();
        multipassEntities.clear();
        pass1Entities.clear();
        pass1TileEntities.clear();
        enqueuedEntities.clear();
        globalTesrScratch.clear();
        trackedGlobalTesrs.clear();
        damagedTesrs.clear();
    }

    public void render(
            WorldClient world,
            Entity viewEntity,
            ICamera camera,
            float partialTicks,
            Set<TileEntity> globalTileEntities,
            Long2IntOpenHashMap visibleColumnMasks,
            Map<Integer, DestroyBlockProgress> damagedBlocks,
            boolean renderOutlines,
            Framebuffer entityOutlineFramebuffer,
            ShaderGroup entityOutlineShader
    ) {
        if (world == null || viewEntity == null) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        RenderManager renderManager = mc.getRenderManager();
        int pass = MinecraftForgeClient.getRenderPass();

        if (pass == 1 && pass1Entities.isEmpty() && pass1TileEntities.isEmpty() && world.weatherEffects.isEmpty()) {
            return;
        }

        double camX = viewEntity.lastTickPosX + (viewEntity.posX - viewEntity.lastTickPosX) * partialTicks;
        double camY = viewEntity.lastTickPosY + (viewEntity.posY - viewEntity.lastTickPosY) * partialTicks;
        double camZ = viewEntity.lastTickPosZ + (viewEntity.posZ - viewEntity.lastTickPosZ) * partialTicks;

        if (pass == 0) {
            pass1Entities.clear();
            pass1TileEntities.clear();
            TileEntityRendererDispatcher.instance.prepare(
                    world, mc.getTextureManager(), mc.fontRenderer,
                    viewEntity, mc.objectMouseOver, partialTicks);
            renderManager.cacheActiveRenderInfo(
                    world, mc.fontRenderer, viewEntity,
                    mc.pointedEntity, mc.gameSettings, partialTicks);
        }

        damagedStages.clear();
        if (damagedBlocks != null && !damagedBlocks.isEmpty()) {
            for (DestroyBlockProgress progress : damagedBlocks.values()) {
                if (progress != null && progress.getPosition() != null) {
                    long key = progress.getPosition().toLong();
                    int stage = progress.getPartialBlockDamage();
                    if (stage > damagedStages.get(key)) {
                        damagedStages.put(key, stage);
                    }
                }
            }
        }

        TileEntityRendererDispatcher.staticPlayerX = camX;
        TileEntityRendererDispatcher.staticPlayerY = camY;
        TileEntityRendererDispatcher.staticPlayerZ = camZ;
        renderManager.setRenderPosition(camX, camY, camZ);

        boolean glLightingReady = false;
        this.renderingEntities = true;
        try {
            boolean batching = AureumMod.getConfig().enableFastTesrBatching;

            if (!world.weatherEffects.isEmpty()) {
                for (int i = 0, n = world.weatherEffects.size(); i < n; i++) {
                    Entity weather = world.weatherEffects.get(i);
                    if (weather.shouldRenderInPass(pass) && weather.isInRangeToRender3d(camX, camY, camZ)) {
                        if (!glLightingReady) {
                            mc.entityRenderer.enableLightmap();
                            RenderHelper.enableStandardItemLighting();
                            glLightingReady = true;
                        }
                        renderManager.renderEntityStatic(weather, partialTicks, false);
                    }
                }
            }

            boolean thirdPersonOrSleeping = mc.gameSettings.thirdPersonView != 0
                    || (viewEntity instanceof EntityLivingBase && ((EntityLivingBase) viewEntity).isPlayerSleeping());
            boolean checkOutlines = pass == 0 && renderOutlines
                    && entityOutlineFramebuffer != null && entityOutlineShader != null;
            boolean spectatorOutlines = checkOutlines && mc.player != null && mc.player.isSpectator()
                    && mc.gameSettings.keyBindSpectatorOutlines.isKeyDown();
            outlineEntities.clear();
            multipassEntities.clear();
            enqueuedEntities.clear();
            entityBatchRenderer.beginPass();

            var provider = world.getChunkProvider();
            int camCx = (int) Math.floor(camX) >> 4;
            int camCz = (int) Math.floor(camZ) >> 4;
            int maxEntityChunkDist = Math.max(1, mc.gameSettings.renderDistanceChunks);
            int maxEntityChunkDistSq = maxEntityChunkDist * maxEntityChunkDist + 1;
            if (pass == 0) {
                var budgetProvider = com.aureum.api.spi.SpiRegistry.getEntityRenderBudgetProvider();
                boolean hasBudgetProvider = budgetProvider != com.aureum.api.spi.IEntityRenderBudgetProvider.NO_OP;
                var colIt = Long2IntMaps.fastIterator(visibleColumnMasks);
                while (colIt.hasNext()) {
                    var entry = colIt.next();
                    long colKey = entry.getLongKey();
                    int syMask = entry.getIntValue();
                    int cx = (int) (colKey >> 32);
                    int cz = (int) colKey;
                    int dcx = cx - camCx;
                    int dcz = cz - camCz;
                    if (dcx * dcx + dcz * dcz > maxEntityChunkDistSq) {
                        continue;
                    }
                    Chunk chunk = provider.getLoadedChunk(cx, cz);
                    if (chunk == null || chunk.isEmpty()) {
                        continue;
                    }

                    ClassInheritanceMultiMap<Entity>[] lists = chunk.getEntityLists();
                    int bits = syMask;
                    while (bits != 0) {
                        int sy = Integer.numberOfTrailingZeros(bits);
                        bits &= bits - 1;
                        if (sy >= lists.length || lists[sy].isEmpty()) {
                            continue;
                        }
                        for (Entity entity : lists[sy]) {
                            if (hasBudgetProvider && entity != viewEntity && budgetProvider.isEntitySleeping(entity.getEntityId())) {
                                continue;
                            }
                            if (entity.shouldRenderInPass(1)) {
                                pass1Entities.add(entity);
                            }
                            tryEnqueueEntity(entity, viewEntity, mc, renderManager, camera, camX, camY, camZ,
                                    pass, thirdPersonOrSleeping, checkOutlines, spectatorOutlines);
                        }
                    }
                }

                boolean playerRiding = mc.player != null && (mc.player.isRiding() || mc.player.isBeingRidden());
                List<Entity> loadedEntities = world.loadedEntityList;
                for (int i = 0, n = loadedEntities.size(); i < n; i++) {
                    Entity entity = loadedEntities.get(i);
                    if (entity.ignoreFrustumCheck
                            || entity.posY >= 256.0
                            || entity.posY < 0.0
                            || entity == viewEntity
                            || (playerRiding && entity.isRidingOrBeingRiddenBy(mc.player))) {
                        if (entity.shouldRenderInPass(1)) {
                            pass1Entities.add(entity);
                        }
                        tryEnqueueEntity(entity, viewEntity, mc, renderManager, camera, camX, camY, camZ,
                                pass, thirdPersonOrSleeping, checkOutlines, spectatorOutlines);
                    }
                }
            } else {
                for (int i = 0, n = pass1Entities.size(); i < n; i++) {
                    Entity entity = pass1Entities.get(i);
                    if (entity != null && !entity.isDead) {
                        tryEnqueueEntity(entity, viewEntity, mc, renderManager, camera, camX, camY, camZ,
                                pass, thirdPersonOrSleeping, false, false);
                    }
                }
            }

            if (!enqueuedEntities.isEmpty() || !multipassEntities.isEmpty()) {
                if (!glLightingReady) {
                    mc.entityRenderer.enableLightmap();
                    RenderHelper.enableStandardItemLighting();
                    glLightingReady = true;
                }
                GlStateManager.matrixMode(GL11.GL_MODELVIEW);
                entityBatchRenderer.flush(renderManager, partialTicks);
                if (!multipassEntities.isEmpty()) {
                    for (int i = 0, n = multipassEntities.size(); i < n; i++) {
                        Entity mp = multipassEntities.get(i);
                        try {
                            renderManager.renderMultipass(mp, partialTicks);
                        } catch (Throwable t) {
                            if (t instanceof OutOfMemoryError oom) {
                                throw oom;
                            }
                            if (warnedTesrClasses.add(mp.getClass())) {
                                AureumMod.LOGGER.warn("Multipass entity {} threw; isolating.", mp.getClass().getName(), t);
                            }
                        }
                    }
                    multipassEntities.clear();
                }
            }

            if (checkOutlines && (!outlineEntities.isEmpty() || this.entityOutlinesRendered)) {
                if (!glLightingReady) {
                    mc.entityRenderer.enableLightmap();
                    RenderHelper.enableStandardItemLighting();
                    glLightingReady = true;
                }
                renderEntityOutlinesPass(mc, renderManager, partialTicks, entityOutlineFramebuffer, entityOutlineShader);
            }

            fastTesrBatcher.beginPass();
            globalTesrScratch.clear();
            damagedTesrs.clear();

            TileEntityRendererDispatcher teDispatcher = TileEntityRendererDispatcher.instance;
            if (pass == 0) {
                if (globalTileEntities != null) {
                    synchronized (globalTileEntities) {
                        for (TileEntity te : globalTileEntities) {
                            if (te != null && !te.isInvalid()) {
                                globalTesrScratch.put(te, Boolean.TRUE);
                            }
                        }
                    }
                }
                if (!trackedGlobalTesrs.isEmpty()) {
                    var globalIt = trackedGlobalTesrs.keySet().iterator();
                    while (globalIt.hasNext()) {
                        TileEntity te = globalIt.next();
                        if (te == null || te.isInvalid() || te.getWorld() != world || !world.isBlockLoaded(te.getPos(), false)) {
                            globalIt.remove();
                        } else {
                            globalTesrScratch.put(te, Boolean.TRUE);
                        }
                    }
                }

                var colIt = Long2IntMaps.fastIterator(visibleColumnMasks);
                while (colIt.hasNext()) {
                    var entry = colIt.next();
                    long colKey = entry.getLongKey();
                    int syMask = entry.getIntValue();
                    int cx = (int) (colKey >> 32);
                    int cz = (int) colKey;
                    int dcx = cx - camCx;
                    int dcz = cz - camCz;
                    if (dcx * dcx + dcz * dcz > maxEntityChunkDistSq) {
                        continue;
                    }
                    Chunk chunk = provider.getLoadedChunk(cx, cz);
                    if (chunk == null || chunk.isEmpty() || chunk.getTileEntityMap().isEmpty()) {
                        continue;
                    }
                    for (TileEntity te : chunk.getTileEntityMap().values()) {
                        if (te == null || te.isInvalid()) {
                            continue;
                        }
                        TileEntitySpecialRenderer<TileEntity> renderer = teDispatcher.getRenderer(te);
                        if (renderer == null) {
                            continue;
                        }
                        if (isGlobalTesr(te, renderer)) {
                            trackedGlobalTesrs.put(te, Boolean.TRUE);
                            globalTesrScratch.put(te, Boolean.TRUE);
                            continue;
                        }
                        int sy = te.getPos().getY() >> 4;
                        boolean sectionVisible = sy >= 0 && sy < 16 && (syMask & (1 << sy)) != 0;
                        if (!sectionVisible || globalTesrScratch.containsKey(te)) {
                            continue;
                        }
                        if (te.shouldRenderInPass(1)) {
                            pass1TileEntities.add(te);
                        }
                        if (!glLightingReady) {
                            mc.entityRenderer.enableLightmap();
                            RenderHelper.enableStandardItemLighting();
                            glLightingReady = true;
                        }
                        renderOrQueueTesr(te, renderer, camera, pass, partialTicks, batching);
                    }
                }

                for (TileEntity te : globalTesrScratch.keySet()) {
                    TileEntitySpecialRenderer<TileEntity> renderer = teDispatcher.getRenderer(te);
                    if (renderer != null) {
                        if (te.shouldRenderInPass(1)) {
                            pass1TileEntities.add(te);
                        }
                        if (!glLightingReady) {
                            mc.entityRenderer.enableLightmap();
                            RenderHelper.enableStandardItemLighting();
                            glLightingReady = true;
                        }
                        renderOrQueueTesr(te, renderer, camera, pass, partialTicks, batching);
                    }
                }
            } else {
                for (int i = 0, n = pass1TileEntities.size(); i < n; i++) {
                    TileEntity te = pass1TileEntities.get(i);
                    if (te != null && !te.isInvalid()) {
                        TileEntitySpecialRenderer<TileEntity> renderer = teDispatcher.getRenderer(te);
                        if (renderer != null) {
                            if (!glLightingReady) {
                                mc.entityRenderer.enableLightmap();
                                RenderHelper.enableStandardItemLighting();
                                glLightingReady = true;
                            }
                            renderOrQueueTesr(te, renderer, camera, pass, partialTicks, batching);
                        }
                    }
                }
            }

            if (batching && glLightingReady) {
                fastTesrBatcher.flush(world, camX, camY, camZ, partialTicks, pass);
            }

            if (pass == 0 && !damagedTesrs.isEmpty()) {
                renderDamagedTesrOverlay(partialTicks);
            }
        } finally {
            this.renderingEntities = false;
            outlineEntities.clear();
            multipassEntities.clear();
            enqueuedEntities.clear();
            globalTesrScratch.clear();
            damagedTesrs.clear();
            if (glLightingReady) {
                RenderHelper.disableStandardItemLighting();
                GlStateManager.shadeModel(GL11.GL_FLAT);
                GlStateManager.color(1.0f, 1.0f, 1.0f, 1.0f);
                mc.entityRenderer.disableLightmap();
            }
        }
    }

    private void tryEnqueueEntity(
            Entity entity,
            Entity viewEntity,
            Minecraft mc,
            RenderManager renderManager,
            ICamera camera,
            double camX, double camY, double camZ,
            int pass,
            boolean thirdPersonOrSleeping,
            boolean checkOutlines,
            boolean spectatorOutlines
    ) {
        if (!entity.shouldRenderInPass(pass)) {
            return;
        }
        if (entity == viewEntity && !thirdPersonOrSleeping) {
            return;
        }
        if (!enqueuedEntities.add(entity)) {
            return;
        }
        if (entity.ignoreFrustumCheck
                || renderManager.shouldRender(entity, camera, camX, camY, camZ)
                || entity.isRidingOrBeingRiddenBy(mc.player)) {
            entityBatchRenderer.enqueue(entity);
            if (checkOutlines && isOutlineActive(entity, viewEntity, spectatorOutlines, thirdPersonOrSleeping)) {
                outlineEntities.add(entity);
            }
            if (renderManager.isRenderMultipass(entity)) {
                multipassEntities.add(entity);
            }
        }
    }

    private static boolean isGlobalTesr(TileEntity te, TileEntitySpecialRenderer<TileEntity> renderer) {
        return renderer.isGlobalRenderer(te)
                || te.getRenderBoundingBox() == TileEntity.INFINITE_EXTENT_AABB;
    }

    private void renderOrQueueTesr(
            TileEntity te,
            TileEntitySpecialRenderer<TileEntity> renderer,
            ICamera camera,
            int pass,
            float partialTicks,
            boolean batching
    ) {
        if (!te.shouldRenderInPass(pass) || !camera.isBoundingBoxInFrustum(te.getRenderBoundingBox())) {
            return;
        }
        if (pass == 0 && !damagedStages.isEmpty() && te.canRenderBreaking() && damagedStages.get(te.getPos().toLong()) >= 0) {
            damagedTesrs.add(te);
        }
        if (!batching || !fastTesrBatcher.tryEnqueue(te, renderer)) {
            try {
                TileEntityRendererDispatcher.instance.render(te, partialTicks, -1);
            } catch (Throwable t) {
                if (t instanceof OutOfMemoryError oom) {
                    throw oom;
                }
                if (warnedTesrClasses.add(te.getClass())) {
                    AureumMod.LOGGER.warn("TESR {} threw during pass; isolating tile entity.", te.getClass().getName(), t);
                }
            }
        }
    }

    private void renderDamagedTesrOverlay(float partialTicks) {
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
            for (int i = 0, n = damagedTesrs.size(); i < n; i++) {
                TileEntity te = damagedTesrs.get(i);
                int stage = damagedStages.get(te.getPos().toLong());
                if (stage >= 0) {
                    TileEntityRendererDispatcher.instance.render(te, partialTicks, stage);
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

    private static boolean isOutlineActive(Entity entity, Entity viewer, boolean spectatorOutlines, boolean thirdPersonOrSleeping) {
        if (entity == viewer && !thirdPersonOrSleeping) {
            return false;
        }
        if (entity.isGlowing()) {
            return true;
        }
        return spectatorOutlines && entity instanceof EntityPlayer;
    }

    private void renderEntityOutlinesPass(
            Minecraft mc,
            RenderManager renderManager,
            float partialTicks,
            Framebuffer outlineFb,
            ShaderGroup outlineShader
    ) {
        outlineFb.framebufferClear();
        this.entityOutlinesRendered = !outlineEntities.isEmpty();
        if (!outlineEntities.isEmpty()) {
            GlStateManager.depthFunc(GL11.GL_ALWAYS);
            GlStateManager.disableFog();
            outlineFb.bindFramebuffer(false);
            RenderHelper.disableStandardItemLighting();
            renderManager.setRenderOutlines(true);
            try {
                try {
                    for (int i = 0, n = outlineEntities.size(); i < n; i++) {
                        renderManager.renderEntityStatic(outlineEntities.get(i), partialTicks, false);
                    }
                } finally {
                    renderManager.setRenderOutlines(false);
                    RenderHelper.enableStandardItemLighting();
                    GlStateManager.depthMask(false);
                }
                outlineShader.render(partialTicks);
            } finally {
                GlStateManager.enableLighting();
                GlStateManager.depthMask(true);
                GlStateManager.enableFog();
                GlStateManager.enableCull();
                GlStateManager.disableBlend();
                GlStateManager.enableColorMaterial();
                GlStateManager.depthFunc(GL11.GL_LEQUAL);
                GlStateManager.enableDepth();
                GlStateManager.enableAlpha();
                mc.entityRenderer.enableLightmap();
                GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
                mc.getFramebuffer().bindFramebuffer(false);
            }
        } else {
            mc.getFramebuffer().bindFramebuffer(false);
        }
    }
}
