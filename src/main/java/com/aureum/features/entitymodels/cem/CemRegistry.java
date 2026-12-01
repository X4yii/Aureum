package com.aureum.features.entitymodels.cem;

import com.aureum.AureumMod;
import com.aureum.core.ResourcePackScanner;
import com.aureum.features.entitymodels.cem.adapter.CemAppliedHandle;
import com.aureum.features.entitymodels.cem.adapter.CemModelAdapter;
import com.aureum.features.entitymodels.cem.adapter.CemModelAdapterRegistry;
import com.aureum.features.entitymodels.cem.model.CemModelDefinition;
import com.aureum.features.entitymodels.cem.model.CemParser;
import com.aureum.features.entitymodels.cem.render.CemModelBuilder;
import com.aureum.features.entitymodels.cem.render.CemRejectedTextureGuard;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.IResourceManagerReloadListener;
import net.minecraft.entity.Entity;
import net.minecraft.util.ResourceLocation;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class CemRegistry implements IResourceManagerReloadListener {
    private static final CemRegistry INSTANCE = new CemRegistry();
    private static final String[] CEM_PREFIXES = {"mcpatcher/cem/", "optifine/cem/"};

    private record AppliedEntry(CemAppliedHandle handle, CemModelBuilder.BuiltModel builtModel) {
    }

    private volatile Map<String, CemModelDefinition> definitions = Collections.emptyMap();
    private volatile boolean pendingApply;
    private final List<AppliedEntry> appliedEntries = new ArrayList<>();
    private final Map<Class<? extends Entity>, ResourceLocation> customTexturesByEntity = new IdentityHashMap<>();
    private final CemRejectedTextureGuard rejectedTextureGuard = new CemRejectedTextureGuard();

    private CemRegistry() {
    }

    public static CemRegistry getInstance() {
        return INSTANCE;
    }

    public boolean hasActiveDefinitions() {
        return !definitions.isEmpty() || !appliedEntries.isEmpty() || pendingApply;
    }

    public void shutdown() {
        restoreAllApplied();
        customTexturesByEntity.clear();
        definitions = Collections.emptyMap();
        pendingApply = false;
    }

    public void clearWorldCache() {
        for (int i = 0, n = appliedEntries.size(); i < n; i++) {
            appliedEntries.get(i).builtModel().sharedState().clear();
        }
    }

    public ResourceLocation resolveCustomTexture(Entity entity, ResourceLocation baseTexture) {
        if (!AureumMod.getConfig().enableCem || entity == null) {
            return baseTexture;
        }
        if (!customTexturesByEntity.isEmpty()) {
            ResourceLocation custom = customTexturesByEntity.get(entity.getClass());
            if (custom != null) {
                return custom;
            }
        }
        return rejectedTextureGuard.resolveSafeTexture(entity, baseTexture);
    }

    public ResourceLocation resolveRejectedSafeTexture(Entity entity, ResourceLocation baseTexture) {
        if (!AureumMod.getConfig().enableCem || entity == null) {
            return baseTexture;
        }
        return rejectedTextureGuard.resolveSafeTexture(entity, baseTexture);
    }

    @Override
    public void onResourceManagerReload(IResourceManager resourceManager) {
        restoreAllApplied();
        customTexturesByEntity.clear();
        Map<String, CemModelDefinition> loaded = new HashMap<>();

        java.util.Set<String> domains = resourceManager.getResourceDomains();
        if (domains == null || domains.isEmpty()) {
            domains = Collections.singleton("minecraft");
        }
        for (String domain : domains) {
            for (String prefix : CEM_PREFIXES) {
                List<ResourceLocation> jems = ResourcePackScanner.findResources(domain, prefix, ".jem");
                for (ResourceLocation loc : jems) {
                    String name = extractEntityName(loc.getPath());
                    if (name == null || name.isEmpty()) {
                        continue;
                    }
                    try (IResource res = resourceManager.getResource(loc);
                         InputStream is = res.getInputStream()) {
                        CemModelDefinition def = CemParser.parseJem(loc, name, is, resourceManager);
                        if (def != null && !def.getRootParts().isEmpty()) {
                            loaded.put(name, def);
                        }
                    } catch (IOException | RuntimeException e) {
                        AureumMod.LOGGER.warn("Failed to parse CEM model {}: {}", loc, e.getMessage());
                    }
                }
            }
        }

        this.definitions = loaded;
        if (!loaded.isEmpty()) {
            AureumMod.LOGGER.info("Loaded {} custom entity model definitions", loaded.size());
        }
        applyAllModels();
    }

    public void reapplyAll() {
        restoreAllApplied();
        customTexturesByEntity.clear();
        if (AureumMod.getConfig().enableCem) {
            applyAllModels();
        } else {
            pendingApply = false;
        }
    }

    public void ensureApplied() {
        if (!pendingApply || !AureumMod.getConfig().enableCem) {
            return;
        }
        applyAllModels();
    }

    private void restoreAllApplied() {
        for (int i = 0, n = appliedEntries.size(); i < n; i++) {
            AppliedEntry entry = appliedEntries.get(i);
            entry.handle().restore();
            entry.builtModel().dispose();
        }
        appliedEntries.clear();
        rejectedTextureGuard.clear();
    }

    private void applyAllModels() {
        if (!AureumMod.getConfig().enableCem || definitions.isEmpty()) {
            pendingApply = false;
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || mc.getRenderManager() == null) {
            pendingApply = true;
            return;
        }
        Map<Class<? extends Entity>, Render<? extends Entity>> renderMap = mc.getRenderManager().entityRenderMap;
        if (renderMap == null || renderMap.isEmpty()) {
            pendingApply = true;
            return;
        }
        pendingApply = false;

        int appliedCount = 0;
        for (CemModelAdapter adapter : CemModelAdapterRegistry.getAllAdapters()) {
            CemModelDefinition def = resolveDefinitionForAdapter(adapter.primaryName());
            if (def == null) {
                continue;
            }
            Render<? extends Entity> render = renderMap.get(adapter.entityClass());
            if (!(render instanceof RenderLivingBase<?> livingRender)) {
                continue;
            }
            ModelBase freshModel = adapter.makeModel();
            if (freshModel == null) {
                continue;
            }
            CemModelBuilder.BuiltModel built = CemModelBuilder.build(freshModel, adapter, def);
            if (built == null) {
                rejectedTextureGuard.markRejected(adapter.entityClass(), adapter.primaryName());
                continue;
            }
            CemAppliedHandle handle = adapter.apply(livingRender, built.model(), def.getShadowSize());
            if (handle == null) {
                built.dispose();
                continue;
            }
            appliedEntries.add(new AppliedEntry(handle, built));
            if (def.getTextureLocation() != null && adapter.supportsEntityTextureOverride()) {
                customTexturesByEntity.put(adapter.entityClass(), def.getTextureLocation());
            }
            appliedCount++;
        }
        if (appliedCount > 0) {
            AureumMod.LOGGER.info("Applied {} custom entity models", appliedCount);
        }
    }

    private CemModelDefinition resolveDefinitionForAdapter(String primaryName) {
        CemModelDefinition direct = definitions.get(primaryName);
        if (direct != null) {
            return direct;
        }
        String alias = switch (primaryName) {
            case "snow_golem" -> "snowman";
            case "snowman" -> "snow_golem";
            case "evocation_illager" -> "evoker";
            case "evoker" -> "evocation_illager";
            case "vindication_illager" -> "vindicator";
            case "vindicator" -> "vindication_illager";
            case "dragon" -> "ender_dragon";
            case "ender_dragon" -> "dragon";
            default -> null;
        };
        return alias != null ? definitions.get(alias) : null;
    }

    private static String extractEntityName(String path) {
        int slash = path.lastIndexOf('/');
        String file = slash >= 0 ? path.substring(slash + 1) : path;
        if (file.endsWith(".jem")) {
            file = file.substring(0, file.length() - 4);
        }
        return file.toLowerCase(Locale.ROOT);
    }
}
