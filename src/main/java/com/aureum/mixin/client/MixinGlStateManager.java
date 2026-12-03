package com.aureum.mixin.client;

import com.aureum.engine.pipeline.FogStateMirror;
import net.minecraft.client.renderer.GlStateManager;
import org.lwjgl.opengl.GL11;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.FloatBuffer;

@Mixin(GlStateManager.class)
public abstract class MixinGlStateManager {
    @Inject(method = "enableFog", at = @At("HEAD"), require = 0)
    private static void onEnableFog(CallbackInfo ci) {
        FogStateMirror.onEnableFog();
    }

    @Inject(method = "disableFog", at = @At("HEAD"), require = 0)
    private static void onDisableFog(CallbackInfo ci) {
        FogStateMirror.onDisableFog();
    }

    @Inject(method = "setFog(I)V", at = @At("HEAD"), require = 0)
    private static void onSetFogInt(int param, CallbackInfo ci) {
        FogStateMirror.onSetFog(param);
    }

    @Inject(method = "setFog(Lnet/minecraft/client/renderer/GlStateManager$FogMode;)V", at = @At("HEAD"), require = 0)
    private static void onSetFogMode(GlStateManager.FogMode mode, CallbackInfo ci) {
        if (mode != null) {
            FogStateMirror.onSetFog(mode.capabilityId);
        }
    }

    @Inject(method = "setFogStart", at = @At("HEAD"), require = 0)
    private static void onSetFogStart(float param, CallbackInfo ci) {
        FogStateMirror.onSetFogStart(param);
    }

    @Inject(method = "setFogEnd", at = @At("HEAD"), require = 0)
    private static void onSetFogEnd(float param, CallbackInfo ci) {
        FogStateMirror.onSetFogEnd(param);
    }

    @Inject(method = "setFogDensity", at = @At("HEAD"), require = 0)
    private static void onSetFogDensity(float param, CallbackInfo ci) {
        FogStateMirror.onSetFogDensity(param);
    }

    @Inject(method = "glFogi", at = @At("HEAD"), require = 0)
    private static void onGlFogi(int pname, int param, CallbackInfo ci) {
        FogStateMirror.onFogi(pname, param);
    }

    @Inject(method = "glFog", at = @At("HEAD"), require = 0)
    private static void onGlFog(int pname, FloatBuffer param, CallbackInfo ci) {
        FogStateMirror.onFogBuffer(pname, param);
    }

    @Inject(method = "pushAttrib", at = @At("HEAD"), require = 0)
    private static void onPushAttrib(CallbackInfo ci) {
        FogStateMirror.onPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_LIGHTING_BIT);
    }

    @Inject(method = "popAttrib", at = @At("HEAD"), require = 0)
    private static void onPopAttrib(CallbackInfo ci) {
        FogStateMirror.onPopAttrib();
    }
}
