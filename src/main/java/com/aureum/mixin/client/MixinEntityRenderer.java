package com.aureum.mixin.client;

import com.aureum.engine.AureumWorldRenderer;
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
    @WrapMethod(method = "renderHand", require = 0)
    private void aureum$wrapRenderHand(float partialTicks, int pass, Operation<Void> original) {
        if (ZoomController.getInstance().shouldHideHand()) {
            return;
        }
        AureumWorldRenderer renderer = AureumWorldRenderer.getInstance();
        renderer.setRenderingHand(true);
        try {
            original.call(partialTicks, pass);
        } finally {
            renderer.setRenderingHand(false);
        }
    }

    @Inject(method = "renderRainSnow", at = @At("HEAD"), cancellable = true, require = 0)
    private void aureum$onRenderRainSnow(float partialTicks, CallbackInfo ci) {
        if (FastWeatherRenderer.getInstance().render(partialTicks)) {
            ci.cancel();
        }
    }
}
