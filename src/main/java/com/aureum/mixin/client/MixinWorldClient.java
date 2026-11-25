package com.aureum.mixin.client;

import com.aureum.engine.AureumWorldRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(WorldClient.class)
public abstract class MixinWorldClient {
    @Inject(method = "doPreChunk", at = @At("HEAD"))
    private void aureum$onChunkPreLoadUnload(int chunkX, int chunkZ, boolean loadChunk, CallbackInfo ci) {
        if (!loadChunk && (Object) this == Minecraft.getMinecraft().world) {
            AureumWorldRenderer.getInstance().onChunkUnloaded(chunkX, chunkZ);
        }
    }

    @Inject(method = "doPreChunk", at = @At("TAIL"))
    private void aureum$onChunkPostLoad(int chunkX, int chunkZ, boolean loadChunk, CallbackInfo ci) {
        if (loadChunk && (Object) this == Minecraft.getMinecraft().world) {
            AureumWorldRenderer.getInstance().onChunkLoaded(chunkX, chunkZ);
        }
    }
}
