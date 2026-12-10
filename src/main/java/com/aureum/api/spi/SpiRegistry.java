package com.aureum.api.spi;

import com.aureum.api.ExperimentalApi;
import com.aureum.api.IRenderExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

@ExperimentalApi
public final class SpiRegistry {
    private static final List<IOcclusionHintProvider> OCCLUSION_PROVIDERS = new ArrayList<>();
    private static final List<IEntityRenderBudgetProvider> ENTITY_BUDGET_PROVIDERS = new ArrayList<>();
    private static volatile IOcclusionHintProvider occlusionHintProvider = IOcclusionHintProvider.NO_OP;
    private static volatile IEntityRenderBudgetProvider entityRenderBudgetProvider = IEntityRenderBudgetProvider.NO_OP;
    private static final CopyOnWriteArrayList<IRenderExtension> RENDER_EXTENSIONS = new CopyOnWriteArrayList<>();
    private static volatile List<IRenderExtension> cachedRenderExtensions = List.of();

    private SpiRegistry() {
    }

    public static synchronized void setOcclusionHintProvider(IOcclusionHintProvider provider) {
        OCCLUSION_PROVIDERS.clear();
        if (provider != null && provider != IOcclusionHintProvider.NO_OP) {
            OCCLUSION_PROVIDERS.add(provider);
        }
        rebuildOcclusionProvider();
    }

    public static synchronized void addOcclusionHintProvider(IOcclusionHintProvider provider) {
        if (provider == null || provider == IOcclusionHintProvider.NO_OP || OCCLUSION_PROVIDERS.contains(provider)) {
            return;
        }
        OCCLUSION_PROVIDERS.add(provider);
        rebuildOcclusionProvider();
    }

    public static synchronized void removeOcclusionHintProvider(IOcclusionHintProvider provider) {
        if (provider != null && OCCLUSION_PROVIDERS.remove(provider)) {
            rebuildOcclusionProvider();
        }
    }

    private static void rebuildOcclusionProvider() {
        int size = OCCLUSION_PROVIDERS.size();
        if (size == 0) {
            occlusionHintProvider = IOcclusionHintProvider.NO_OP;
        } else if (size == 1) {
            occlusionHintProvider = OCCLUSION_PROVIDERS.get(0);
        } else {
            IOcclusionHintProvider[] snapshot = OCCLUSION_PROVIDERS.toArray(new IOcclusionHintProvider[0]);
            occlusionHintProvider = (cx, sy, cz) -> {
                for (int i = 0; i < snapshot.length; i++) {
                    if (snapshot[i].isSectionKnownOccludedOrEmpty(cx, sy, cz)) {
                        return true;
                    }
                }
                return false;
            };
        }
    }

    public static IOcclusionHintProvider getOcclusionHintProvider() {
        return occlusionHintProvider;
    }

    public static synchronized void setEntityRenderBudgetProvider(IEntityRenderBudgetProvider provider) {
        ENTITY_BUDGET_PROVIDERS.clear();
        if (provider != null && provider != IEntityRenderBudgetProvider.NO_OP) {
            ENTITY_BUDGET_PROVIDERS.add(provider);
        }
        rebuildEntityBudgetProvider();
    }

    public static synchronized void addEntityRenderBudgetProvider(IEntityRenderBudgetProvider provider) {
        if (provider == null || provider == IEntityRenderBudgetProvider.NO_OP || ENTITY_BUDGET_PROVIDERS.contains(provider)) {
            return;
        }
        ENTITY_BUDGET_PROVIDERS.add(provider);
        rebuildEntityBudgetProvider();
    }

    public static synchronized void removeEntityRenderBudgetProvider(IEntityRenderBudgetProvider provider) {
        if (provider != null && ENTITY_BUDGET_PROVIDERS.remove(provider)) {
            rebuildEntityBudgetProvider();
        }
    }

    private static void rebuildEntityBudgetProvider() {
        int size = ENTITY_BUDGET_PROVIDERS.size();
        if (size == 0) {
            entityRenderBudgetProvider = IEntityRenderBudgetProvider.NO_OP;
        } else if (size == 1) {
            entityRenderBudgetProvider = ENTITY_BUDGET_PROVIDERS.get(0);
        } else {
            IEntityRenderBudgetProvider[] snapshot = ENTITY_BUDGET_PROVIDERS.toArray(new IEntityRenderBudgetProvider[0]);
            entityRenderBudgetProvider = entityId -> {
                for (int i = 0; i < snapshot.length; i++) {
                    if (snapshot[i].isEntitySleeping(entityId)) {
                        return true;
                    }
                }
                return false;
            };
        }
    }

    public static IEntityRenderBudgetProvider getEntityRenderBudgetProvider() {
        return entityRenderBudgetProvider;
    }

    public static synchronized void registerRenderExtension(IRenderExtension extension) {
        if (extension != null && RENDER_EXTENSIONS.addIfAbsent(extension)) {
            cachedRenderExtensions = List.copyOf(RENDER_EXTENSIONS);
        }
    }

    public static synchronized void unregisterRenderExtension(IRenderExtension extension) {
        if (extension != null && RENDER_EXTENSIONS.remove(extension)) {
            cachedRenderExtensions = RENDER_EXTENSIONS.isEmpty() ? List.of() : List.copyOf(RENDER_EXTENSIONS);
        }
    }

    public static List<IRenderExtension> getRenderExtensions() {
        return cachedRenderExtensions;
    }
}
