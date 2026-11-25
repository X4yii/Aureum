package com.aureum.api.spi;

import com.aureum.api.AureumExperimentalApi;
import com.aureum.api.IRenderExtension;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

@AureumExperimentalApi
public final class AureumSpiRegistry {
    private static volatile IOcclusionHintProvider occlusionHintProvider = IOcclusionHintProvider.NO_OP;
    private static volatile IEntityRenderBudgetProvider entityRenderBudgetProvider = IEntityRenderBudgetProvider.NO_OP;
    private static final CopyOnWriteArrayList<IRenderExtension> RENDER_EXTENSIONS = new CopyOnWriteArrayList<>();

    private AureumSpiRegistry() {
    }

    public static synchronized void setOcclusionHintProvider(IOcclusionHintProvider provider) {
        occlusionHintProvider = provider != null ? provider : IOcclusionHintProvider.NO_OP;
    }

    public static synchronized void addOcclusionHintProvider(IOcclusionHintProvider provider) {
        if (provider == null || provider == IOcclusionHintProvider.NO_OP) {
            return;
        }
        IOcclusionHintProvider prev = occlusionHintProvider;
        if (prev == IOcclusionHintProvider.NO_OP) {
            occlusionHintProvider = provider;
        } else {
            occlusionHintProvider = (cx, sy, cz) -> prev.isSectionKnownOccludedOrEmpty(cx, sy, cz)
                    || provider.isSectionKnownOccludedOrEmpty(cx, sy, cz);
        }
    }

    public static IOcclusionHintProvider getOcclusionHintProvider() {
        return occlusionHintProvider;
    }

    public static synchronized void setEntityRenderBudgetProvider(IEntityRenderBudgetProvider provider) {
        entityRenderBudgetProvider = provider != null ? provider : IEntityRenderBudgetProvider.NO_OP;
    }

    public static synchronized void addEntityRenderBudgetProvider(IEntityRenderBudgetProvider provider) {
        if (provider == null || provider == IEntityRenderBudgetProvider.NO_OP) {
            return;
        }
        IEntityRenderBudgetProvider prev = entityRenderBudgetProvider;
        if (prev == IEntityRenderBudgetProvider.NO_OP) {
            entityRenderBudgetProvider = provider;
        } else {
            entityRenderBudgetProvider = entityId -> prev.isEntitySleeping(entityId) || provider.isEntitySleeping(entityId);
        }
    }

    public static IEntityRenderBudgetProvider getEntityRenderBudgetProvider() {
        return entityRenderBudgetProvider;
    }

    public static void registerRenderExtension(IRenderExtension extension) {
        if (extension != null) {
            RENDER_EXTENSIONS.addIfAbsent(extension);
        }
    }

    public static void unregisterRenderExtension(IRenderExtension extension) {
        if (extension != null) {
            RENDER_EXTENSIONS.remove(extension);
        }
    }

    public static List<IRenderExtension> getRenderExtensions() {
        return Collections.unmodifiableList(RENDER_EXTENSIONS);
    }
}
