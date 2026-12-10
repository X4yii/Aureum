package com.aureum.mixin.client;

import com.aureum.features.entitymodels.cem.render.CemModelRendererHook;
import com.aureum.features.entitymodels.cem.render.CemModelUpdater;
import net.minecraft.client.model.ModelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ModelRenderer.class)
public abstract class MixinModelRenderer implements CemModelRendererHook {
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
        ModelRenderer self = (ModelRenderer) (Object) this;
        return !Float.isFinite(self.rotationPointX)
                || !Float.isFinite(self.rotationPointY)
                || !Float.isFinite(self.rotationPointZ)
                || !Float.isFinite(self.rotateAngleX)
                || !Float.isFinite(self.rotateAngleY)
                || !Float.isFinite(self.rotateAngleZ)
                || !Float.isFinite(self.offsetX)
                || !Float.isFinite(self.offsetY)
                || !Float.isFinite(self.offsetZ);
    }

    @Inject(method = "render", at = @At("HEAD"), cancellable = true, require = 1)
    private void aureum$guardRender(float scale, CallbackInfo ci) {
        if (aureum$modelUpdater == null) {
            return;
        }
        aureum$modelUpdater.update();
        if (aureum$hasNonFiniteTransform()) {
            ci.cancel();
        }
    }

    @Inject(method = "renderWithRotation", at = @At("HEAD"), cancellable = true, require = 1)
    private void aureum$guardRenderWithRotation(float scale, CallbackInfo ci) {
        if (aureum$modelUpdater == null) {
            return;
        }
        aureum$modelUpdater.update();
        if (aureum$hasNonFiniteTransform()) {
            ci.cancel();
        }
    }

    @Inject(method = "postRender", at = @At("HEAD"), cancellable = true, require = 1)
    private void aureum$guardPostRender(float scale, CallbackInfo ci) {
        if (aureum$modelUpdater == null) {
            return;
        }
        aureum$modelUpdater.update();
        if (aureum$hasNonFiniteTransform()) {
            ci.cancel();
        }
    }
}
