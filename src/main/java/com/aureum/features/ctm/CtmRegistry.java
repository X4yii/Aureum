package com.aureum.features.ctm;

import com.aureum.AureumMod;
import com.aureum.core.ResourcePackScanner;
import com.aureum.engine.meshing.FluidMesher;
import com.aureum.features.animations.SmartAnimationTracker;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.event.TextureStitchEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

public final class CtmRegistry {
    private static final CtmRegistry INSTANCE = new CtmRegistry();
    private static final String[] CTM_PREFIXES = {"mcpatcher/ctm/", "optifine/ctm/"};

    public static final class CtmSnapshot {
        public static final CtmSnapshot EMPTY = new CtmSnapshot(
                Collections.emptyMap(), Collections.emptyMap(), 0
        );

        private final Map<Block, List<CtmRule>> byBlock;
        private final Map<String, List<CtmRule>> byTile;
        private final int ruleCount;

        public CtmSnapshot(Map<Block, List<CtmRule>> byBlock, Map<String, List<CtmRule>> byTile, int ruleCount) {
            this.byBlock = byBlock;
            this.byTile = byTile;
            this.ruleCount = ruleCount;
        }

        public boolean hasRules() {
            return ruleCount > 0;
        }

        public int getRuleCount() {
            return ruleCount;
        }

        public List<CtmRule> getCandidateRules(Block block, String iconName) {
            List<CtmRule> blockRules = block != null ? byBlock.get(block) : null;
            List<CtmRule> tileRules = null;
            if (iconName != null && !byTile.isEmpty()) {
                tileRules = byTile.get(iconName);
                if (tileRules == null) {
                    int slash = iconName.lastIndexOf('/');
                    if (slash >= 0 && slash + 1 < iconName.length()) {
                        tileRules = byTile.get(iconName.substring(slash + 1));
                    }
                }
            }
            if (blockRules == null && tileRules == null) {
                return Collections.emptyList();
            }
            if (blockRules == null) {
                return tileRules;
            }
            if (tileRules == null) {
                return blockRules;
            }
            List<CtmRule> merged = new ArrayList<>(blockRules.size() + tileRules.size());
            merged.addAll(blockRules);
            for (int i = 0, n = tileRules.size(); i < n; i++) {
                CtmRule r = tileRules.get(i);
                if (!merged.contains(r)) {
                    merged.add(r);
                }
            }
            return merged;
        }
    }

    private volatile CtmSnapshot snapshot = CtmSnapshot.EMPTY;
    private volatile CtmSnapshot pendingSnapshot = null;
    private volatile boolean stitchedWithCtmEnabled = false;
    private volatile boolean pendingStitchedWithCtmEnabled = false;

    private CtmRegistry() {
    }

    public static CtmRegistry getInstance() {
        return INSTANCE;
    }

    public CtmSnapshot getSnapshot() {
        if (!AureumMod.getConfig().enableCtm) {
            return CtmSnapshot.EMPTY;
        }
        return snapshot;
    }

    public boolean isStitchedWithCtmEnabled() {
        return stitchedWithCtmEnabled;
    }

    public boolean needsResourceReloadToEnable() {
        return needsResourceReloadToEnable(AureumMod.getConfig().enableCtm, stitchedWithCtmEnabled);
    }

    public static boolean needsResourceReloadToEnable(boolean ctmEnabled, boolean stitchedWithCtm) {
        return ctmEnabled && !stitchedWithCtm;
    }

