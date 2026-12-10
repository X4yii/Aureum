package com.aureum.mixin.client;

import com.aureum.AureumMod;
import com.aureum.engine.WorldRenderer;
import com.aureum.engine.pipeline.FastCloudRenderer;
import com.aureum.engine.pipeline.SkyCapRenderer;
import com.aureum.engine.pipeline.VanillaRendererBridge;
import com.aureum.features.customsky.CustomSkyRenderer;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.client.renderer.vertex.VertexBuffer;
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
    private final VanillaRendererBridge aureum$vanillaBridge = new VanillaRendererBridge();

    @Unique
    private boolean aureum$isPrimaryRenderGlobal() {
        return VanillaRendererBridge.isPrimaryRenderGlobal(this);
    }

    @Unique
    private double aureum$resolveCameraEyeY() {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null) {
            return 64.0;
        }
        Entity view = mc.getRenderViewEntity();
        if (view == null) {
            view = mc.player;
        }
        if (view == null) {
            return 64.0;
        }
        return view.getPositionEyes(mc.getRenderPartialTicks()).y;
    }

    @Unique
    private float aureum$resolveFarPlaneDistance() {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && mc.entityRenderer != null) {
            float far = ((EntityRendererAccessor) mc.entityRenderer).getFarPlaneDistance();
            if (Float.isFinite(far) && far > 0.0f) {
                return far;
            }
        }
        if (mc != null && mc.gameSettings != null) {
            return Math.max(16.0f, mc.gameSettings.renderDistanceChunks * 16.0f);
        }
        return 128.0f;
    }

    @WrapMethod(method = "setWorldAndLoadRenderers")
    private void aureum$wrapWorldChanged(WorldClient worldClientIn, Operation<Void> original) {
        if (!aureum$isPrimaryRenderGlobal()) {
            original.call(worldClientIn);
            return;
        }
        aureum$vanillaBridge.wrapSetWorldAndLoadRenderers(
                worldClientIn,
                (RenderGlobalAccessor) this,
                () -> original.call(worldClientIn)
        );
    }

    @Inject(method = "loadRenderers", at = @At("HEAD"), cancellable = true)
    private void aureum$beforeLoadRenderers(CallbackInfo ci) {
        if (!aureum$isPrimaryRenderGlobal()) {
            return;
        }
        if (aureum$vanillaBridge.beforeLoadRenderers((RenderGlobalAccessor) this)) {
            ci.cancel();
        }
    }

    @Inject(method = "loadRenderers", at = @At("TAIL"))
    private void aureum$onLoadRenderers(CallbackInfo ci) {
        if (!aureum$isPrimaryRenderGlobal()) {
            return;
        }
        aureum$vanillaBridge.afterLoadRenderers((RenderGlobalAccessor) this);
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
        if (!aureum$isPrimaryRenderGlobal()) {
            return;
        }
        WorldRenderer renderer = WorldRenderer.getInstance();
        renderer.processPendingFallbackReload();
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
                ci.cancel();
            }
        }
    }

    @Inject(method = "updateChunks", at = @At("HEAD"), cancellable = true)
    private void aureum$onUpdateChunks(long finishTimeNano, CallbackInfo ci) {
        if (!aureum$isPrimaryRenderGlobal()) {
            return;
        }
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
        if (!aureum$isPrimaryRenderGlobal()) {
            return;
        }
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
                cir.setReturnValue(0);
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
        if (!aureum$isPrimaryRenderGlobal()) {
            return;
        }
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
                acc.setCountEntitiesTotal(renderer.getLastEntitiesTotal());
                acc.setCountEntitiesRendered(renderer.getLastEntitiesRendered());
                acc.setCountEntitiesHidden(renderer.getLastEntitiesHidden());
                ci.cancel();
            } catch (Throwable t) {
                renderer.handleRenderFailure("renderEntities", t);
                ci.cancel();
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
        if (!aureum$isPrimaryRenderGlobal()) {
            return;
        }
        if (WorldRenderer.getInstance().isActive()
                && FastCloudRenderer.getInstance().render(partialTicks, x, y, z)) {
            ci.cancel();
        }
    }

    @WrapOperation(
            method = "renderSky(FI)V",
            require = 0,
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/vertex/VertexBuffer;drawArrays(I)V"
            )
    )
    private void aureum$wrapSkyVboDraw(VertexBuffer instance, int mode, Operation<Void> original) {
        boolean fixEnabled = AureumMod.getConfig().enableSkyHorizonFix;
        if (!fixEnabled) {
            original.call(instance, mode);
            return;
        }
        RenderGlobalAccessor acc = (RenderGlobalAccessor) this;
        if (instance != null && instance == acc.getSky2VBO()
                && SkyCapRenderer.shouldSuppressVoidHemisphere(aureum$resolveCameraEyeY(), fixEnabled)) {
            return;
        }
        if (instance != null && instance == acc.getSkyVBO()
                && SkyCapRenderer.getInstance().renderUpperCap(aureum$resolveFarPlaneDistance())) {
            return;
        }
        original.call(instance, mode);
    }

    @WrapOperation(
            method = "renderSky(FI)V",
            require = 0,
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/GlStateManager;callList(I)V"
            )
    )
    private void aureum$wrapSkyDisplayList(int list, Operation<Void> original) {
        boolean fixEnabled = AureumMod.getConfig().enableSkyHorizonFix;
        if (!fixEnabled) {
            original.call(list);
            return;
        }
        RenderGlobalAccessor acc = (RenderGlobalAccessor) this;
        if (list >= 0 && list == acc.getGlSkyList2()
                && SkyCapRenderer.shouldSuppressVoidHemisphere(aureum$resolveCameraEyeY(), fixEnabled)) {
            return;
        }
        if (list >= 0 && list == acc.getGlSkyList()
                && SkyCapRenderer.getInstance().renderUpperCap(aureum$resolveFarPlaneDistance())) {
            return;
        }
        original.call(list);
    }

    @WrapOperation(
            method = "renderSky(FI)V",
            require = 0,
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/multiplayer/WorldClient;getHorizon()D"
            )
    )
    private double aureum$wrapSkyHorizon(WorldClient world, Operation<Double> original) {
        double horizon = original.call(world);
        if (world != null && world.provider != null) {
            return SkyCapRenderer.resolveAdjustedHorizon(
                    horizon,
                    world.provider.getDimension(),
                    world.provider.isSurfaceWorld(),
                    AureumMod.getConfig().enableSkyHorizonFix
            );
        }
        return horizon;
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
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && mc.world != null) {
            CustomSkyRenderer.getInstance().render(mc.world, partialTicks);
        }
    }

    @Inject(method = "renderSkyEnd", at = @At("RETURN"), require = 0)
    private void aureum$renderCustomSkyEnd(CallbackInfo ci) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && mc.world != null) {
            CustomSkyRenderer.getInstance().render(mc.world, mc.getRenderPartialTicks());
        }
    }

    @Inject(method = "notifyLightSet", at = @At("TAIL"))
    private void aureum$onNotifyLightSet(BlockPos pos, CallbackInfo ci) {
        if (!aureum$isPrimaryRenderGlobal()) {
            return;
        }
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
        if (!aureum$isPrimaryRenderGlobal()) {
            return;
        }
        WorldRenderer renderer = WorldRenderer.getInstance();
        if (renderer.isHandlingRenderers()) {
            var stats = renderer.getBackendStats();
            cir.setReturnValue("C: " + stats.visibleSections() + "/" + stats.activeSections()
                    + " (Aureum " + renderer.getBackendName() + ")");
        }
    }

    @Inject(method = "stopChunkUpdates", at = @At("HEAD"), cancellable = true)
    private void aureum$onStopChunkUpdates(CallbackInfo ci) {
        if (!aureum$isPrimaryRenderGlobal()) {
            return;
        }
        if (WorldRenderer.getInstance().isHandlingRenderers()) {
            ci.cancel();
        }
    }

    @Inject(method = "hasNoChunkUpdates", at = @At("HEAD"), cancellable = true)
    private void aureum$onHasNoChunkUpdates(CallbackInfoReturnable<Boolean> cir) {
        if (!aureum$isPrimaryRenderGlobal()) {
            return;
        }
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
        if (!aureum$isPrimaryRenderGlobal()) {
            return;
        }
        WorldRenderer renderer = WorldRenderer.getInstance();
        if (renderer.isHandlingRenderers()) {
            if (renderer.isActive()) {
                renderer.markBlockRangeDirty(minX, minY, minZ, maxX, maxY, maxZ);
            }
            ci.cancel();
        }
    }
}
