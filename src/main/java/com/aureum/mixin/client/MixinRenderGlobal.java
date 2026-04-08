package com.aureum.mixin.client;

import com.aureum.engine.AureumWorldRenderer;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.entity.Entity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.BlockRenderLayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;

@Mixin(RenderGlobal.class)
public abstract class MixinRenderGlobal {
    @Shadow
    @Final
    private Set<TileEntity> setTileEntities;

    @Unique
    private boolean aureum$inSetWorld = false;

    @Inject(method = "setWorldAndLoadRenderers", at = @At("HEAD"))
    private void aureum$beforeWorldChanged(WorldClient worldClientIn, CallbackInfo ci) {
        aureum$inSetWorld = true;
    }

    @Inject(method = "setWorldAndLoadRenderers", at = @At("TAIL"))
    private void aureum$onWorldChanged(WorldClient worldClientIn, CallbackInfo ci) {
        aureum$inSetWorld = false;
        AureumWorldRenderer.getInstance().onWorldChanged(worldClientIn);
    }

    @Inject(method = "loadRenderers", at = @At("TAIL"))
    private void aureum$onLoadRenderers(CallbackInfo ci) {
        if (!aureum$inSetWorld) {
            AureumWorldRenderer.getInstance().onReloadRenderers();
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
        if (renderer.isActive()) {
            renderer.setupTerrain(viewEntity, partialTicks);
            ci.cancel();
        }
    }

    @Inject(method = "updateChunks", at = @At("HEAD"), cancellable = true)
    private void aureum$onUpdateChunks(long finishTimeNano, CallbackInfo ci) {
        AureumWorldRenderer renderer = AureumWorldRenderer.getInstance();
        if (renderer.isActive()) {
            renderer.updateChunks(finishTimeNano);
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
        if (renderer.isActive()) {
            renderer.renderBlockLayer(blockLayerIn);
            cir.setReturnValue(renderer.getBackendStats().visibleSections());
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
        if (renderer.isActive()) {
            renderer.renderEntitiesAndTileEntities(renderViewEntity, camera, partialTicks, this.setTileEntities);
            ci.cancel();
        }
    }

    @Inject(method = "markBlocksForUpdate", at = @At("TAIL"))
    private void aureum$onMarkBlocksForUpdate(
            int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ,
            boolean updateImmediately,
            CallbackInfo ci
    ) {
        AureumWorldRenderer renderer = AureumWorldRenderer.getInstance();
        if (!renderer.isActive()) {
            return;
        }
        int minCx = minX >> 4;
        int maxCx = maxX >> 4;
        int minSy = Math.max(0, minY >> 4);
        int maxSy = Math.min(15, maxY >> 4);
        int minCz = minZ >> 4;
        int maxCz = maxZ >> 4;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int sy = minSy; sy <= maxSy; sy++) {
                for (int cz = minCz; cz <= maxCz; cz++) {
                    renderer.markSectionDirty(cx, sy, cz);
                }
            }
        }
    }
}
