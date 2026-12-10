package com.aureum.compat.ecosystem;

import com.aureum.AureumMod;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BlockModelShapes;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.util.EnumBlockRenderType;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;

public final class DynamicModelCompatBridge {
    private static final String VFIX_MODEL_HOLDER = "org.embeddedt.vintagefix.dynamicresources.IModelHoldingBlockState";

    private static volatile boolean initialized;
    private static volatile boolean vintageFixDynamicResources;
    private static volatile Class<?> holderInterface;
    private static volatile MethodHandle getModelHandle;
    private static volatile boolean handleFailed;

    private DynamicModelCompatBridge() {
    }

    public static void init() {
        if (!initialized) {
            initialize();
        }
    }

    public static boolean isVintageFixDynamicResourcesActive() {
        if (!initialized) {
            initialize();
        }
        return vintageFixDynamicResources;
    }

    public static boolean shouldPrewarmPalettes() {
        return isVintageFixDynamicResourcesActive()
                && AureumMod.getConfig().enableVintageFixPalettePrewarm;
    }

    public static String statusSummary() {
        if (!isVintageFixDynamicResourcesActive()) {
            return "Standard";
        }
        return AureumMod.getConfig().enableVintageFixPalettePrewarm
                ? "VintageFix (Prewarm Active)"
                : "VintageFix (Prewarm Off)";
    }

    public static IBakedModel getCachedModelFast(IBlockState state) {
        if (state == null || handleFailed || !isVintageFixDynamicResourcesActive()) {
            return null;
        }
        Class<?> iface = holderInterface;
        MethodHandle getter = getModelHandle;
        if (iface == null || getter == null || !iface.isInstance(state)) {
            return null;
        }
        try {
            return (IBakedModel) getter.invoke(state);
        } catch (Throwable t) {
            handleFailed = true;
            AureumMod.LOGGER.debug("VintageFix cached model probe failed; falling back to BlockModelShapes.", t);
            return null;
        }
    }

    public static IBakedModel[] prewarmPalette(BlockModelShapes shapes, IBlockState[] palette, int paletteSize) {
        if (shapes == null || palette == null || paletteSize <= 0 || !shouldPrewarmPalettes()) {
            return null;
        }
        int count = Math.min(paletteSize, palette.length);
        IBakedModel[] models = new IBakedModel[count];
        for (int i = 0; i < count; i++) {
            IBlockState state = palette[i];
            if (state == null) {
                continue;
            }
            try {
                Material mat = state.getMaterial();
                if (mat == null || mat == Material.AIR || mat.isLiquid()) {
                    continue;
                }
                if (state.getRenderType() != EnumBlockRenderType.MODEL) {
                    continue;
                }
            } catch (Throwable ignored) {
                continue;
            }
            IBakedModel cached = getCachedModelFast(state);
            if (cached != null) {
                models[i] = cached;
            } else {
                try {
                    models[i] = shapes.getModelForState(state);
                } catch (Throwable ignored) {
                }
            }
        }
        return models;
    }

    private static synchronized void initialize() {
        if (initialized) {
            return;
        }
        try {
            ClassLoader cl = DynamicModelCompatBridge.class.getClassLoader();
            Class<?> iface = Class.forName(VFIX_MODEL_HOLDER, false, cl);
            Method getter = iface.getMethod("vfix$getModel");
            MethodHandle mh = MethodHandles.publicLookup().unreflect(getter);
            holderInterface = iface;
            getModelHandle = mh;
            vintageFixDynamicResources = true;
            AureumMod.LOGGER.info("VintageFix dynamic resources detected; client-thread palette prewarm enabled.");
        } catch (Throwable ignored) {
            vintageFixDynamicResources = false;
        } finally {
            initialized = true;
        }
    }

    static void resetForTesting() {
        initialized = false;
        vintageFixDynamicResources = false;
        holderInterface = null;
        getModelHandle = null;
        handleFailed = false;
    }
}
