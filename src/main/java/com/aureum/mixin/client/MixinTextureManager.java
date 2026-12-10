package com.aureum.mixin.client;

import com.aureum.features.animations.SmartAnimationTracker;
import net.minecraft.client.renderer.texture.TextureManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TextureManager.class)
public abstract class MixinTextureManager {
    @Inject(method = "tick", at = @At("HEAD"), require = 0)
    private void syncExternalSpritesBeforeTick(CallbackInfo ci) {
        SmartAnimationTracker.syncExternalVisibleSprites();
    }
}
