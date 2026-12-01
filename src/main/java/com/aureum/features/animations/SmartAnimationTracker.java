package com.aureum.features.animations;

import com.aureum.AureumMod;
import com.aureum.core.DynamicFpsController;
import com.aureum.engine.AureumWorldRenderer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

import java.util.BitSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public final class SmartAnimationTracker {
    private static final ConcurrentHashMap<TextureAtlasSprite, Integer> SPRITE_IDS = new ConcurrentHashMap<>(256);
    private static final ConcurrentHashMap<TextureAtlasSprite, Boolean> ALWAYS_ANIMATED_CACHE = new ConcurrentHashMap<>(256);
    private static final AtomicInteger NEXT_ID = new AtomicInteger(0);
    private static final AtomicInteger GENERATION = new AtomicInteger(0);
    private static final BitSet VISIBLE_THIS_FRAME = new BitSet(256);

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
        Integer assigned = SPRITE_IDS.computeIfAbsent(sprite, k -> GENERATION.get() == gen ? NEXT_ID.getAndIncrement() : null);
        return assigned != null ? assigned : -1;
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
        if (DynamicFpsController.shouldPauseAnimations()) {
            return false;
        }
        if (!AureumMod.getConfig().enableSmartAnimations || !AureumWorldRenderer.getInstance().isActive()) {
            tickUpdatedCount++;
            return true;
        }
        if (isAlwaysAnimated(sprite)) {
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
