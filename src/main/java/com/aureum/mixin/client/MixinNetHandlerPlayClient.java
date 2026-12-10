package com.aureum.mixin.client;

import com.aureum.AureumMod;
import com.aureum.debug.ChunkLoadMetrics;
import com.aureum.engine.WorldRenderer;
import com.aureum.engine.lighting.LightingEngineRegistry;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.network.play.server.SPacketChunkData;
import net.minecraft.world.chunk.Chunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(NetHandlerPlayClient.class)
public abstract class MixinNetHandlerPlayClient {
    @WrapMethod(method = "handleChunkData")
    private void aureum$wrapHandleChunkData(SPacketChunkData packetIn, Operation<Void> original) {
        Minecraft mc = Minecraft.getMinecraft();
        boolean onClientThread = mc != null && mc.isCallingFromMinecraftThread() && packetIn != null;
        if (!onClientThread) {
            original.call(packetIn);
            return;
        }
        WorldRenderer renderer = WorldRenderer.getInstance();
        long startNs = System.nanoTime();
        renderer.beginChunkPacketScope();
        try {
            original.call(packetIn);
        } finally {
            renderer.endChunkPacketScope();
        }
        long now = System.nanoTime();
        ChunkLoadMetrics.getInstance().recordHandleChunkData(now - startNs, packetIn.isFullChunk(), now);
        renderer.onChunkLoaded(packetIn.getChunkX(), packetIn.getChunkZ(), packetIn.isFullChunk());
    }

    @WrapOperation(
            method = "handleChunkData",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/chunk/Chunk;resetRelightChecks()V"),
            require = 0
    )
    private void aureum$maybeSkipClientRelight(Chunk chunk, Operation<Void> original, SPacketChunkData packetIn) {
        if (packetIn != null
                && packetIn.isFullChunk()
                && WorldRenderer.getInstance().isActive()
                && AureumMod.getConfig().skipClientRelightNonSurface
                && !LightingEngineRegistry.active().handlesClientRelight()
                && chunk != null
                && chunk.getWorld() != null
                && chunk.getWorld().provider != null
                && !chunk.getWorld().provider.hasSkyLight()) {
            return;
        }
        original.call(chunk);
    }
}
