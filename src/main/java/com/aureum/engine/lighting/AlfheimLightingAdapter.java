package com.aureum.engine.lighting;

import com.aureum.AureumMod;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import net.minecraftforge.fml.common.Loader;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;

public final class AlfheimLightingAdapter implements LightingEngineBridge {
    private static final String LIGHT_INFO_PROVIDER = "dev.redstudio.alfheim.api.ILightInfoProvider";
    private static final int MAX_CONSECUTIVE_FAILURES = 5;
    private static final long RETRY_COOLDOWN_NS = 30_000_000_000L;

    private final Class<?> lightInfoProviderClass;
    private final MethodHandle useNeighborBrightnessHandle;
    private final MethodHandle getLightOpacityHandle;
    private final MethodHandle getLightingEngineHandle;
    private final MethodHandle processLightUpdatesHandle;
    private volatile boolean directionalFailed;
    private int consecutiveFlushFailures;
    private long retryAfterNs;
    private boolean loggedFlushFailure;

    private AlfheimLightingAdapter(
            Class<?> lightInfoProviderClass,
            MethodHandle useNeighborBrightnessHandle,
            MethodHandle getLightOpacityHandle,
            MethodHandle getLightingEngineHandle,
            MethodHandle processLightUpdatesHandle
    ) {
        this.lightInfoProviderClass = lightInfoProviderClass;
        this.useNeighborBrightnessHandle = useNeighborBrightnessHandle;
        this.getLightOpacityHandle = getLightOpacityHandle;
        this.getLightingEngineHandle = getLightingEngineHandle;
        this.processLightUpdatesHandle = processLightUpdatesHandle;
    }

    public static AlfheimLightingAdapter tryCreate() {
        boolean loaded;
        try {
            loaded = Loader.isModLoaded("alfheim");
        } catch (Throwable ignored) {
            loaded = false;
        }
        ClassLoader cl = AlfheimLightingAdapter.class.getClassLoader();
        Class<?> providerCls = null;
        try {
            providerCls = Class.forName(LIGHT_INFO_PROVIDER, false, cl);
            loaded = true;
        } catch (Throwable ignored) {
        }
        if (!loaded) {
            return null;
        }

        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
        MethodHandle useNeighbor = null;
        MethodHandle getOpacity = null;
        if (providerCls != null) {
            try {
                Method mNeighbor = providerCls.getMethod(
                        "alfheim$useNeighborBrightness",
                        EnumFacing.class, IBlockAccess.class, BlockPos.class
                );
                Method mOpacity = providerCls.getMethod(
                        "alfheim$getLightOpacity",
                        EnumFacing.class, IBlockAccess.class, BlockPos.class
                );
                useNeighbor = lookup.unreflect(mNeighbor);
                getOpacity = lookup.unreflect(mOpacity);
            } catch (Throwable ignored) {
            }
        }

        MethodHandle getEngine = null;
        MethodHandle procUpdates = null;
        try {
            for (Method m : World.class.getMethods()) {
                if (m.getName().contains("LightingEngine") && m.getParameterCount() == 0) {
                    MethodHandle gh = lookup.unreflect(m);
                    Class<?> engineCls = m.getReturnType();
                    Method proc = engineCls.getMethod("processLightUpdates");
                    MethodHandle ph = lookup.unreflect(proc);
                    getEngine = gh;
                    procUpdates = ph;
                    break;
                }
            }
        } catch (Throwable ignored) {
        }

        return new AlfheimLightingAdapter(providerCls, useNeighbor, getOpacity, getEngine, procUpdates);
    }

    @Override
    public String name() {
        return "Alfheim";
    }

    @Override
    public String statusSummary() {
        return hasDirectionalLighting() ? "Alfheim (Directional)" : "Alfheim";
    }

    @Override
    public boolean handlesClientRelight() {
        return true;
    }

    @Override
    public byte[] resolveSectionLightData(
            Chunk chunk,
            ExtendedBlockStorage storage,
            int sectionY,
            EnumSkyBlock type,
            boolean hasSky
    ) {
        return VanillaLightingAdapter.INSTANCE.resolveSectionLightData(chunk, storage, sectionY, type, hasSky);
    }

    @Override
    public boolean hasDirectionalLighting() {
        return !directionalFailed && lightInfoProviderClass != null
                && useNeighborBrightnessHandle != null
                && getLightOpacityHandle != null;
    }

    @Override
    public boolean useDirectionalNeighborBrightness(
            IBlockState state,
            EnumFacing facing,
            IBlockAccess access,
            BlockPos pos
    ) {
        if (state == null) {
            return false;
        }
        if (hasDirectionalLighting() && facing != null && lightInfoProviderClass.isInstance(state)) {
            try {
                return (boolean) useNeighborBrightnessHandle.invoke(state, facing, access, pos);
            } catch (Throwable t) {
                directionalFailed = true;
                AureumMod.LOGGER.debug("Alfheim directional neighbor brightness probe disabled.", t);
            }
        }
        return state.useNeighborBrightness();
    }

    @Override
    public int getDirectionalLightOpacity(
            IBlockState state,
            EnumFacing facing,
            IBlockAccess access,
            BlockPos pos
    ) {
        if (state == null) {
            return 0;
        }
        if (hasDirectionalLighting() && facing != null && lightInfoProviderClass.isInstance(state)) {
            try {
                return (int) getLightOpacityHandle.invoke(state, facing, access, pos);
            } catch (Throwable t) {
                directionalFailed = true;
                AureumMod.LOGGER.debug("Alfheim directional opacity probe disabled.", t);
            }
        }
        return state.getLightOpacity(access, pos);
    }

    @Override
    public void flushLightingOnDemand(World world, int baseX, int baseY, int baseZ) {
        if (world == null) {
            return;
        }
        if (getLightingEngineHandle != null && processLightUpdatesHandle != null) {
            long now = System.nanoTime();
            if (consecutiveFlushFailures >= MAX_CONSECUTIVE_FAILURES && now >= retryAfterNs) {
                consecutiveFlushFailures = 0;
            }
            if (consecutiveFlushFailures < MAX_CONSECUTIVE_FAILURES) {
                try {
                    Object engine = getLightingEngineHandle.invoke(world);
                    if (engine != null) {
                        processLightUpdatesHandle.invoke(engine);
                        consecutiveFlushFailures = 0;
                        return;
                    }
                } catch (Throwable t) {
                    consecutiveFlushFailures++;
                    if (!loggedFlushFailure) {
                        loggedFlushFailure = true;
                        AureumMod.LOGGER.warn("Alfheim direct lighting flush failed; falling back to getLightFor.", t);
                    }
                    if (consecutiveFlushFailures >= MAX_CONSECUTIVE_FAILURES) {
                        retryAfterNs = now + RETRY_COOLDOWN_NS;
                    }
                }
            }
        }
        BlockPos probe = new BlockPos(baseX + 8, Math.max(0, Math.min(255, baseY + 8)), baseZ + 8);
        world.getLightFor(EnumSkyBlock.BLOCK, probe);
        if (world.provider.hasSkyLight()) {
            world.getLightFor(EnumSkyBlock.SKY, probe);
        }
    }
}
