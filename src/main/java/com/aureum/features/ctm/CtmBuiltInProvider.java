package com.aureum.features.ctm;

import net.minecraft.block.Block;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.init.Blocks;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class CtmBuiltInProvider {
    private static final int SIDES_MASK = (1 << EnumFacing.NORTH.getIndex())
            | (1 << EnumFacing.SOUTH.getIndex())
            | (1 << EnumFacing.WEST.getIndex())
            | (1 << EnumFacing.EAST.getIndex());

    private CtmBuiltInProvider() {
    }

    public static void registerDefaults(
            TextureMap map,
            Map<Block, List<CtmRule>> byBlock,
            Set<String> packMatchedTiles,
            List<CtmRule> allRules
    ) {
        Map<String, TextureAtlasSprite[]> spriteCache = new HashMap<>();

        boolean needGlass = !hasCustomRule(byBlock, packMatchedTiles, Blocks.GLASS, "blocks/glass", "glass");
        boolean needGlassPane = !hasCustomRule(byBlock, packMatchedTiles, Blocks.GLASS_PANE, "blocks/glass", "glass");
        if (needGlass || needGlassPane) {
            TextureAtlasSprite[] shared = getOrRegisterSprites(map, spriteCache, CtmProceduralSprite.Mode.GLASS_47,
                    "glass", new ResourceLocation("minecraft", "textures/blocks/glass.png"));
            if (needGlass) {
                addRule(byBlock, allRules, Blocks.GLASS, -1, "glass", CtmMethod.CTM, CtmMethod.ConnectMode.BLOCK, CtmRule.ALL_FACES_MASK, shared);
            }
            if (needGlassPane) {
                addRule(byBlock, allRules, Blocks.GLASS_PANE, -1, "glass_pane", CtmMethod.CTM, CtmMethod.ConnectMode.BLOCK, CtmRule.ALL_FACES_MASK, shared);
            }
        }

        for (EnumDyeColor color : EnumDyeColor.values()) {
            String dyeName = color.getName();
            String tileShort = "glass_" + dyeName;
            String tilePath = "blocks/" + tileShort;
            if (packMatchedTiles.contains(tileShort) || packMatchedTiles.contains(tilePath)) {
                continue;
            }
            int meta = color.getMetadata();
            boolean needStained = !hasRuleForMeta(byBlock, Blocks.STAINED_GLASS, meta);
            boolean needStainedPane = !hasRuleForMeta(byBlock, Blocks.STAINED_GLASS_PANE, meta);
            if (!needStained && !needStainedPane) {
                continue;
            }
            TextureAtlasSprite[] shared = getOrRegisterSprites(map, spriteCache, CtmProceduralSprite.Mode.GLASS_47,
                    tileShort, new ResourceLocation("minecraft", "textures/blocks/" + tileShort + ".png"));
            if (needStained) {
                addRule(byBlock, allRules, Blocks.STAINED_GLASS, meta, "stained_" + tileShort, CtmMethod.CTM, CtmMethod.ConnectMode.STATE, CtmRule.ALL_FACES_MASK, shared);
            }
            if (needStainedPane) {
                addRule(byBlock, allRules, Blocks.STAINED_GLASS_PANE, meta, "stained_pane_" + tileShort, CtmMethod.CTM, CtmMethod.ConnectMode.TILE, CtmRule.ALL_FACES_MASK, shared);
            }
        }

        if (!hasCustomRule(byBlock, packMatchedTiles, Blocks.BOOKSHELF, "blocks/bookshelf", "bookshelf")) {
            TextureAtlasSprite[] shelf = getOrRegisterSprites(map, spriteCache, CtmProceduralSprite.Mode.BOOKSHELF_HORIZONTAL,
                    "bookshelf", new ResourceLocation("minecraft", "textures/blocks/bookshelf.png"));
            addRule(byBlock, allRules, Blocks.BOOKSHELF, -1, "bookshelf", CtmMethod.HORIZONTAL, CtmMethod.ConnectMode.BLOCK, SIDES_MASK, shelf);
        }

        if (!hasCustomRule(byBlock, packMatchedTiles, Blocks.SANDSTONE, "blocks/sandstone_normal", "sandstone_normal")) {
            TextureAtlasSprite[] sand = getOrRegisterSprites(map, spriteCache, CtmProceduralSprite.Mode.TOP_SEAMLESS,
                    "sandstone", new ResourceLocation("minecraft", "textures/blocks/sandstone_normal.png"));
            addRule(byBlock, allRules, Blocks.SANDSTONE, 0, "sandstone", CtmMethod.TOP, CtmMethod.ConnectMode.BLOCK, SIDES_MASK, sand);
        }

        if (!hasCustomRule(byBlock, packMatchedTiles, Blocks.RED_SANDSTONE, "blocks/red_sandstone_normal", "red_sandstone_normal")) {
            TextureAtlasSprite[] redSand = getOrRegisterSprites(map, spriteCache, CtmProceduralSprite.Mode.TOP_SEAMLESS,
                    "red_sandstone", new ResourceLocation("minecraft", "textures/blocks/red_sandstone_normal.png"));
            addRule(byBlock, allRules, Blocks.RED_SANDSTONE, 0, "red_sandstone", CtmMethod.TOP, CtmMethod.ConnectMode.BLOCK, SIDES_MASK, redSand);
        }

        registerModpackEntries(map, spriteCache, byBlock, allRules);
    }

    private static void registerModpackEntries(
            TextureMap map,
            Map<String, TextureAtlasSprite[]> spriteCache,
            Map<Block, List<CtmRule>> byBlock,
            List<CtmRule> allRules
    ) {
        CtmModpackConfig cfg = CtmModpackConfig.getInstance();
        int cap = cfg.getMaxProceduralRules();
        List<CtmModpackConfig.ProceduralEntry> entries = cfg.getEntries();
        int added = 0;
        for (int i = 0, n = entries.size(); i < n && added < cap; i++) {
            CtmModpackConfig.ProceduralEntry e = entries.get(i);
            Block block = Block.getBlockFromName(e.blockId());
            if (block == null || hasRuleForMeta(byBlock, block, e.metadata())) {
                continue;
            }
            ResourceLocation basePng = new ResourceLocation(e.baseTexture());
            String key = "modpack_" + added + "_" + e.mode().name().toLowerCase();
            TextureAtlasSprite[] sprites = getOrRegisterSprites(map, spriteCache, e.mode(), key, basePng);
            CtmMethod method = switch (e.mode()) {
                case GLASS_47 -> CtmMethod.CTM;
                case BOOKSHELF_HORIZONTAL -> CtmMethod.HORIZONTAL;
                case TOP_SEAMLESS -> CtmMethod.TOP;
            };
            int faceMask = e.mode() == CtmProceduralSprite.Mode.GLASS_47 ? CtmRule.ALL_FACES_MASK : SIDES_MASK;
            CtmMethod.ConnectMode connect = e.metadata() >= 0 ? CtmMethod.ConnectMode.STATE : CtmMethod.ConnectMode.BLOCK;
            addRule(byBlock, allRules, block, e.metadata(), key, method, connect, faceMask, sprites);
            added++;
        }
    }

    private static boolean hasCustomRule(
            Map<Block, List<CtmRule>> byBlock,
            Set<String> packMatchedTiles,
            Block block,
            String tilePath,
            String tileShort
    ) {
        return byBlock.containsKey(block)
                || packMatchedTiles.contains(tilePath)
                || packMatchedTiles.contains(tileShort);
    }

    private static boolean hasRuleForMeta(Map<Block, List<CtmRule>> byBlock, Block block, int meta) {
        List<CtmRule> rules = byBlock.get(block);
        if (rules == null || rules.isEmpty()) {
            return false;
        }
        int bit = meta >= 0 ? (1 << (meta & 15)) : 0;
        for (int i = 0, n = rules.size(); i < n; i++) {
            CtmRule r = rules.get(i);
            if (r.blockMatchers.length == 0) {
                return true;
            }
            for (CtmRule.BlockMatcher m : r.blockMatchers) {
                int mm = m.metadataMask();
                if (mm == 0 || bit == 0 || (mm & bit) != 0) {
                    return true;
                }
            }
        }
        return false;
    }

    private static TextureAtlasSprite[] getOrRegisterSprites(
            TextureMap map,
            Map<String, TextureAtlasSprite[]> cache,
            CtmProceduralSprite.Mode mode,
            String key,
            ResourceLocation basePng
    ) {
        String cacheKey = mode.name() + "|" + basePng;
        TextureAtlasSprite[] existing = cache.get(cacheKey);
        if (existing != null) {
            return existing;
        }
        int count = switch (mode) {
            case GLASS_47 -> 47;
            case BOOKSHELF_HORIZONTAL -> 4;
            case TOP_SEAMLESS -> 1;
        };
        TextureAtlasSprite[] sprites = new TextureAtlasSprite[count];
        for (int i = 0; i < count; i++) {
            String spriteName = "aureum:builtin_ctm/" + key + "/" + i;
            CtmProceduralSprite sprite = new CtmProceduralSprite(spriteName, basePng, mode, i);
            map.setTextureEntry(sprite);
            sprites[i] = sprite;
        }
        cache.put(cacheKey, sprites);
        return sprites;
    }

    private static void addRule(
            Map<Block, List<CtmRule>> byBlock,
            List<CtmRule> allRules,
            Block block,
            int meta,
            String key,
            CtmMethod method,
            CtmMethod.ConnectMode connectMode,
            int faceMask,
            TextureAtlasSprite[] sprites
    ) {
        ResourceLocation[] locs = new ResourceLocation[sprites.length];
        for (int i = 0; i < sprites.length; i++) {
            locs[i] = new ResourceLocation(sprites[i].getIconName());
        }
        int metaMask = meta >= 0 ? (1 << meta) : 0;
        String blockKey = block.getRegistryName() != null ? block.getRegistryName().toString() : key;
        CtmRule.BlockMatcher[] matchers = new CtmRule.BlockMatcher[]{
                new CtmRule.BlockMatcher(blockKey, Block.getIdFromBlock(block), metaMask)
        };
        CtmRule rule = new CtmRule(
                "builtin:" + key,
                method,
                connectMode,
                CtmMethod.SymmetryMode.NONE,
                matchers,
                Collections.emptySet(),
                faceMask,
                Collections.emptySet(),
                0, 255,
                false, 1, 1,
                null,
                locs,
                sprites
        );
        byBlock.computeIfAbsent(block, k -> new ArrayList<>(1)).add(rule);
        allRules.add(rule);
    }
}
