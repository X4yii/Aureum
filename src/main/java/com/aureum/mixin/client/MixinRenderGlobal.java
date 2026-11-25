package com.aureum.mixin.client;

import com.aureum.engine.AureumWorldRenderer;
import com.aureum.engine.pipeline.FastCloudRenderer;
import com.aureum.features.customsky.CustomSkyRenderer;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.DestroyBlockProgress;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.ViewFrustum;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.client.shader.ShaderGroup;
import net.minecraft.entity.Entity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;
import java.util.Set;

@Mixin(RenderGlobal.class)
public abstract class MixinRenderGlobal {
    @Shadow(remap = false, aliases = {"field_181024_n"})
    private Set<TileEntity> setTileEntities;

    @Shadow(remap = false, aliases = {"field_184387_ae"})
    private Set<BlockPos> setLightUpdates;

    @Shadow(remap = false, aliases = {"field_72738_E"})
    private Map<Integer, DestroyBlockProgress> damagedBlocks;

    @Shadow(remap = false, aliases = {"field_175015_z"})
    private Framebuffer entityOutlineFramebuffer;

    @Shadow(remap = false, aliases = {"field_174991_A"})
    private ShaderGroup entityOutlineShader;

    @Shadow(remap = false, aliases = {"func_174985_d"})
    protected abstract boolean isRenderEntityOutlines();

    @Shadow(remap = false, aliases = {"field_175008_n"})
    private ViewFrustum viewFrustum;

    @Shadow(remap = false, aliases = {"field_174995_M"})
    private ChunkRenderDispatcher renderDispatcher;

    @Shadow(remap = false, aliases = {"field_72739_F"})
    private int renderDistanceChunks;

    @Unique
    private boolean aureum$inSetWorld = false;

    @Unique
    private void aureum$releaseVanillaRenderResources() {
        if (AureumWorldRenderer.getInstance().isActive()) {
            if (viewFrustum != null) {
                viewFrustum.deleteGlResources();
                viewFrustum = null;
            }
            if (renderDispatcher != null) {
                renderDispatcher.stopWorkerThreads();
                renderDispatcher = null;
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
        AureumWorldRenderer.getInstance().onWorldChanged(worldClientIn);
        aureum$releaseVanillaRenderResources();
    }

    @Inject(method = "loadRenderers", at = @At("HEAD"), cancellable = true)
    private void aureum$beforeLoadRenderers(CallbackInfo ci) {
        AureumWorldRenderer renderer = AureumWorldRenderer.getInstance();
        if (renderer.isReloadingResources()) {
            ci.cancel();
            return;
        }
        if (aureum$inSetWorld) {
            if (com.aureum.AureumMod.getConfig().enableChunkRenderer
                    && com.aureum.AureumMod.getResolvedProfile() != null
                    && com.aureum.AureumMod.getResolvedProfile().modernBackendActive()) {
                ci.cancel();
            }
            return;
        }
        if (renderer.isActive()) {
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getMinecraft();
            if (mc != null && mc.gameSettings != null) {
                this.renderDistanceChunks = mc.gameSettings.renderDistanceChunks;
                net.minecraft.init.Blocks.LEAVES.setGraphicsLevel(mc.gameSettings.fancyGraphics);
                net.minecraft.init.Blocks.LEAVES2.setGraphicsLevel(mc.gameSettings.fancyGraphics);
            }
            renderer.onReloadRenderers();
            aureum$releaseVanillaRenderResources();
            ci.cancel();
        }
    }

    @Inject(method = "loadRenderers", at = @At("TAIL"))
    private void aureum$onLoadRenderers(CallbackInfo ci) {
        if (!aureum$inSetWorld
                && !AureumWorldRenderer.getInstance().isReloadingResources()
                && !AureumWorldRenderer.getInstance().isCircuitBreakerTripped()) {
            AureumWorldRenderer.getInstance().onReloadRenderers();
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
        AureumWorldRenderer renderer = AureumWorldRenderer.getInstance();
        if (renderer.isReloadingResources()) {
            ci.cancel();
            return;
        }
        if (renderer.isActive()) {
            try {
                if (setLightUpdates != null && !setLightUpdates.isEmpty()) {
                    for (BlockPos pos : setLightUpdates) {
                        renderer.markLightUpdate(pos.getX(), pos.getY(), pos.getZ());
                    }
                    setLightUpdates.clear();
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
        AureumWorldRenderer renderer = AureumWorldRenderer.getInstance();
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
        AureumWorldRenderer renderer = AureumWorldRenderer.getInstance();
        if (renderer.isReloadingResources()) {
            cir.setReturnValue(0);
            return;
        }
        if (renderer.isActive()) {
            try {
                renderer.renderBlockLayer(blockLayerIn);
                cir.setReturnValue(renderer.getVisibleSectionCount());
            } catch (Throwable t) {
                renderer.handleRenderFailure("renderBlockLayer", t);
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
        AureumWorldRenderer renderer = AureumWorldRenderer.getInstance();
        if (renderer.isReloadingResources()) {
            ci.cancel();
            return;
        }
        if (renderer.isActive()) {
            try {
                renderer.renderEntitiesAndTileEntities(
                        renderViewEntity, camera, partialTicks,
                        setTileEntities, damagedBlocks, isRenderEntityOutlines(),
                        entityOutlineFramebuffer, entityOutlineShader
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
        if (AureumWorldRenderer.getInstance().isActive()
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
        AureumWorldRenderer renderer = AureumWorldRenderer.getInstance();
        if (renderer.isActive() && pos != null) {
            renderer.markLightUpdate(pos.getX(), pos.getY(), pos.getZ());
            if (setLightUpdates != null) {
                setLightUpdates.remove(pos);
            }
        }
    }

    @Inject(method = "getDebugInfoRenders", at = @At("HEAD"), cancellable = true)
    private void aureum$onGetDebugInfoRenders(CallbackInfoReturnable<String> cir) {
        AureumWorldRenderer renderer = AureumWorldRenderer.getInstance();
        if (renderer.isHandlingRenderers()) {
            var stats = renderer.getBackendStats();
            cir.setReturnValue("C: " + stats.visibleSections() + "/" + stats.activeSections()
                    + " (Aureum " + renderer.getBackendName() + ")");
        }
    }

    @Inject(method = "stopChunkUpdates", at = @At("HEAD"), cancellable = true)
    private void aureum$onStopChunkUpdates(CallbackInfo ci) {
        if (AureumWorldRenderer.getInstance().isHandlingRenderers()) {
            ci.cancel();
        }
    }

    @Inject(method = "hasNoChunkUpdates", at = @At("HEAD"), cancellable = true)
    private void aureum$onHasNoChunkUpdates(CallbackInfoReturnable<Boolean> cir) {
        AureumWorldRenderer renderer = AureumWorldRenderer.getInstance();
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
        AureumWorldRenderer renderer = AureumWorldRenderer.getInstance();
        if (renderer.isHandlingRenderers()) {
            if (renderer.isActive()) {
                renderer.markBlockRangeDirty(minX, minY, minZ, maxX, maxY, maxZ);
            }
            ci.cancel();
        }
    }
}
