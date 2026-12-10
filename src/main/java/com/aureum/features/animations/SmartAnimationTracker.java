package com.aureum.features.animations;

import com.aureum.AureumMod;
import com.aureum.compat.ecosystem.ExternalSpriteSyncBridge;
import com.aureum.engine.WorldRenderer;
import com.aureum.features.fpsreducer.FpsReducerController;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

import java.util.Arrays;
import java.util.BitSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public final class SmartAnimationTracker {
    private static final ConcurrentHashMap<TextureAtlasSprite, Integer> SPRITE_IDS = new ConcurrentHashMap<>(256);
    private static final ConcurrentHashMap<TextureAtlasSprite, Boolean> ALWAYS_ANIMATED_CACHE = new ConcurrentHashMap<>(256);
    private static final AtomicInteger NEXT_ID = new AtomicInteger(0);
    private static final AtomicInteger GENERATION = new AtomicInteger(0);
    private static final BitSet VISIBLE_THIS_FRAME = new BitSet(256);
    private static final Object REGISTRY_LOCK = new Object();

    private static volatile TextureAtlasSprite[] spritesById = new TextureAtlasSprite[256];
    private static int lastUpdatedCount = 0;
    private static int lastTotalCount = 0;
    private static int tickUpdatedCount = 0;
    private static int tickTotalCount = 0;

    private SmartAnimationTracker() {
    }

    public static int getOrAssignId(TextureAtlasSprite sprite) {
        if (sprite == null || !sprite.hasAnimationMetadata()) {
            return -1;
        }
        int gen = GENERATION.get();
        Integer existing = SPRITE_IDS.get(sprite);
        if (existing != null) {
            return existing;
        }
        if (GENERATION.get() != gen) {
            return -1;
        }
        Integer assigned = SPRITE_IDS.computeIfAbsent(sprite, k -> {
            if (GENERATION.get() != gen) {
                return null;
            }
            int id = NEXT_ID.getAndIncrement();
            recordSpriteById(id, k);
            return id;
        });
        return assigned != null ? assigned : -1;
    }

    private static void recordSpriteById(int id, TextureAtlasSprite sprite) {
        synchronized (REGISTRY_LOCK) {
            TextureAtlasSprite[] table = spritesById;
            if (id >= table.length) {
                int newLen = table.length;
                while (newLen <= id) {
                    newLen = newLen << 1;
                }
                table = Arrays.copyOf(table, newLen);
                spritesById = table;
            }
            table[id] = sprite;
        }
    }

    public static void beginVisibleCollection() {
        VISIBLE_THIS_FRAME.clear();
    }

    public static void markVisible(int[] spriteIds) {
        if (spriteIds == null) {
            return;
        }
        for (int id : spriteIds) {
            if (id >= 0) {
                VISIBLE_THIS_FRAME.set(id);
            }
        }
    }

    public static void markVisible(int spriteId) {
        if (spriteId >= 0) {
            VISIBLE_THIS_FRAME.set(spriteId);
        }
    }

    public static void syncExternalVisibleSprites() {
        if (!AureumMod.getConfig().enableExternalSpriteSync
                || !ExternalSpriteSyncBridge.isActive()
                || !WorldRenderer.getInstance().isActive()) {
            return;
        }
        if (FpsReducerController.getInstance().shouldPauseAnimations()) {
            return;
        }
        TextureAtlasSprite[] table = spritesById;
        int count = Math.min(NEXT_ID.get(), table.length);
        if (count <= 0) {
            return;
        }
        boolean smart = AureumMod.getConfig().enableSmartAnimations;
        if (!smart) {
            for (int i = 0; i < count; i++) {
                TextureAtlasSprite sprite = table[i];
                if (sprite != null) {
                    ExternalSpriteSyncBridge.activate(sprite);
                }
            }
            return;
        }
        for (int id = VISIBLE_THIS_FRAME.nextSetBit(0); id >= 0 && id < count; id = VISIBLE_THIS_FRAME.nextSetBit(id + 1)) {
            TextureAtlasSprite sprite = table[id];
            if (sprite != null) {
                ExternalSpriteSyncBridge.activate(sprite);
            }
        }
        for (int i = 0; i < count; i++) {
            if (!VISIBLE_THIS_FRAME.get(i)) {
                TextureAtlasSprite sprite = table[i];
                if (sprite != null && isAlwaysAnimated(sprite)) {
                    ExternalSpriteSyncBridge.activate(sprite);
                }
            }
        }
    }

    public static void beginTextureTick() {
        lastUpdatedCount = tickUpdatedCount;
        lastTotalCount = tickTotalCount;
        tickUpdatedCount = 0;
        tickTotalCount = 0;
    }

    public static boolean shouldUpdateSprite(TextureAtlasSprite sprite) {
        if (sprite == null) {
            return false;
        }
        tickTotalCount++;
        if (FpsReducerController.getInstance().shouldPauseAnimations()) {
            return false;
        }
        if (!AureumMod.getConfig().enableSmartAnimations || !WorldRenderer.getInstance().isActive()) {
            tickUpdatedCount++;
            return true;
        }
        if (!sprite.hasAnimationMetadata() || isAlwaysAnimated(sprite)) {
            tickUpdatedCount++;
            return true;
        }
        Integer id = SPRITE_IDS.get(sprite);
        if (id != null && id >= 0 && VISIBLE_THIS_FRAME.get(id)) {
            tickUpdatedCount++;
            return true;
        }
        return false;
    }

    public static void tryUpdateSprite(TextureAtlasSprite sprite) {
        if (shouldUpdateSprite(sprite)) {
            sprite.updateAnimation();
        }
    }

    public static boolean isSpriteMarkedVisible(int spriteId) {
        return spriteId >= 0 && VISIBLE_THIS_FRAME.get(spriteId);
    }

    public static void markVisible(TextureAtlasSprite sprite) {
        if (sprite == null) {
            return;
        }
        Integer id = SPRITE_IDS.get(sprite);
        if (id != null && id >= 0) {
            VISIBLE_THIS_FRAME.set(id);
        }
    }

    private static boolean isAlwaysAnimated(TextureAtlasSprite sprite) {
        Boolean cached = ALWAYS_ANIMATED_CACHE.get(sprite);
        if (cached != null) {
            return cached;
        }
        boolean result = computeAlwaysAnimated(sprite);
        ALWAYS_ANIMATED_CACHE.put(sprite, result);
        return result;
    }

    private static boolean computeAlwaysAnimated(TextureAtlasSprite sprite) {
        String name = sprite.getIconName();
        if (name == null) {
            return true;
        }
        int colon = name.indexOf(':');
        String path = colon >= 0 ? name.substring(colon + 1) : name;
        return path.startsWith("items/")
                || path.startsWith("item/")
                || path.contains("compass")
                || path.contains("clock")
                || path.contains("fire_layer_");
    }

    public static void reset() {
        GENERATION.incrementAndGet();
        SPRITE_IDS.clear();
        ALWAYS_ANIMATED_CACHE.clear();
        NEXT_ID.set(0);
        synchronized (REGISTRY_LOCK) {
            spritesById = new TextureAtlasSprite[256];
        }
        VISIBLE_THIS_FRAME.clear();
        lastUpdatedCount = 0;
        lastTotalCount = 0;
        tickUpdatedCount = 0;
        tickTotalCount = 0;
    }

    public static int getLastUpdatedCount() {
        return lastUpdatedCount;
    }

    public static int getLastTotalCount() {
        return lastTotalCount;
    }
}
