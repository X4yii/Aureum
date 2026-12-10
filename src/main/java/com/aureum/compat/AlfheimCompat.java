package com.aureum.compat;

import com.aureum.engine.lighting.LightingEngineRegistry;
import net.minecraft.world.World;

public final class AlfheimCompat {
    private AlfheimCompat() {
    }

    public static void init() {
        LightingEngineRegistry.active();
    }

    public static boolean isAlfheimPresent() {
        return LightingEngineRegistry.isAlfheimActive();
    }

    public static void flushWorldLighting(World world, int baseX, int baseY, int baseZ) {
        LightingEngineRegistry.active().flushLightingOnDemand(world, baseX, baseY, baseZ);
    }
}
