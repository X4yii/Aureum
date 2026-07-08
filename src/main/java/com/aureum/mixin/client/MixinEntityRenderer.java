package com.aureum.mixin.client;

import com.aureum.engine.AureumWorldRenderer;
import com.aureum.engine.pipeline.FastWeatherRenderer;
import com.aureum.features.zoom.ZoomController;
import net.minecraft.client.renderer.EntityRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityRenderer.class)
public abstract class MixinEntityRenderer {
    @Inject(method = "renderHand", at = @At("HEAD"), cancellable = true)
    private void aureum$beforeRenderHand(float partialTicks, int pass, CallbackInfo ci) {
        if (ZoomController.getInstance().shouldHideHand()) {
            ci.cancel();
            return;
        }
        AureumWorldRenderer.getInstance().setRenderingHand(true);
    }

    @Inject(method = "renderHand", at = @At("RETURN"))
    private void aureum$afterRenderHand(float partialTicks, int pass, CallbackInfo ci) {
        AureumWorldRenderer.getInstance().setRenderingHand(false);
    }

    @Inject(method = "renderRainSnow", at = @At("HEAD"), cancellable = true)
    private void aureum$onRenderRainSnow(float partialTicks, CallbackInfo ci) {
        if (FastWeatherRenderer.getInstance().render(partialTicks)) {
            ci.cancel();
        }
    }
}
