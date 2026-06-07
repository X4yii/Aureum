package com.aureum.engine.pipeline;

import com.aureum.AureumMod;
import com.aureum.api.spi.AureumSpiRegistry;
import com.aureum.api.spi.IEntityRenderBudgetProvider;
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
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Renders visible entities, entity outlines (glowing/spectator), TileEntities (with FastTESR batching and break overlays), and weather effects.
 */
public final class EntityPassRenderer {
    private final FastTesrBatcher fastTesrBatcher = new FastTesrBatcher();
    private final EntityBatchRenderer entityBatchRenderer = new EntityBatchRenderer();
    private final Long2IntOpenHashMap damagedStages = new Long2IntOpenHashMap(16);
    private final List<Entity> outlineEntities = new ArrayList<>(32);
    private final List<Entity> multipassEntities = new ArrayList<>(16);
    private int entityBudgetFrameTick = 0;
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
        entityBudgetFrameTick = 0;
        damagedStages.clear();
        outlineEntities.clear();
        multipassEntities.clear();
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

        double camX = viewEntity.lastTickPosX + (viewEntity.posX - viewEntity.lastTickPosX) * partialTicks;
        double camY = viewEntity.lastTickPosY + (viewEntity.posY - viewEntity.lastTickPosY) * partialTicks;
        double camZ = viewEntity.lastTickPosZ + (viewEntity.posZ - viewEntity.lastTickPosZ) * partialTicks;

