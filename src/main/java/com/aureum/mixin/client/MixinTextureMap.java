package com.aureum.mixin.client;

import com.aureum.features.animations.SmartAnimationTracker;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TextureMap.class)
public abstract class MixinTextureMap {
    @Inject(method = "updateAnimations", at = @At("HEAD"), require = 0)
    private void aureum$beforeUpdateAnimations(CallbackInfo ci) {
        if ("textures".equals(((TextureMap) (Object) this).getBasePath())) {
            SmartAnimationTracker.beginTextureTick();
        }
    }

    @WrapOperation(
            method = "updateAnimations",
            require = 0,
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/texture/TextureAtlasSprite;updateAnimation()V"
            )
    )
    private void aureum$updateVisibleSpriteOnly(TextureAtlasSprite sprite, Operation<Void> original) {
        if (!"textures".equals(((TextureMap) (Object) this).getBasePath()) || SmartAnimationTracker.shouldUpdateSprite(sprite)) {
            original.call(sprite);
        }
    }
}
