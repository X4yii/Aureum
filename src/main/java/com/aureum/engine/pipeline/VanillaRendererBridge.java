package com.aureum.engine.pipeline;

import com.aureum.engine.WorldRenderer;
import com.aureum.mixin.client.RenderGlobalAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.ViewFrustum;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.init.Blocks;

public final class VanillaRendererBridge {
    private boolean inSetWorld = false;

    public static boolean isPrimaryRenderGlobal(Object renderGlobal) {
        Minecraft mc = Minecraft.getMinecraft();
        return mc == null || mc.renderGlobal == null || mc.renderGlobal == renderGlobal;
    }

    public static boolean shouldDeferLightUpdatesWhenDispatcherNull(boolean primaryRenderGlobal, boolean engineActive) {
        return !(primaryRenderGlobal && engineActive);
    }

    public void wrapSetWorldAndLoadRenderers(WorldClient worldClientIn, RenderGlobalAccessor accessor, Runnable originalCall) {
        inSetWorld = true;
        try {
            originalCall.run();
        } finally {
            inSetWorld = false;
        }
        WorldRenderer.getInstance().onWorldChanged(worldClientIn);
        releaseVanillaResources(accessor);
    }

    public boolean beforeLoadRenderers(RenderGlobalAccessor accessor) {
        WorldRenderer renderer = WorldRenderer.getInstance();
        if (renderer.isReloadingResources()) {
            return true;
        }
        if (inSetWorld) {
            syncVanillaSettings(accessor);
            return true;
        }
        if (renderer.isActive()) {
            syncVanillaSettings(accessor);
            renderer.onReloadRenderers();
            if (renderer.isActive()) {
                releaseVanillaResources(accessor);
                return true;
            }
            clearVanillaDispatcher(accessor);
            return false;
        }
        if (renderer.isCircuitBreakerTripped()) {
            clearVanillaDispatcher(accessor);
        }
        return false;
    }

    private static void syncVanillaSettings(RenderGlobalAccessor accessor) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && mc.gameSettings != null) {
            if (accessor != null) {
                accessor.setRenderDistanceChunks(mc.gameSettings.renderDistanceChunks);
            }
            Blocks.LEAVES.setGraphicsLevel(mc.gameSettings.fancyGraphics);
            Blocks.LEAVES2.setGraphicsLevel(mc.gameSettings.fancyGraphics);
        }
    }

    public void afterLoadRenderers(RenderGlobalAccessor accessor) {
        WorldRenderer renderer = WorldRenderer.getInstance();
        if (!inSetWorld && !renderer.isReloadingResources() && !renderer.isCircuitBreakerTripped()) {
            renderer.onReloadRenderers();
            releaseVanillaResources(accessor);
        }
    }

    public void releaseVanillaResources(RenderGlobalAccessor accessor) {
        if (!WorldRenderer.getInstance().isActive() || accessor == null) {
            return;
        }
        ViewFrustum frustum = accessor.getViewFrustum();
        if (frustum != null) {
            frustum.deleteGlResources();
        }
        ChunkRenderDispatcher dispatcher = accessor.getRenderDispatcher();
        if (dispatcher != null) {
            dispatcher.stopWorkerThreads();
        }
    }

    private static void clearVanillaDispatcher(RenderGlobalAccessor accessor) {
        if (accessor == null) {
            return;
        }
        ChunkRenderDispatcher dispatcher = accessor.getRenderDispatcher();
        if (dispatcher != null) {
            dispatcher.stopWorkerThreads();
            accessor.setRenderDispatcher(null);
        }
    }
}