        if (pass == 0) {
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
        mc.entityRenderer.enableLightmap();

        this.renderingEntities = true;
        try {
            boolean batching = AureumMod.getConfig().enableImmediateBatching;
            RenderHelper.enableStandardItemLighting();

            // 1. Weather effects (lightning bolts), matching vanilla RenderGlobal.renderEntities order
            for (int i = 0, n = world.weatherEffects.size(); i < n; i++) {
                Entity weather = world.weatherEffects.get(i);
                if (weather.shouldRenderInPass(pass) && weather.isInRangeToRender3d(camX, camY, camZ)) {
                    renderManager.renderEntityStatic(weather, partialTicks, false);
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

            IEntityRenderBudgetProvider budgetProvider = AureumSpiRegistry.getEntityRenderBudgetProvider();
            int frameTick = ++entityBudgetFrameTick;
            entityBatchRenderer.beginPass();
            boolean viewEntityEnqueued = false;

            var provider = world.getChunkProvider();
            var colIt = Long2IntMaps.fastIterator(visibleColumnMasks);
            while (colIt.hasNext()) {
                var entry = colIt.next();
                long colKey = entry.getLongKey();
                int syMask = entry.getIntValue();
                int cx = (int) (colKey >> 32);
                int cz = (int) colKey;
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
                        if (!entity.shouldRenderInPass(pass)) {
                            continue;
                        }
                        if (entity == viewEntity) {
                            if (!thirdPersonOrSleeping) {
                                continue;
                            }
                            viewEntityEnqueued = true;
                        }
                        if (budgetProvider.isEntitySleeping(entity.getEntityId()) && (frameTick & 3) != 0) {
                            continue;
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
                }
            }

            // Guarantee viewEntity renders in 3rd-person even if the offset camera is in a neighboring section
            if (thirdPersonOrSleeping && !viewEntityEnqueued && viewEntity.shouldRenderInPass(pass)) {
                entityBatchRenderer.enqueue(viewEntity);
                if (checkOutlines && isOutlineActive(viewEntity, viewEntity, spectatorOutlines, true)) {
                    outlineEntities.add(viewEntity);
                }
                if (renderManager.isRenderMultipass(viewEntity)) {
                    multipassEntities.add(viewEntity);
                }
            }

            // 2. Main entity pass + multipass entities
            GlStateManager.matrixMode(GL11.GL_MODELVIEW);
            entityBatchRenderer.flush(renderManager, partialTicks, batching && pass == 0);
            if (!multipassEntities.isEmpty()) {
                for (int i = 0, n = multipassEntities.size(); i < n; i++) {
                    renderManager.renderMultipass(multipassEntities.get(i), partialTicks);
                }
                multipassEntities.clear();
            }

            // 3. Entity outlines pass (ONLY when outlineEntities is non-empty or needs a 1-frame clear)
            if (checkOutlines && (!outlineEntities.isEmpty() || this.entityOutlinesRendered)) {
                renderEntityOutlinesPass(mc, renderManager, partialTicks, entityOutlineFramebuffer, entityOutlineShader);
            }

            // 4. TileEntities & FastTESR batcher (after entities, matching vanilla RenderGlobal.renderEntities)
            RenderHelper.enableStandardItemLighting();
            fastTesrBatcher.beginPass();
            colIt = Long2IntMaps.fastIterator(visibleColumnMasks);
            while (colIt.hasNext()) {
                var entry = colIt.next();
                long colKey = entry.getLongKey();
                int syMask = entry.getIntValue();
                int cx = (int) (colKey >> 32);
                int cz = (int) colKey;
                Chunk chunk = provider.getLoadedChunk(cx, cz);
                if (chunk == null || chunk.isEmpty() || chunk.getTileEntityMap().isEmpty()) {
                    continue;
                }
                for (TileEntity te : chunk.getTileEntityMap().values()) {
                    int sy = te.getPos().getY() >> 4;
                    if (sy < 0 || sy >= 16 || (syMask & (1 << sy)) == 0) {
                        continue;
                    }
                    if (te.shouldRenderInPass(pass) && camera.isBoundingBoxInFrustum(te.getRenderBoundingBox())) {
                        int destroyStage = damagedStages.isEmpty() ? -1 : damagedStages.get(te.getPos().toLong());
                        if (destroyStage >= 0 || !batching || !fastTesrBatcher.tryEnqueue(te)) {
                            TileEntityRendererDispatcher.instance.render(te, partialTicks, destroyStage);
                        }
                    }
                }
            }

            if (globalTileEntities != null) {
                synchronized (globalTileEntities) {
                    for (TileEntity te : globalTileEntities) {
                        if (te.shouldRenderInPass(pass) && camera.isBoundingBoxInFrustum(te.getRenderBoundingBox())) {
                            int destroyStage = damagedStages.isEmpty() ? -1 : damagedStages.get(te.getPos().toLong());
                            if (destroyStage >= 0 || !batching || !fastTesrBatcher.tryEnqueue(te)) {
                                TileEntityRendererDispatcher.instance.render(te, partialTicks, destroyStage);
                            }
                        }
                    }
                }
            }
            if (batching) {
                fastTesrBatcher.flush(camX, camY, camZ, partialTicks);
            }
        } finally {
            this.renderingEntities = false;
            outlineEntities.clear();
            multipassEntities.clear();
            RenderHelper.disableStandardItemLighting();
            GlStateManager.shadeModel(GL11.GL_FLAT);
            GlStateManager.color(1.0f, 1.0f, 1.0f, 1.0f);
            mc.entityRenderer.disableLightmap();
        }
    }

    private static boolean isOutlineActive(Entity entity, Entity viewer, boolean spectatorOutlines, boolean thirdPersonOrSleeping) {
        if (entity == viewer && !thirdPersonOrSleeping) {
            return false;
        }
        if (entity.isGlowing()) {
            return true;
        }
        return spectatorOutlines && entity instanceof EntityPlayer && !entity.isInvisible();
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

            for (int i = 0, n = outlineEntities.size(); i < n; i++) {
                renderManager.renderEntityStatic(outlineEntities.get(i), partialTicks, false);
            }

            renderManager.setRenderOutlines(false);
            RenderHelper.enableStandardItemLighting();
            GlStateManager.depthMask(false);
            outlineShader.render(partialTicks);
            GlStateManager.enableLighting();
            GlStateManager.depthMask(true);
            GlStateManager.enableFog();
            GlStateManager.enableCull();
            GlStateManager.disableBlend();
            GlStateManager.enableColorMaterial();
            GlStateManager.depthFunc(GL11.GL_LEQUAL);
            GlStateManager.enableDepth();
            GlStateManager.enableAlpha();
            // Restore lightmap binding on GL_TEXTURE1 after ShaderManager.endShader() unbound it
            mc.entityRenderer.enableLightmap();
            GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        }
        mc.getFramebuffer().bindFramebuffer(false);
    }
}
