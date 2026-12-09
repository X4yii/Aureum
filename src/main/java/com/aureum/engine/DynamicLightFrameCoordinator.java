package com.aureum.engine;

import com.aureum.config.EngineConfig;
import com.aureum.config.HardwareAutoConfigurator;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.engine.culling.FrustumCuller;
import com.aureum.engine.lighting.LightingEngineRegistry;
import com.aureum.features.dynamiclights.DynamicLightManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;

public final class DynamicLightFrameCoordinator {
    private final DynamicLightManager manager = new DynamicLightManager();
    private boolean renderingHand = false;
    private boolean renderingParticles = false;
    private boolean samplingStaticLightOnly = false;
    private volatile boolean activeDynamicLightsPresent = false;

    public void reset() {
        renderingHand = false;
        renderingParticles = false;
        samplingStaticLightOnly = false;
        activeDynamicLightsPresent = false;
        manager.reset();
    }

    public void beginFrameFlags() {
        renderingHand = false;
        renderingParticles = false;
        samplingStaticLightOnly = false;
    }

    public void onClientTick(WorldClient world, EngineConfig cfg) {
        if (world == null || cfg == null || cfg.dynamicLightMode == EngineConfig.DynamicLightMode.OFF
                || isDeferredToExternal(cfg)) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        Entity view = mc != null ? mc.getRenderViewEntity() : null;
        if (view == null && mc != null) {
            view = mc.player;
        }
        if (view == null) {
            return;
        }
        manager.onClientTick(world, view.posX, view.posY, view.posZ, cfg.dynamicLightScanIntervalTicks);
    }

    public void updateFrame(
            WorldClient world,
            ChunkRenderBackend backend,
            CameraState camera,
            FrustumCuller frustum,
            EngineConfig cfg,
            HardwareAutoConfigurator.RuntimeSettings runtime,
            double entityX, double entityY, double entityZ,
            double partialTicks
    ) {
        if (backend == null) {
            if (activeDynamicLightsPresent) {
                manager.clearActiveLights();
                activeDynamicLightsPresent = false;
            }
            return;
        }
        boolean deferred = isDeferredToExternal(cfg);
        if (!deferred && world != null && cfg != null && cfg.dynamicLightMode != EngineConfig.DynamicLightMode.OFF
                && runtime != null && runtime.maxDynamicLights() > 0) {
            int camBlockX = (int) Math.floor(entityX);
            int camBlockY = (int) Math.floor(entityY);
            int camBlockZ = (int) Math.floor(entityZ);
            manager.update(world, camera, frustum, runtime.maxDynamicLights(), partialTicks, cfg.disableLightsInLiquids);
            activeDynamicLightsPresent = manager.getActiveCount() > 0;
            backend.uploadDynamicLights(manager, camBlockX, camBlockY, camBlockZ);
            backend.updateDynamicLightVolume(world, manager, camBlockX, camBlockY, camBlockZ, cfg.dynamicLightMode);
        } else if (activeDynamicLightsPresent) {
            manager.clearActiveLights();
            backend.uploadDynamicLights(manager, 0, 0, 0);
            backend.updateDynamicLightVolume(world, manager, 0, 0, 0, EngineConfig.DynamicLightMode.OFF);
            activeDynamicLightsPresent = false;
        }
    }

    public static boolean isDeferredToExternal(EngineConfig cfg) {
        return cfg != null
                && cfg.autoDeferDynamicLightsToPulsar
                && LightingEngineRegistry.active().isExternalDynamicLightingActive();
    }

    public void setRenderingHand(boolean renderingHand) {
        this.renderingHand = renderingHand;
        if (!renderingHand) {
            this.samplingStaticLightOnly = false;
        }
    }

    public boolean isRenderingHand() {
        return renderingHand;
    }

    public void setRenderingParticles(boolean renderingParticles) {
        this.renderingParticles = renderingParticles;
        if (!renderingParticles) {
            this.samplingStaticLightOnly = false;
        }
    }

    public void setSamplingStaticLightOnly(boolean samplingStaticLightOnly) {
        this.samplingStaticLightOnly = samplingStaticLightOnly;
    }

    public boolean isSamplingStaticLightOnly() {
        return samplingStaticLightOnly;
    }

    public boolean hasActiveLights() {
        return activeDynamicLightsPresent;
    }

    public boolean isApplyingEntityDynamicLight(boolean renderingEntities, boolean rendererActive) {
        return activeDynamicLightsPresent
                && (renderingEntities || renderingHand || renderingParticles)
                && rendererActive;
    }

    public int getActiveCount() {
        return manager.getActiveCount();
    }

    public int sampleLightmapCoord(ChunkRenderBackend backend, boolean rendererActive, double x, double y, double z) {
        return sampleLightmapCoord(backend, rendererActive, x, y, z, false);
    }

    public int sampleLightmapCoord(
            ChunkRenderBackend backend,
            boolean rendererActive,
            double x, double y, double z,
            boolean isSelfEntity
    ) {
        if (!rendererActive || !activeDynamicLightsPresent) {
            return 0;
        }
        int direct = manager.sampleDirectLightmapCoord(x, y, z, renderingHand || isSelfEntity);
        if (backend == null) {
            return direct;
        }
        Minecraft mc = Minecraft.getMinecraft();
        boolean smooth = mc == null || mc.gameSettings.ambientOcclusion != 0;
        int readback = backend.sampleDynamicLightLightmapCoord(x, y, z, smooth);
        return Math.max(readback, direct);
    }
}
