package com.aureum.mixin.client;

import com.aureum.engine.WorldRenderer;
import com.aureum.engine.pipeline.FastCloudRenderer;
import com.aureum.features.customsky.CustomSkyRenderer;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.ViewFrustum;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.entity.Entity;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;

@Mixin(RenderGlobal.class)
public abstract class MixinRenderGlobal {
    @Unique
    private boolean aureum$inSetWorld = false;

    @Unique
    private void aureum$releaseVanillaRenderResources() {
        if (WorldRenderer.getInstance().isActive()) {
            RenderGlobalAccessor acc = (RenderGlobalAccessor) this;
            ViewFrustum frustum = acc.getViewFrustum();
            if (frustum != null) {
                frustum.deleteGlResources();
            }
            ChunkRenderDispatcher dispatcher = acc.getRenderDispatcher();
            if (dispatcher != null) {
                dispatcher.stopWorkerThreads();
            }
        }
    }

    @WrapMethod(method = "setWorldAndLoadRenderers")
    private void aureum$wrapWorldChanged(WorldClient worldClientIn, Operation<Void> original) {
        aureum$inSetWorld = true;
        try {
            original.call(worldClientIn);
        } finally {
            aureum$inSetWorld = false;
        }
        WorldRenderer.getInstance().onWorldChanged(worldClientIn);
        aureum$releaseVanillaRenderResources();
    }

    @Inject(method = "loadRenderers", at = @At("HEAD"), cancellable = true)
    private void aureum$beforeLoadRenderers(CallbackInfo ci) {
        WorldRenderer renderer = WorldRenderer.getInstance();
        if (renderer.isReloadingResources()) {
            ci.cancel();
            return;
        }
        if (aureum$inSetWorld) {
            RenderGlobalAccessor acc = (RenderGlobalAccessor) this;
            if (acc.getRenderDispatcher() == null) {
                ChunkRenderDispatcher dummy = new ChunkRenderDispatcher();
                dummy.stopWorkerThreads();
                acc.setRenderDispatcher(dummy);
            }
            ci.cancel();
            return;
        }
        if (renderer.isActive()) {
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getMinecraft();
            if (mc != null && mc.gameSettings != null) {
                ((RenderGlobalAccessor) this).setRenderDistanceChunks(mc.gameSettings.renderDistanceChunks);
                net.minecraft.init.Blocks.LEAVES.setGraphicsLevel(mc.gameSettings.fancyGraphics);
                net.minecraft.init.Blocks.LEAVES2.setGraphicsLevel(mc.gameSettings.fancyGraphics);
            }
            renderer.onReloadRenderers();
            if (renderer.isActive()) {
                aureum$releaseVanillaRenderResources();
                ci.cancel();
            } else {
                RenderGlobalAccessor acc = (RenderGlobalAccessor) this;
                ChunkRenderDispatcher dispatcher = acc.getRenderDispatcher();
                if (dispatcher != null) {
                    dispatcher.stopWorkerThreads();
                    acc.setRenderDispatcher(null);
                }
            }
        } else if (renderer.isCircuitBreakerTripped()) {
            RenderGlobalAccessor acc = (RenderGlobalAccessor) this;
            ChunkRenderDispatcher dispatcher = acc.getRenderDispatcher();
            if (dispatcher != null) {
                dispatcher.stopWorkerThreads();
                acc.setRenderDispatcher(null);
            }
        }
    }

    @Inject(method = "loadRenderers", at = @At("TAIL"))
    private void aureum$onLoadRenderers(CallbackInfo ci) {
        if (!aureum$inSetWorld
                && !WorldRenderer.getInstance().isReloadingResources()
                && !WorldRenderer.getInstance().isCircuitBreakerTripped()) {
            WorldRenderer.getInstance().onReloadRenderers();
            aureum$releaseVanillaRenderResources();
        }
    }

    @Inject(method = "setupTerrain", at = @At("HEAD"), cancellable = true)
    private void aureum$onSetupTerrain(
            Entity viewEntity,
            double partialTicks,
            ICamera camera,
            int frameCount,
            boolean playerSpectator,
            CallbackInfo ci
    ) {
        WorldRenderer renderer = WorldRenderer.getInstance();
        if (renderer.isReloadingResources()) {
            ci.cancel();
            return;
        }
        if (renderer.isActive()) {
            try {
                Set<BlockPos> lightUpdates = ((RenderGlobalAccessor) this).getSetLightUpdates();
                if (lightUpdates != null && !lightUpdates.isEmpty()) {
                    for (BlockPos pos : lightUpdates) {
                        renderer.markLightUpdate(pos.getX(), pos.getY(), pos.getZ());
                    }
                    lightUpdates.clear();
                }
                renderer.setupTerrain(viewEntity, partialTicks);
                ci.cancel();
            } catch (Throwable t) {
                renderer.handleRenderFailure("setupTerrain", t);
            }
        }
    }

    @Inject(method = "updateChunks", at = @At("HEAD"), cancellable = true)
    private void aureum$onUpdateChunks(long finishTimeNano, CallbackInfo ci) {
        WorldRenderer renderer = WorldRenderer.getInstance();
        if (renderer.isHandlingRenderers()) {
            ci.cancel();
        }
    }

