package com.aureum.mixin.client;

import com.aureum.features.animations.SmartAnimationTracker;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TextureMap.class)
public abstract class MixinTextureMap {
    @Shadow
    @Final
    private String basePath;

    @Inject(method = "updateAnimations", at = @At("HEAD"), require = 0)
    private void aureum$beforeUpdateAnimations(CallbackInfo ci) {
        if ("textures".equals(basePath)) {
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
        if (!"textures".equals(basePath) || SmartAnimationTracker.shouldUpdateSprite(sprite)) {
            original.call(sprite);
        }
    }
}
