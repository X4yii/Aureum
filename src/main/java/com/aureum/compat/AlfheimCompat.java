package com.aureum.compat;

import com.aureum.AureumMod;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.Loader;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;

public final class AlfheimCompat {
    private static boolean initialized = false;
    private static boolean alfheimPresent = false;
    private static MethodHandle getLightingEngineHandle = null;
    private static MethodHandle processLightUpdatesHandle = null;
    private static int consecutiveFlushFailures = 0;

    private AlfheimCompat() {
    }

    public static void init() {
        if (initialized) {
            return;
        }
        initialized = true;
        try {
            alfheimPresent = Loader.isModLoaded("alfheim");
        } catch (Throwable ignored) {
            alfheimPresent = false;
        }
        if (!alfheimPresent) {
            return;
        }
        try {
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            for (Method m : World.class.getMethods()) {
                if (m.getName().contains("LightingEngine") && m.getParameterCount() == 0) {
                    getLightingEngineHandle = lookup.unreflect(m);
                    Class<?> engineCls = m.getReturnType();
                    Method proc = engineCls.getMethod("processLightUpdates");
                    processLightUpdatesHandle = lookup.unreflect(proc);
                    break;
                }
            }
            AureumMod.LOGGER.info("Alfheim Engine detected (directLightingFlush={}).", processLightUpdatesHandle != null);
        } catch (Throwable t) {
            AureumMod.LOGGER.info("Alfheim Engine detected; using standard getLightFor flush fallback.");
        }
    }

    public static boolean isAlfheimPresent() {
        if (!initialized) {
            init();
        }
        return alfheimPresent;
    }

    public static void flushWorldLighting(World world, int baseX, int baseY, int baseZ) {
        if (world == null) {
            return;
        }
        if (!initialized) {
            init();
        }
        if (alfheimPresent && getLightingEngineHandle != null && processLightUpdatesHandle != null && consecutiveFlushFailures < 5) {
            try {
                Object engine = getLightingEngineHandle.invoke(world);
                if (engine != null) {
                    processLightUpdatesHandle.invoke(engine);
                    consecutiveFlushFailures = 0;
                    return;
                }
            } catch (Throwable ignored) {
                consecutiveFlushFailures++;
            }
        }
        // Universal fallback (works with Alfheim, Phosphor, and vanilla): triggers lazy lighting flush.
        if (alfheimPresent) {
            BlockPos probe = new BlockPos(baseX + 8, Math.max(0, Math.min(255, baseY + 8)), baseZ + 8);
            world.getLightFor(EnumSkyBlock.BLOCK, probe);
            if (world.provider.hasSkyLight()) {
                world.getLightFor(EnumSkyBlock.SKY, probe);
            }
        }
    }
}
