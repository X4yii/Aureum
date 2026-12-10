package com.aureum.engine.pipeline;

import com.aureum.AureumMod;
import com.aureum.api.spi.IEntityRenderBudgetProvider;
import com.aureum.api.spi.SpiRegistry;
import it.unimi.dsi.fastutil.longs.Long2IntMaps;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.DestroyBlockProgress;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.client.shader.ShaderGroup;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ClassInheritanceMultiMap;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.client.MinecraftForgeClient;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class EntityPassRenderer {
    private final EntityBatchRenderer entityBatchRenderer = new EntityBatchRenderer();
    private final TesrPassRenderer tesrPassRenderer = new TesrPassRenderer();
    private final List<Entity> outlineEntities = new ArrayList<>(32);
    private final List<Entity> multipassEntities = new ArrayList<>(16);
    private final List<Entity> pass1Entities = new ArrayList<>(16);
    private final ReferenceOpenHashSet<Entity> pass1EntitySet = new ReferenceOpenHashSet<>(16);
    private final ReferenceOpenHashSet<Entity> enqueuedEntities = new ReferenceOpenHashSet<>(128);
    private final Set<Class<?>> warnedMultipassClasses = Collections.newSetFromMap(new IdentityHashMap<>());
    private Chunk[] visibleChunksScratch = new Chunk[256];
    private int[] visibleMasksScratch = new int[256];
    private int visibleChunkCount = 0;
    private boolean renderingEntities = false;
    private boolean entityOutlinesRendered = false;
    private int lastEntitiesTotal = 0;
    private int lastEntitiesRendered = 0;
    private int lastEntitiesHidden = 0;
    private int pass0RenderedEntities = 0;
    private int pass0HiddenEntities = 0;

    public boolean isRenderingEntities() {
        return renderingEntities;
    }

    public int getLastEntitiesTotal() {
        return lastEntitiesTotal;
    }

    public int getLastEntitiesRendered() {
        return lastEntitiesRendered;
    }

    public int getLastEntitiesHidden() {
        return lastEntitiesHidden;
    }

    public int getTrackedGlobalTesrCount() {
        return tesrPassRenderer.getTrackedGlobalTesrCount();
    }

    public int getTrackedOversizedTesrCount() {
        return tesrPassRenderer.getTrackedOversizedTesrCount();
    }

    public void reset() {
        renderingEntities = false;
        entityOutlinesRendered = false;
        lastEntitiesTotal = 0;
        lastEntitiesRendered = 0;
        lastEntitiesHidden = 0;
        pass0RenderedEntities = 0;
        pass0HiddenEntities = 0;
        outlineEntities.clear();
        multipassEntities.clear();
        pass1Entities.clear();
        pass1EntitySet.clear();
        enqueuedEntities.clear();
        tesrPassRenderer.reset();
        Arrays.fill(visibleChunksScratch, 0, visibleChunkCount, null);
        visibleChunkCount = 0;
    }

    public void onChunkLoaded(WorldClient world, int chunkX, int chunkZ) {
        tesrPassRenderer.onChunkLoaded(world, chunkX, chunkZ);
    }

    public static boolean isOversizedEntity(Entity entity) {
        if (entity == null) {
            return false;
        }
        if (entity.getParts() != null) {
            return true;
        }
        AxisAlignedBB bb = entity.getRenderBoundingBox();
        if (bb == null) {
            return false;
        }
        return (bb.maxX - bb.minX) > 2.0
                || (bb.maxY - bb.minY) > 2.5
                || (bb.maxZ - bb.minZ) > 2.0;
    }

    private void recordVisibleColumn(Chunk chunk, int syMask) {
        if (visibleChunkCount >= visibleChunksScratch.length) {
            int next = visibleChunksScratch.length * 2;
            visibleChunksScratch = Arrays.copyOf(visibleChunksScratch, next);
            visibleMasksScratch = Arrays.copyOf(visibleMasksScratch, next);
        }
        visibleChunksScratch[visibleChunkCount] = chunk;
        visibleMasksScratch[visibleChunkCount] = syMask;
        visibleChunkCount++;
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

        if (pass == 1 && pass1Entities.isEmpty() && !tesrPassRenderer.hasPass1TileEntities() && world.weatherEffects.isEmpty()) {
            return;
        }

        double camX = viewEntity.lastTickPosX + (viewEntity.posX - viewEntity.lastTickPosX) * partialTicks;
        double camY = viewEntity.lastTickPosY + (viewEntity.posY - viewEntity.lastTickPosY) * partialTicks;
        double camZ = viewEntity.lastTickPosZ + (viewEntity.posZ - viewEntity.lastTickPosZ) * partialTicks;

        if (pass == 0) {
            pass1Entities.clear();
            pass1EntitySet.clear();
            tesrPassRenderer.clearPass1TileEntities();
            pass0RenderedEntities = 0;
            pass0HiddenEntities = 0;
            TileEntityRendererDispatcher.instance.prepare(
                    world, mc.getTextureManager(), mc.fontRenderer,
                    viewEntity, mc.objectMouseOver, partialTicks);
            renderManager.cacheActiveRenderInfo(
                    world, mc.fontRenderer, viewEntity,
                    mc.pointedEntity, mc.gameSettings, partialTicks);
        }

        tesrPassRenderer.collectDamagedBlocks(world, damagedBlocks);

        TileEntityRendererDispatcher.staticPlayerX = camX;
        TileEntityRendererDispatcher.staticPlayerY = camY;
        TileEntityRendererDispatcher.staticPlayerZ = camZ;
        renderManager.setRenderPosition(camX, camY, camZ);

        boolean glLightingReady = false;
        boolean fastTesrFlushed = false;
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
            boolean spectatorOutlines = checkOutlines
                    && mc.gameSettings.keyBindSpectatorOutlines.isKeyDown()
                    && mc.player != null
                    && mc.player.isSpectator();
            outlineEntities.clear();
            multipassEntities.clear();
            enqueuedEntities.clear();
            entityBatchRenderer.beginPass();

            var provider = world.getChunkProvider();
            int camCx = (int) Math.floor(camX) >> 4;
            int camCz = (int) Math.floor(camZ) >> 4;
            int maxEntityChunkDist = Math.max(1, mc.gameSettings.renderDistanceChunks);
            int maxEntityChunkDistSq = maxEntityChunkDist * maxEntityChunkDist + 1;
            boolean circularCulling = AureumMod.getConfig().enableCircularRenderDistance;
            visibleChunkCount = 0;
            if (pass == 0) {
                var budgetProvider = SpiRegistry.getEntityRenderBudgetProvider();
                boolean hasBudgetProvider = budgetProvider != IEntityRenderBudgetProvider.NO_OP;
                var colIt = Long2IntMaps.fastIterator(visibleColumnMasks);
                while (colIt.hasNext()) {
                    var entry = colIt.next();
                    long colKey = entry.getLongKey();
                    int syMask = entry.getIntValue();
                    int cx = (int) (colKey >> 32);
                    int cz = (int) colKey;
                    if (circularCulling) {
                        int dcx = cx - camCx;
                        int dcz = cz - camCz;
                        if (dcx * dcx + dcz * dcz > maxEntityChunkDistSq) {
                            continue;
                        }
                    }
                    Chunk chunk = provider.getLoadedChunk(cx, cz);
                    if (chunk == null || chunk.isEmpty()) {
                        continue;
                    }
                    if (!chunk.getTileEntityMap().isEmpty()) {
                        recordVisibleColumn(chunk, syMask);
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
                                pass0HiddenEntities++;
                                continue;
                            }
                            if (entity.shouldRenderInPass(1) && pass1EntitySet.add(entity)) {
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
                    if (entity == null || enqueuedEntities.contains(entity)) {
                        continue;
                    }
                    if (entity.ignoreFrustumCheck
                            || entity.posY >= 256.0
                            || entity.posY < 0.0
                            || entity == viewEntity
                            || (playerRiding && entity.isRidingOrBeingRiddenBy(mc.player))
                            || (checkOutlines && isOutlineActive(entity, viewEntity, spectatorOutlines, thirdPersonOrSleeping))
                            || isOversizedEntity(entity)) {
                        if (entity.shouldRenderInPass(1) && pass1EntitySet.add(entity)) {
                            pass1Entities.add(entity);
                        }
                        tryEnqueueEntity(entity, viewEntity, mc, renderManager, camera, camX, camY, camZ,
                                pass, thirdPersonOrSleeping, checkOutlines, spectatorOutlines);
                    }
                }

                lastEntitiesTotal = loadedEntities.size();
                lastEntitiesRendered = pass0RenderedEntities;
                lastEntitiesHidden = Math.max(pass0HiddenEntities, lastEntitiesTotal - pass0RenderedEntities);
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
                if (pass == 0) {
                    entityBatchRenderer.flush(renderManager, partialTicks);
                } else {
                    entityBatchRenderer.flushPreservingOrder(renderManager, partialTicks);
                }
                if (!multipassEntities.isEmpty()) {
                    int baseMvDepth = GL11.glGetInteger(GL11.GL_MODELVIEW_STACK_DEPTH);
                    for (int i = 0, n = multipassEntities.size(); i < n; i++) {
                        Entity mp = multipassEntities.get(i);
                        try {
                            renderManager.renderMultipass(mp, partialTicks);
                        } catch (Throwable t) {
                            if (t instanceof OutOfMemoryError oom) {
                                throw oom;
                            }
                            EntityBatchRenderer.restoreModelViewStackDepth(baseMvDepth);
                            if (warnedMultipassClasses.add(mp.getClass())) {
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

            TesrPassRenderer.RenderResult tesrResult = tesrPassRenderer.renderPass(
                    mc, world, camera, camX, camY, camZ, pass, partialTicks, batching, glLightingReady,
                    globalTileEntities, visibleChunksScratch, visibleMasksScratch, visibleChunkCount
            );
            glLightingReady = tesrResult.glLightingReady();
            fastTesrFlushed = tesrResult.fastTesrFlushed();
        } finally {
            this.renderingEntities = false;
            outlineEntities.clear();
            multipassEntities.clear();
            enqueuedEntities.clear();
            tesrPassRenderer.clearFrameScratch();
            if (visibleChunkCount > 0) {
                Arrays.fill(visibleChunksScratch, 0, visibleChunkCount, null);
                visibleChunkCount = 0;
            }
            if (fastTesrFlushed) {
                GlStateManager.enableCull();
                GlStateManager.disableBlend();
                GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
            }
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
            if (pass == 0) {
                pass0RenderedEntities++;
            }
            if (checkOutlines && isOutlineActive(entity, viewEntity, spectatorOutlines, thirdPersonOrSleeping)) {
                outlineEntities.add(entity);
            }
            if (renderManager.isRenderMultipass(entity)) {
                multipassEntities.add(entity);
            }
        } else if (pass == 0) {
            pass0HiddenEntities++;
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
