package com.aureum.mixin.client;

import com.aureum.engine.WorldRenderer;
import com.aureum.engine.pipeline.FastWeatherRenderer;
import com.aureum.features.zoom.ZoomController;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.renderer.EntityRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityRenderer.class)
public abstract class MixinEntityRenderer {
    @WrapMethod(method = "renderHand", require = 1)
    private void aureum$wrapRenderHand(float partialTicks, int pass, Operation<Void> original) {
        if (ZoomController.getInstance().shouldHideHand()) {
            return;
        }
        WorldRenderer renderer = WorldRenderer.getInstance();
        renderer.setRenderingHand(true);
        try {
            original.call(partialTicks, pass);
        } finally {
            renderer.setRenderingHand(false);
        }
    }

    @Inject(method = "applyBobbing", at = @At("HEAD"), cancellable = true, require = 1)
    private void aureum$onApplyBobbing(float partialTicks, CallbackInfo ci) {
        if (ZoomController.getInstance().shouldSuppressBobbing()) {
            ci.cancel();
        }
    }

    @Inject(method = "setupFog", at = @At("RETURN"), require = 1)
    private void aureum$afterSetupFog(int startCoords, float partialTicks, CallbackInfo ci) {
        if (startCoords == 0) {
            WorldRenderer.getInstance().onWorldFogSetup(partialTicks);
        }
    }

    @Inject(method = "renderRainSnow", at = @At("HEAD"), cancellable = true, require = 1)
    private void aureum$onRenderRainSnow(float partialTicks, CallbackInfo ci) {
        if (FastWeatherRenderer.getInstance().render(partialTicks)) {
            ci.cancel();
        }
    }
}