    @SubscribeEvent
    public void onTextureStitchPre(TextureStitchEvent.Pre event) {
        TextureMap map = event.getMap();
        if (map == null || !TextureMap.LOCATION_BLOCKS_TEXTURE.getPath().equals(map.getBasePath())
                && !"textures".equals(map.getBasePath())) {
            return;
        }

        FluidMesher.clearSpriteCache();
        SmartAnimationTracker.reset();
        ResourcePackScanner.invalidateCache();
        CtmProceduralSprite.clearBaseImageCache();
        CtmCompactSprite.clearSourceImageCache();

        IResourceManager rm = Minecraft.getMinecraft().getResourceManager();
        if (rm == null) {
            pendingSnapshot = CtmSnapshot.EMPTY;
            pendingStitchedWithCtmEnabled = false;
            return;
        }

        List<CtmRule> loadedRules = new ArrayList<>();
        Map<Block, List<CtmRule>> byBlock = new IdentityHashMap<>();
        Map<String, List<CtmRule>> byTile = new HashMap<>();
        java.util.Set<String> packMatchedTiles = new java.util.HashSet<>();

        boolean enabledAtStitch = AureumMod.getConfig().enableCtm;
        if (enabledAtStitch) {
            java.util.Set<String> domains = rm.getResourceDomains();
            if (domains == null || domains.isEmpty()) {
                domains = Collections.singleton("minecraft");
            }
            for (String domain : domains) {
                for (String prefix : CTM_PREFIXES) {
                    List<ResourceLocation> propFiles = ResourcePackScanner.findResources(domain, prefix, ".properties");
                    for (ResourceLocation propLoc : propFiles) {
                        try (IResource res = rm.getResource(propLoc); InputStream is = res.getInputStream()) {
                            CtmRule parsed = CtmParser.parse(propLoc, is);
                            if (parsed == null) {
                                continue;
                            }
                            TextureAtlasSprite[] sprites;
                            if (parsed.method == CtmMethod.CTM_COMPACT && parsed.tileLocations.length >= 5) {
                                sprites = registerCompactSprites(map, propLoc, parsed.tileLocations);
                            } else {
                                sprites = new TextureAtlasSprite[parsed.tileLocations.length];
                                for (int i = 0; i < parsed.tileLocations.length; i++) {
                                    ResourceLocation tileLoc = parsed.tileLocations[i];
                                    if (tileLoc != null) {
                                        sprites[i] = registerTileSprite(map, tileLoc);
                                    }
                                }
                            }
                            CtmRule resolved = parsed.withResolvedSprites(sprites);
                            loadedRules.add(resolved);
                            indexRule(resolved, byBlock, byTile, packMatchedTiles);
                        } catch (IOException | RuntimeException e) {
                            AureumMod.LOGGER.warn("Skipping invalid CTM rule {}: {}", propLoc, e.getMessage());
                        }
                    }
                }
            }
            CtmBuiltInProvider.registerDefaults(map, byBlock, packMatchedTiles, loadedRules);
        }

        pendingSnapshot = freezeSnapshot(byBlock, byTile, loadedRules.size());
        pendingStitchedWithCtmEnabled = enabledAtStitch;
        if (!loadedRules.isEmpty()) {
            AureumMod.LOGGER.info("Loaded {} CTM rules ({} tile sprites registered).",
                    loadedRules.size(), countRegisteredTiles(loadedRules));
        }
    }

    @SubscribeEvent
    public void onTextureStitchPost(TextureStitchEvent.Post event) {
        TextureMap map = event.getMap();
        if (map == null || (!TextureMap.LOCATION_BLOCKS_TEXTURE.getPath().equals(map.getBasePath())
                && !"textures".equals(map.getBasePath()))) {
            return;
        }
        CtmSnapshot next = pendingSnapshot;
        if (next != null) {
            snapshot = next;
            stitchedWithCtmEnabled = pendingStitchedWithCtmEnabled;
            pendingSnapshot = null;
        }
        CtmProceduralSprite.clearBaseImageCache();
        CtmCompactSprite.clearSourceImageCache();
    }

