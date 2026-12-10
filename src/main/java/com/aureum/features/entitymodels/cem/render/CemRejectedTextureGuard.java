package com.aureum.features.entitymodels.cem.render;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.client.resources.DefaultResourcePack;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.EntityHorse;
import net.minecraft.util.ResourceLocation;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public final class CemRejectedTextureGuard {
    public static final int MAX_FALLBACK_CACHE = 256;
    private static final ResourceLocation NO_FALLBACK = new ResourceLocation("aureum", "internal/no_fallback");

    private final Set<Class<? extends Entity>> rejectedClasses = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Class<? extends Entity>> rejectedWoolClasses = Collections.newSetFromMap(new IdentityHashMap<>());
    private final LinkedHashMap<ResourceLocation, ResourceLocation> fallbackCache =
            new LinkedHashMap<>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<ResourceLocation, ResourceLocation> eldest) {
                    if (size() <= MAX_FALLBACK_CACHE) {
                        return false;
                    }
                    deleteFallbackTexture(eldest.getValue());
                    return true;
                }
            };

    public void markRejected(Class<? extends Entity> entityClass) {
        markRejected(entityClass, "");
    }

    public void markRejected(Class<? extends Entity> entityClass, String adapterName) {
        if (entityClass == null) {
            return;
        }
        if ("sheep_wool".equals(adapterName)) {
            rejectedWoolClasses.add(entityClass);
        } else {
            rejectedClasses.add(entityClass);
        }
    }

    public boolean isRejected(Class<? extends Entity> entityClass) {
        return entityClass != null && (rejectedClasses.contains(entityClass) || rejectedWoolClasses.contains(entityClass));
    }

    public int getFallbackCacheSize() {
        return fallbackCache.size();
    }

    public ResourceLocation resolveSafeTexture(Entity entity, ResourceLocation baseTexture) {
        if (entity == null || baseTexture == null || (rejectedClasses.isEmpty() && rejectedWoolClasses.isEmpty())) {
            return baseTexture;
        }
        boolean isWoolTexture = baseTexture.getPath().contains("sheep_fur");
        boolean rejected = isWoolTexture
                ? rejectedWoolClasses.contains(entity.getClass())
                : rejectedClasses.contains(entity.getClass());
        if (!rejected) {
            return baseTexture;
        }
        ResourceLocation cached = fallbackCache.get(baseTexture);
        if (cached != null) {
            return cached == NO_FALLBACK ? baseTexture : cached;
        }
        ResourceLocation built = buildVanillaFallback(entity, baseTexture);
        fallbackCache.put(baseTexture, built != null ? built : NO_FALLBACK);
        return built != null ? built : baseTexture;
    }

    private static void deleteFallbackTexture(ResourceLocation loc) {
        if (loc == null || loc == NO_FALLBACK) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        TextureManager tm = mc != null ? mc.getTextureManager() : null;
        if (tm != null) {
            tm.deleteTexture(loc);
        }
    }

    public void clear() {
        Minecraft mc = Minecraft.getMinecraft();
        TextureManager tm = mc != null ? mc.getTextureManager() : null;
        if (tm != null && !fallbackCache.isEmpty()) {
            for (ResourceLocation loc : fallbackCache.values()) {
                if (loc != null && loc != NO_FALLBACK) {
                    tm.deleteTexture(loc);
                }
            }
        }
        fallbackCache.clear();
        rejectedClasses.clear();
        rejectedWoolClasses.clear();
    }

    private static ResourceLocation buildVanillaFallback(Entity entity, ResourceLocation baseTexture) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || mc.defaultResourcePack == null || mc.getTextureManager() == null) {
            return null;
        }
        DefaultResourcePack defaultPack = mc.defaultResourcePack;
        try {
            BufferedImage img = null;
            if (entity instanceof EntityHorse horse && baseTexture.getPath().startsWith("horse/")) {
                img = composeHorseTexture(defaultPack, horse.getVariantTexturePaths());
            } else if (defaultPack.resourceExists(baseTexture)) {
                try (InputStream is = defaultPack.getInputStream(baseTexture)) {
                    img = TextureUtil.readBufferedImage(is);
                }
            }
            if (img == null) {
                return null;
            }
            return mc.getTextureManager().getDynamicTextureLocation("aureum_cem_vanilla", new DynamicTexture(img));
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    private static BufferedImage composeHorseTexture(DefaultResourcePack defaultPack, String[] layerPaths) throws IOException {
        if (layerPaths == null || layerPaths.length == 0) {
            return null;
        }
        BufferedImage canvas = null;
        Graphics2D graphics = null;
        try {
            for (String path : layerPaths) {
                if (path == null || path.isEmpty()) {
                    continue;
                }
                ResourceLocation layerLoc = new ResourceLocation(path);
                if (!defaultPack.resourceExists(layerLoc)) {
                    continue;
                }
                BufferedImage layer;
                try (InputStream is = defaultPack.getInputStream(layerLoc)) {
                    layer = TextureUtil.readBufferedImage(is);
                }
                if (layer == null) {
                    continue;
                }
                if (canvas == null) {
                    canvas = new BufferedImage(layer.getWidth(), layer.getHeight(), BufferedImage.TYPE_INT_ARGB);
                    graphics = canvas.createGraphics();
                }
                graphics.drawImage(layer, 0, 0, null);
            }
        } finally {
            if (graphics != null) {
                graphics.dispose();
            }
        }
        return canvas;
    }
}
