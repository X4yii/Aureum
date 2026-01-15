package com.aureum.api.spi;

public final class AureumSpiRegistry {
    private static volatile IOcclusionHintProvider occlusionHintProvider = IOcclusionHintProvider.NO_OP;
    private static volatile IEntityRenderBudgetProvider entityRenderBudgetProvider = IEntityRenderBudgetProvider.NO_OP;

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
}