    private static TextureAtlasSprite[] registerCompactSprites(
            TextureMap map,
            ResourceLocation propLoc,
            ResourceLocation[] tileLocations
    ) {
        ResourceLocation[] rawPngs = new ResourceLocation[5];
        for (int i = 0; i < 5; i++) {
            ResourceLocation loc = tileLocations[i];
            if (loc == null) {
                continue;
            }
            String p = loc.getPath();
            if (p.startsWith("optifine/") || p.startsWith("mcpatcher/")) {
                rawPngs[i] = new ResourceLocation(loc.getNamespace(), p.endsWith(".png") ? p : p + ".png");
            } else {
                rawPngs[i] = new ResourceLocation(loc.getNamespace(), "textures/" + (p.endsWith(".png") ? p : p + ".png"));
            }
        }
        String keyBase = "aureum:ctm_compact/" + Integer.toHexString(propLoc.toString().hashCode()) + "/";
        TextureAtlasSprite[] sprites = new TextureAtlasSprite[47];
        for (int i = 0; i < 47; i++) {
            String spriteName = keyBase + i;
            TextureAtlasSprite existing = map.getTextureExtry(spriteName);
            if (existing != null) {
                sprites[i] = existing;
            } else {
                CtmCompactSprite sprite = new CtmCompactSprite(spriteName, rawPngs, i);
                map.setTextureEntry(sprite);
                sprites[i] = sprite;
            }
        }
        return sprites;
    }

    private static TextureAtlasSprite registerTileSprite(TextureMap map, ResourceLocation tileLoc) {
        String path = tileLoc.getPath();
        if (path.startsWith("optifine/") || path.startsWith("mcpatcher/")) {
            TextureAtlasSprite existing = map.getTextureExtry(tileLoc.toString());
            if (existing != null) {
                return existing;
            }
            ResourceLocation rawPng = new ResourceLocation(tileLoc.getNamespace(), path + ".png");
            CtmExternalSprite ext = new CtmExternalSprite(tileLoc, rawPng);
            if (map.setTextureEntry(ext)) {
                return ext;
            }
            return map.getTextureExtry(tileLoc.toString());
        }
        return map.registerSprite(tileLoc);
    }

    private static void indexRule(
            CtmRule rule,
            Map<Block, List<CtmRule>> byBlock,
            Map<String, List<CtmRule>> byTile,
            java.util.Set<String> packMatchedTiles
    ) {
        for (CtmRule.BlockMatcher matcher : rule.blockMatchers) {
            Block block = matcher.numericId() >= 0
                    ? Block.getBlockById(matcher.numericId())
                    : Block.getBlockFromName(matcher.blockKey());
            if (block != null) {
                byBlock.computeIfAbsent(block, k -> new ArrayList<>(2)).add(rule);
            }
        }
        for (String tileName : rule.matchTiles) {
            byTile.computeIfAbsent(tileName, k -> new ArrayList<>(2)).add(rule);
            packMatchedTiles.add(tileName);
        }
    }

    private static CtmSnapshot freezeSnapshot(
            Map<Block, List<CtmRule>> byBlock,
            Map<String, List<CtmRule>> byTile,
            int ruleCount
    ) {
        if (ruleCount == 0) {
            return CtmSnapshot.EMPTY;
        }
        Map<Block, List<CtmRule>> frozenBlock = new IdentityHashMap<>(byBlock.size());
        for (Map.Entry<Block, List<CtmRule>> e : byBlock.entrySet()) {
            frozenBlock.put(e.getKey(), Collections.unmodifiableList(e.getValue()));
        }
        Map<String, List<CtmRule>> frozenTile = new HashMap<>(byTile.size());
        for (Map.Entry<String, List<CtmRule>> e : byTile.entrySet()) {
            frozenTile.put(e.getKey(), Collections.unmodifiableList(e.getValue()));
        }
        return new CtmSnapshot(frozenBlock, frozenTile, ruleCount);
    }

    private static int countRegisteredTiles(List<CtmRule> rules) {
        int count = 0;
        for (CtmRule rule : rules) {
            count += rule.sprites.length;
        }
        return count;
    }
}
