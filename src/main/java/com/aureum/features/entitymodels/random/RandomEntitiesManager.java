package com.aureum.features.entitymodels.random;

import com.aureum.AureumMod;
import com.aureum.core.ResourcePackScanner;
import it.unimi.dsi.fastutil.ints.Int2IntLinkedOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.IResourceManagerReloadListener;
import net.minecraft.entity.Entity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.biome.Biome;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class RandomEntitiesManager implements IResourceManagerReloadListener {
    private static final RandomEntitiesManager INSTANCE = new RandomEntitiesManager();
    private static final String[] MOB_PREFIXES = {"mcpatcher/mob/", "optifine/mob/", "optifine/random/entity/"};
    public static final int MAX_CACHED_ENTITIES = 4096;

    private record SpawnInfo(Biome biome, int y) {
    }

    private static final class TextureVariantSet {
        final String prefixRoot;
        final List<RandomEntityRule> rules;
        final Map<Integer, ResourceLocation> indexedTextures;
        final int[] implicitSkins;
        final boolean hasDynamicRules;
        final Int2IntLinkedOpenHashMap staticSkinCache = new Int2IntLinkedOpenHashMap(64);

        TextureVariantSet(String prefixRoot, List<RandomEntityRule> rules, Map<Integer, ResourceLocation> indexedTextures) {
            this.prefixRoot = prefixRoot;
            this.rules = rules;
            this.indexedTextures = indexedTextures;
            this.staticSkinCache.defaultReturnValue(-1);
            boolean dynamic = false;
            for (int i = 0, n = rules.size(); i < n; i++) {
                if (rules.get(i).isDynamic()) {
                    dynamic = true;
                    break;
                }
            }
            this.hasDynamicRules = dynamic;

            List<Integer> list = new ArrayList<>();
            list.add(1);
            for (int k : indexedTextures.keySet()) {
                if (k >= 2) {
                    list.add(k);
                }
            }
            Collections.sort(list);
            this.implicitSkins = new int[list.size()];
            for (int i = 0; i < list.size(); i++) {
                this.implicitSkins[i] = list.get(i);
            }
        }

        ResourceLocation getSkin(ResourceLocation base, int skinIndex) {
            if (skinIndex <= 1) {
                ResourceLocation override1 = indexedTextures.get(1);
                return override1 != null ? override1 : base;
            }
            ResourceLocation found = indexedTextures.get(skinIndex);
            return found != null ? found : base;
        }
    }

    private volatile Map<ResourceLocation, TextureVariantSet> variantsByBase = Collections.emptyMap();
    private final Int2ObjectLinkedOpenHashMap<SpawnInfo> spawnInfoCache = new Int2ObjectLinkedOpenHashMap<>(256);

    private RandomEntitiesManager() {
    }

    public static RandomEntitiesManager getInstance() {
        return INSTANCE;
    }

    public boolean hasActiveVariants() {
        return !variantsByBase.isEmpty();
    }

    public void clearWorldCache() {
        spawnInfoCache.clear();
        for (TextureVariantSet set : variantsByBase.values()) {
            set.staticSkinCache.clear();
        }
    }

    public ResourceLocation resolveTexture(Entity entity, ResourceLocation baseTexture) {
        if (!AureumMod.getConfig().enableRandomEntities || entity == null || baseTexture == null) {
            return baseTexture;
        }
        Map<ResourceLocation, TextureVariantSet> map = this.variantsByBase;
        if (map.isEmpty()) {
            return baseTexture;
        }
        TextureVariantSet set = map.get(baseTexture);
        if (set == null) {
            return baseTexture;
        }
        int entityId = entity.getEntityId();
        if (!set.hasDynamicRules) {
            int cachedSkin = set.staticSkinCache.getAndMoveToLast(entityId);
            if (cachedSkin >= 1) {
                return set.getSkin(baseTexture, cachedSkin);
            }
        }
        SpawnInfo spawn = getOrCaptureSpawnInfo(entity, entityId);
        int chosen = evaluateSkinIndex(entity, set, spawn.biome(), spawn.y());
        if (!set.hasDynamicRules) {
            while (set.staticSkinCache.size() >= MAX_CACHED_ENTITIES) {
                set.staticSkinCache.removeFirstInt();
            }
            set.staticSkinCache.put(entityId, chosen);
        }
        return set.getSkin(baseTexture, chosen);
    }

    private SpawnInfo getOrCaptureSpawnInfo(Entity entity, int entityId) {
        SpawnInfo info = spawnInfoCache.getAndMoveToLast(entityId);
        if (info == null) {
            while (spawnInfoCache.size() >= MAX_CACHED_ENTITIES) {
                spawnInfoCache.removeFirst();
            }
            Biome spawnBiome = entity.world != null ? entity.world.getBiome(entity.getPosition()) : null;
            int spawnY = Math.max(0, Math.min(255, (int) Math.floor(entity.posY)));
            info = new SpawnInfo(spawnBiome, spawnY);
            spawnInfoCache.put(entityId, info);
        }
        return info;
    }

    private static int evaluateSkinIndex(Entity entity, TextureVariantSet set, Biome spawnBiome, int spawnY) {
        return selectSkinForRules(set.rules, set.implicitSkins, entity, spawnBiome, spawnY);
    }

    public static int selectSkinForRules(
            List<RandomEntityRule> rules,
            int[] implicitSkins,
            Entity entity,
            Biome spawnBiome,
            int spawnY
    ) {
        long seed = entity.getUniqueID().getLeastSignificantBits();
        if (rules != null && !rules.isEmpty()) {
            for (int i = 0, n = rules.size(); i < n; i++) {
                RandomEntityRule rule = rules.get(i);
                if (rule.matches(entity, spawnBiome, spawnY)) {
                    return rule.selectSkinIndex(seed);
                }
            }
            return 1;
        }
        if (implicitSkins != null && implicitSkins.length > 1) {
            int idx = (int) Long.remainderUnsigned(seed, implicitSkins.length);
            return implicitSkins[idx];
        }
        return 1;
    }

    @Override
    public void onResourceManagerReload(IResourceManager rm) {
        spawnInfoCache.clear();
        Map<ResourceLocation, Map<Integer, ResourceLocation>> texturesByBase = new HashMap<>();
        Map<ResourceLocation, String> prefixByBase = new HashMap<>();
        Map<ResourceLocation, List<RandomEntityRule>> rulesByBase = new HashMap<>();

        java.util.Set<String> domains = rm.getResourceDomains();
        if (domains == null || domains.isEmpty()) {
            domains = Collections.singleton("minecraft");
        }
        for (String domain : domains) {
            for (String prefix : MOB_PREFIXES) {
                List<ResourceLocation> pngs = ResourcePackScanner.findResources(domain, prefix, ".png");
                for (ResourceLocation loc : pngs) {
                    String rel = loc.getPath().substring(prefix.length());
                    if (!rel.endsWith(".png")) {
                        continue;
                    }
                    String noExt = rel.substring(0, rel.length() - 4);
                    int digitStart = noExt.length();
                    while (digitStart > 0 && Character.isDigit(noExt.charAt(digitStart - 1))) {
                        digitStart--;
                    }
                    if (digitStart == noExt.length() || digitStart == 0) {
                        continue;
                    }
                    int skinNum;
                    try {
                        skinNum = Integer.parseInt(noExt.substring(digitStart));
                    } catch (NumberFormatException ignored) {
                        continue;
                    }
                    if (skinNum < 1) {
                        continue;
                    }
                    String baseRel = noExt.substring(0, digitStart) + ".png";
                    ResourceLocation baseLoc = new ResourceLocation(domain, "textures/entity/" + baseRel);
                    texturesByBase.computeIfAbsent(baseLoc, k -> new HashMap<>()).put(skinNum, loc);
                    prefixByBase.put(baseLoc, prefix);
                }

                List<ResourceLocation> props = ResourcePackScanner.findResources(domain, prefix, ".properties");
                for (ResourceLocation propLoc : props) {
                    String rel = propLoc.getPath().substring(prefix.length());
                    if (!rel.endsWith(".properties")) {
                        continue;
                    }
                    String baseRel = rel.substring(0, rel.length() - ".properties".length()) + ".png";
                    ResourceLocation baseLoc = new ResourceLocation(domain, "textures/entity/" + baseRel);
                    try (IResource res = rm.getResource(propLoc); InputStream is = res.getInputStream()) {
                        List<RandomEntityRule> parsed = RandomEntitiesParser.parse(is);
                        if (!parsed.isEmpty()) {
                            rulesByBase.put(baseLoc, parsed);
                            prefixByBase.putIfAbsent(baseLoc, prefix);
                        }
                    } catch (IOException | RuntimeException e) {
                        AureumMod.LOGGER.warn("Skipping invalid Random Entities rule {}: {}", propLoc, e.getMessage());
                    }
                }
            }
        }

        if (texturesByBase.isEmpty()) {
            this.variantsByBase = Collections.emptyMap();
            return;
        }
        Map<ResourceLocation, TextureVariantSet> built = new HashMap<>(texturesByBase.size());
        for (Map.Entry<ResourceLocation, Map<Integer, ResourceLocation>> e : texturesByBase.entrySet()) {
            ResourceLocation base = e.getKey();
            List<RandomEntityRule> rules = rulesByBase.getOrDefault(base, Collections.emptyList());
            built.put(base, new TextureVariantSet(prefixByBase.getOrDefault(base, MOB_PREFIXES[0]), rules, e.getValue()));
        }
        this.variantsByBase = Collections.unmodifiableMap(built);
        AureumMod.LOGGER.info("Loaded Random Entities variants for {} base entity textures.", built.size());
    }
}
