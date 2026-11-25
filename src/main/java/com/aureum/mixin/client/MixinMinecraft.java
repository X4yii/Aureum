package com.aureum.mixin.client;

import com.aureum.AureumMod;
import com.aureum.core.DynamicFpsController;
import com.aureum.engine.pipeline.immediate.ImmediateBufferBuilder;
import com.aureum.features.customsky.CustomSkyRenderer;
import com.aureum.gui.AureumGuiOpener;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiVideoSettings;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
public abstract class MixinMinecraft {
    @Inject(method = "init", at = @At("RETURN"))
    private void aureum$onMinecraftInit(CallbackInfo ci) {
        AureumMod.inspectHardwareOnRenderThread();
    }

    @Inject(method = "getLimitFramerate", at = @At("RETURN"), cancellable = true, require = 0)
    private void aureum$onGetLimitFramerate(CallbackInfoReturnable<Integer> cir) {
        int limited = DynamicFpsController.applyLimit(cir.getReturnValueI());
        if (limited != cir.getReturnValueI()) {
            cir.setReturnValue(limited);
        }
    }

    @Inject(method = "displayGuiScreen", at = @At("HEAD"), cancellable = true)
    private void aureum$replaceVideoSettings(GuiScreen guiScreenIn, CallbackInfo ci) {
        if (guiScreenIn != null && guiScreenIn.getClass() == GuiVideoSettings.class && !GuiScreen.isShiftKeyDown()) {
            Minecraft mc = (Minecraft) (Object) this;
            if (AureumGuiOpener.tryOpenVideoSettings(mc, mc.currentScreen)) {
                ci.cancel();
            }
        }
    }

    @Inject(method = "runGameLoop", at = @At("HEAD"), require = 0)
    private void aureum$beginImmediateFrame(CallbackInfo ci) {
        com.aureum.core.FrameTimeTracker.getInstance().recordFrame();
        ImmediateBufferBuilder.getInstance().beginFrame();
    }

    @Inject(method = "runGameLoop", at = @At("RETURN"), require = 0)
    private void aureum$endImmediateFrame(CallbackInfo ci) {
        ImmediateBufferBuilder.getInstance().endFrame();
    }

    @WrapMethod(method = "refreshResources", require = 0)
    private void aureum$wrapRefreshResources(Operation<Void> original) {
        com.aureum.engine.AureumWorldRenderer.getInstance().pauseMeshingForResourceReload();
        try {
            original.call();
        } finally {
            com.aureum.engine.AureumWorldRenderer.getInstance().resumeAfterResourceReload();
        }
    }

    @Inject(method = "shutdownMinecraftApplet", at = @At("HEAD"), require = 0)
    private void aureum$destroyImmediateBuffer(CallbackInfo ci) {
        com.aureum.features.zoom.ZoomController.getInstance().restoreOnShutdown((Minecraft) (Object) this);
        com.aureum.engine.AureumWorldRenderer.getInstance().shutdown();
        com.aureum.features.entitymodels.cem.CemRegistry.getInstance().shutdown();
        ImmediateBufferBuilder.getInstance().destroy();
        CustomSkyRenderer.getInstance().destroy();
        AureumMod.closeOffHeapArenaManager();
    }
}
