package com.aureum.api.spi;

import com.aureum.api.IRenderExtension;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public final class AureumSpiRegistry {
    private static volatile IOcclusionHintProvider occlusionHintProvider = IOcclusionHintProvider.NO_OP;
    private static volatile IEntityRenderBudgetProvider entityRenderBudgetProvider = IEntityRenderBudgetProvider.NO_OP;
    private static final CopyOnWriteArrayList<IRenderExtension> RENDER_EXTENSIONS = new CopyOnWriteArrayList<>();

    private AureumSpiRegistry() {
    }

    public static void setOcclusionHintProvider(IOcclusionHintProvider provider) {
        occlusionHintProvider = provider != null ? provider : IOcclusionHintProvider.NO_OP;
    }

    public static IOcclusionHintProvider getOcclusionHintProvider() {
        return occlusionHintProvider;
    }

    public static void setEntityRenderBudgetProvider(IEntityRenderBudgetProvider provider) {
        entityRenderBudgetProvider = provider != null ? provider : IEntityRenderBudgetProvider.NO_OP;
    }

    public static IEntityRenderBudgetProvider getEntityRenderBudgetProvider() {
        return entityRenderBudgetProvider;
    }

    public static void registerRenderExtension(IRenderExtension extension) {
        if (extension != null) {
            RENDER_EXTENSIONS.addIfAbsent(extension);
        }
    }

    public static List<IRenderExtension> getRenderExtensions() {
        return Collections.unmodifiableList(RENDER_EXTENSIONS);
    }
}
