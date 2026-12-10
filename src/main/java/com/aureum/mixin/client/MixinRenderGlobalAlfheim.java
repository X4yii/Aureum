package com.aureum.mixin.client;

import com.aureum.engine.WorldRenderer;
import com.aureum.engine.pipeline.VanillaRendererBridge;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import org.spongepowered.asm.mixin.Dynamic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = RenderGlobal.class, priority = 1500)
public abstract class MixinRenderGlobalAlfheim {
    @Dynamic
    @WrapOperation(
            method = "alfheim$processLightUpdates()V",
            remap = false,
            require = 0,
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/chunk/ChunkRenderDispatcher;hasNoFreeRenderBuilders()Z",
                    remap = true
            )
    )
    private boolean guardAlfheimProcessLightUpdatesDispatcher(
            ChunkRenderDispatcher dispatcher,
            Operation<Boolean> original
    ) {
        if (dispatcher == null) {
            return VanillaRendererBridge.shouldDeferLightUpdatesWhenDispatcherNull(
                    VanillaRendererBridge.isPrimaryRenderGlobal(this),
                    WorldRenderer.getInstance().isActive()
            );
        }
        return original.call(dispatcher);
    }

    @Dynamic
    @WrapOperation(
            method = "alfheim$processLightUpdates()V",
            remap = false,
            require = 0,
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/RenderGlobal;markBlocksForUpdate(IIIIIIZ)V",
                    remap = true
            )
    )
    private void routeAlfheimLightUpdatesNonUrgent(
            RenderGlobal instance,
            int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ,
            boolean updateImmediately,
            Operation<Void> original
    ) {
        WorldRenderer renderer = WorldRenderer.getInstance();
        if (VanillaRendererBridge.isPrimaryRenderGlobal(instance) && renderer.isActive()) {
            renderer.markLightRangeDirty(minX, minY, minZ, maxX, maxY, maxZ);
            return;
        }
        original.call(instance, minX, minY, minZ, maxX, maxY, maxZ, updateImmediately);
    }
}
