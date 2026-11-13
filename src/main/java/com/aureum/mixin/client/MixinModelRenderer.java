package com.aureum.mixin.client;

import com.aureum.features.entitymodels.cem.render.CemModelRendererHook;
import com.aureum.features.entitymodels.cem.render.CemModelUpdater;
import net.minecraft.client.model.ModelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ModelRenderer.class)
public abstract class MixinModelRenderer implements CemModelRendererHook {
    @Shadow
    public float rotationPointX;
    @Shadow
    public float rotationPointY;
    @Shadow
    public float rotationPointZ;
    @Shadow
    public float rotateAngleX;
    @Shadow
    public float rotateAngleY;
    @Shadow
    public float rotateAngleZ;
    @Shadow
    public float offsetX;
    @Shadow
    public float offsetY;
    @Shadow
    public float offsetZ;

    @Unique
    private CemModelUpdater aureum$modelUpdater;

    @Override
    public void aureum$setModelUpdater(CemModelUpdater updater) {
        this.aureum$modelUpdater = updater;
    }

    @Override
    public CemModelUpdater aureum$getModelUpdater() {
        return this.aureum$modelUpdater;
    }

    @Unique
    private boolean aureum$hasNonFiniteTransform() {
        return !Float.isFinite(rotationPointX)
                || !Float.isFinite(rotationPointY)
                || !Float.isFinite(rotationPointZ)
                || !Float.isFinite(rotateAngleX)
                || !Float.isFinite(rotateAngleY)
                || !Float.isFinite(rotateAngleZ)
                || !Float.isFinite(offsetX)
                || !Float.isFinite(offsetY)
                || !Float.isFinite(offsetZ);
    }

    @Inject(method = "render", at = @At("HEAD"), cancellable = true, require = 0)
    private void aureum$guardRender(float scale, CallbackInfo ci) {
        if (aureum$modelUpdater != null) {
            aureum$modelUpdater.update();
        }
        if (aureum$hasNonFiniteTransform()) {
            ci.cancel();
        }
    }

    @Inject(method = "renderWithRotation", at = @At("HEAD"), cancellable = true, require = 0)
    private void aureum$guardRenderWithRotation(float scale, CallbackInfo ci) {
        if (aureum$modelUpdater != null) {
            aureum$modelUpdater.update();
        }
        if (aureum$hasNonFiniteTransform()) {
            ci.cancel();
        }
    }

    @Inject(method = "postRender", at = @At("HEAD"), cancellable = true, require = 0)
    private void aureum$guardPostRender(float scale, CallbackInfo ci) {
        if (aureum$modelUpdater != null) {
            aureum$modelUpdater.update();
        }
        if (aureum$hasNonFiniteTransform()) {
            ci.cancel();
        }
    }
}