    @Inject(method = "renderBlockLayer(Lnet/minecraft/util/BlockRenderLayer;DILnet/minecraft/entity/Entity;)I", at = @At("HEAD"), cancellable = true)
    private void aureum$onRenderBlockLayer(
            BlockRenderLayer blockLayerIn,
            double partialTicks,
            int pass,
            Entity entityIn,
            CallbackInfoReturnable<Integer> cir
    ) {
        WorldRenderer renderer = WorldRenderer.getInstance();
        if (renderer.isReloadingResources()) {
            cir.setReturnValue(0);
            return;
        }
        if (renderer.isActive()) {
            net.minecraftforge.client.ForgeHooksClient.setRenderLayer(blockLayerIn);
            try {
                renderer.renderBlockLayer(blockLayerIn);
                cir.setReturnValue(renderer.getVisibleSectionCount());
            } catch (Throwable t) {
                renderer.handleRenderFailure("renderBlockLayer", t);
            } finally {
                net.minecraftforge.client.ForgeHooksClient.setRenderLayer(null);
            }
        }
    }

    @Inject(method = "renderEntities", at = @At("HEAD"), cancellable = true)
    private void aureum$onRenderEntities(
            Entity renderViewEntity,
            ICamera camera,
            float partialTicks,
            CallbackInfo ci
    ) {
        WorldRenderer renderer = WorldRenderer.getInstance();
        if (renderer.isReloadingResources()) {
            ci.cancel();
            return;
        }
        if (renderer.isActive()) {
            try {
                RenderGlobalAccessor acc = (RenderGlobalAccessor) this;
                renderer.renderEntitiesAndTileEntities(
                        renderViewEntity, camera, partialTicks,
                        acc.getSetTileEntities(), acc.getDamagedBlocks(), acc.invokeIsRenderEntityOutlines(),
                        acc.getEntityOutlineFramebuffer(), acc.getEntityOutlineShader()
                );
                ci.cancel();
            } catch (Throwable t) {
                renderer.handleRenderFailure("renderEntities", t);
            }
        }
    }

    @Inject(method = "renderClouds(FIDDD)V", at = @At("HEAD"), cancellable = true)
    private void aureum$onRenderClouds(
            float partialTicks,
            int pass,
            double x,
            double y,
            double z,
            CallbackInfo ci
    ) {
        if (WorldRenderer.getInstance().isActive()
                && FastCloudRenderer.getInstance().render(partialTicks, x, y, z)) {
            ci.cancel();
        }
    }

    @Inject(
            method = "renderSky(FI)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/GlStateManager;tryBlendFuncSeparate(Lnet/minecraft/client/renderer/GlStateManager$SourceFactor;Lnet/minecraft/client/renderer/GlStateManager$DestFactor;Lnet/minecraft/client/renderer/GlStateManager$SourceFactor;Lnet/minecraft/client/renderer/GlStateManager$DestFactor;)V",
                    ordinal = 0
            ),
            require = 0
    )
    private void aureum$renderCustomSkyOverworld(float partialTicks, int pass, CallbackInfo ci) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getMinecraft();
        if (mc != null && mc.world != null) {
            CustomSkyRenderer.getInstance().render(mc.world, partialTicks);
        }
    }

    @Inject(method = "renderSkyEnd", at = @At("RETURN"), require = 0)
    private void aureum$renderCustomSkyEnd(CallbackInfo ci) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getMinecraft();
        if (mc != null && mc.world != null) {
            CustomSkyRenderer.getInstance().render(mc.world, mc.getRenderPartialTicks());
        }
    }

    @Inject(method = "notifyLightSet", at = @At("TAIL"))
    private void aureum$onNotifyLightSet(BlockPos pos, CallbackInfo ci) {
        WorldRenderer renderer = WorldRenderer.getInstance();
        if (renderer.isActive() && pos != null) {
            renderer.markLightUpdate(pos.getX(), pos.getY(), pos.getZ());
            Set<BlockPos> lightUpdates = ((RenderGlobalAccessor) this).getSetLightUpdates();
            if (lightUpdates != null) {
                lightUpdates.remove(pos);
            }
        }
    }

    @Inject(method = "getDebugInfoRenders", at = @At("HEAD"), cancellable = true)
    private void aureum$onGetDebugInfoRenders(CallbackInfoReturnable<String> cir) {
        WorldRenderer renderer = WorldRenderer.getInstance();
        if (renderer.isHandlingRenderers()) {
            var stats = renderer.getBackendStats();
            cir.setReturnValue("C: " + stats.visibleSections() + "/" + stats.activeSections()
                    + " (Aureum " + renderer.getBackendName() + ")");
        }
    }

    @Inject(method = "stopChunkUpdates", at = @At("HEAD"), cancellable = true)
    private void aureum$onStopChunkUpdates(CallbackInfo ci) {
        if (WorldRenderer.getInstance().isHandlingRenderers()) {
            ci.cancel();
        }
    }

    @Inject(method = "hasNoChunkUpdates", at = @At("HEAD"), cancellable = true)
    private void aureum$onHasNoChunkUpdates(CallbackInfoReturnable<Boolean> cir) {
        WorldRenderer renderer = WorldRenderer.getInstance();
        if (renderer.isHandlingRenderers()) {
            cir.setReturnValue(renderer.hasNoChunkUpdates());
        }
    }

    @WrapOperation(
            method = "updateClouds",
            require = 0,
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/chunk/ChunkRenderDispatcher;hasNoFreeRenderBuilders()Z"
            )
    )
    private boolean aureum$guardUpdateCloudsDispatcher(ChunkRenderDispatcher dispatcher, Operation<Boolean> original) {
        if (dispatcher == null) {
            return true;
        }
        return original.call(dispatcher);
    }

    @Inject(method = "markBlocksForUpdate", at = @At("HEAD"), cancellable = true)
    private void aureum$onMarkBlocksForUpdate(
            int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ,
            boolean updateImmediately,
            CallbackInfo ci
    ) {
        WorldRenderer renderer = WorldRenderer.getInstance();
        if (renderer.isHandlingRenderers()) {
            if (renderer.isActive()) {
                renderer.markBlockRangeDirty(minX, minY, minZ, maxX, maxY, maxZ);
            }
            ci.cancel();
        }
    }
}
