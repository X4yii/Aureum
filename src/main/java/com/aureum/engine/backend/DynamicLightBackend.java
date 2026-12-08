package com.aureum.engine.backend;

import com.aureum.config.EngineConfig;
import com.aureum.features.dynamiclights.DynamicLightManager;
import com.aureum.features.dynamiclights.OpacityVolumeGrid;
import net.minecraft.client.multiplayer.WorldClient;

public interface DynamicLightBackend {
    default void setDynamicLightMode(EngineConfig.DynamicLightMode mode) {
    }

    void uploadDynamicLights(DynamicLightManager manager, int camBlockX, int camBlockY, int camBlockZ);

    default void updateDynamicLightVolume(
            WorldClient world,
            DynamicLightManager manager,
            int camBlockX, int camBlockY, int camBlockZ,
            EngineConfig.DynamicLightMode mode
    ) {
    }

    default void markDynamicLightBlockDirty(WorldClient world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
    }

    default void markDynamicLightChunkLoaded(WorldClient world, int chunkX, int chunkZ) {
    }

    default OpacityVolumeGrid getOpacityVolumeGrid() {
        return null;
    }

    default int sampleDynamicLightLightmapCoord(double x, double y, double z, boolean smoothLight) {
        return 0;
    }

    default void bindDynamicLightVolume() {
    }

    default void unbindDynamicLightVolume() {
    }

    default boolean bindDynamicLightsUbo() {
        return false;
    }

    default void unbindDynamicLightsUbo() {
    }
}
