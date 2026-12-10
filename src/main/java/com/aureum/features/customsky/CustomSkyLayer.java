package com.aureum.features.customsky;

import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.biome.Biome;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

import java.util.Collections;
import java.util.Locale;
import java.util.Set;

public final class CustomSkyLayer {
    public static final int TICKS_PER_DAY = 24000;
    public static final int WEATHER_CLEAR = 1;
    public static final int WEATHER_RAIN = 2;
    public static final int WEATHER_THUNDER = 4;

    public enum BlendMode {
        ADD,
        SUBTRACT,
        MULTIPLY,
        DODGE,
        BURN,
        SCREEN,
        REPLACE,
        ALPHA;

        public static BlendMode parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return ADD;
            }
            return switch (raw.trim().toLowerCase(Locale.ROOT)) {
                case "add" -> ADD;
                case "subtract" -> SUBTRACT;
                case "multiply" -> MULTIPLY;
                case "dodge" -> DODGE;
                case "burn" -> BURN;
                case "screen" -> SCREEN;
                case "replace" -> REPLACE;
                case "alpha" -> ALPHA;
                default -> ADD;
            };
        }

        public void applyGlBlend(float brightness) {
            float b = Math.max(0.0f, Math.min(1.0f, brightness));
            switch (this) {
                case ADD -> {
                    GlStateManager.disableAlpha();
                    GlStateManager.enableBlend();
                    GlStateManager.blendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE);
                    GlStateManager.color(1.0f, 1.0f, 1.0f, b);
                }
                case SUBTRACT -> {
                    GlStateManager.disableAlpha();
                    GlStateManager.enableBlend();
                    GlStateManager.glBlendEquation(GL14.GL_FUNC_REVERSE_SUBTRACT);
                    GlStateManager.blendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE);
                    GlStateManager.color(1.0f, 1.0f, 1.0f, b);
                }
                case MULTIPLY -> {
                    GlStateManager.disableAlpha();
                    GlStateManager.enableBlend();
                    GlStateManager.blendFunc(GL11.GL_DST_COLOR, GL11.GL_ONE_MINUS_SRC_ALPHA);
                    GlStateManager.color(b, b, b, b);
                }
                case DODGE -> {
                    GlStateManager.disableAlpha();
                    GlStateManager.enableBlend();
                    GlStateManager.blendFunc(GL11.GL_ONE, GL11.GL_ONE);
                    GlStateManager.color(b, b, b, 1.0f);
                }
                case BURN -> {
                    GlStateManager.disableAlpha();
                    GlStateManager.enableBlend();
                    GlStateManager.blendFunc(GL11.GL_ZERO, GL11.GL_ONE_MINUS_SRC_COLOR);
                    GlStateManager.color(b, b, b, 1.0f);
                }
                case SCREEN -> {
                    GlStateManager.disableAlpha();
                    GlStateManager.enableBlend();
                    GlStateManager.blendFunc(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_COLOR);
                    GlStateManager.color(b, b, b, 1.0f);
                }
                case REPLACE -> {
                    if (b < 0.999f) {
                        GlStateManager.disableAlpha();
                        GlStateManager.enableBlend();
                        GlStateManager.blendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
                        GlStateManager.color(1.0f, 1.0f, 1.0f, b);
                    } else {
                        GlStateManager.enableAlpha();
                        GlStateManager.disableBlend();
                        GlStateManager.color(1.0f, 1.0f, 1.0f, 1.0f);
                    }
                }
                case ALPHA -> {
                    GlStateManager.disableAlpha();
                    GlStateManager.enableBlend();
                    GlStateManager.blendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
                    GlStateManager.color(1.0f, 1.0f, 1.0f, b);
                }
            }
        }
    }

    public final ResourceLocation source;
    public final int startFadeIn;
    public final int endFadeIn;
    public final int startFadeOut;
    public final int endFadeOut;
    public final BlendMode blend;
    public final boolean rotate;
    public final float speed;
    public final float axisX;
    public final float axisY;
    public final float axisZ;
    public final int weatherMask;
    public final Set<String> biomes;
    public final int minHeight;
    public final int maxHeight;
    public final long daysMask;
    public final int daysLoop;
    public final boolean alwaysVisible;

    public CustomSkyLayer(
            ResourceLocation source,
            int startFadeIn,
            int endFadeIn,
            int startFadeOut,
            int endFadeOut,
            BlendMode blend,
            boolean rotate,
            float speed,
            float axisX,
            float axisY,
            float axisZ,
            int weatherMask,
            Set<String> biomes,
            int minHeight,
            int maxHeight,
            long daysMask,
            int daysLoop
    ) {
        this(source, startFadeIn, endFadeIn, startFadeOut, endFadeOut, blend, rotate, speed,
                axisX, axisY, axisZ, weatherMask, biomes, minHeight, maxHeight, daysMask, daysLoop, false);
    }

    public CustomSkyLayer(
            ResourceLocation source,
            int startFadeIn,
            int endFadeIn,
            int startFadeOut,
            int endFadeOut,
            BlendMode blend,
            boolean rotate,
            float speed,
            float axisX,
            float axisY,
            float axisZ,
            int weatherMask,
            Set<String> biomes,
            int minHeight,
            int maxHeight,
            long daysMask,
            int daysLoop,
            boolean alwaysVisible
    ) {
        this.source = source;
        this.startFadeIn = normalizeTime(startFadeIn);
        this.endFadeIn = normalizeTime(endFadeIn);
        this.startFadeOut = normalizeTime(startFadeOut);
        this.endFadeOut = normalizeTime(endFadeOut);
        this.blend = blend != null ? blend : BlendMode.ADD;
        this.rotate = rotate;
        this.speed = speed;
        double len = Math.sqrt((double) axisX * axisX + (double) axisY * axisY + (double) axisZ * axisZ);
        if (Double.isFinite(len) && len > 1e-4) {
            this.axisX = (float) (axisX / len);
            this.axisY = (float) (axisY / len);
            this.axisZ = (float) (axisZ / len);
        } else {
            this.axisX = 1.0f;
            this.axisY = 0.0f;
            this.axisZ = 0.0f;
        }
        this.weatherMask = weatherMask == 0 ? WEATHER_CLEAR : weatherMask;
        this.biomes = biomes != null ? Collections.unmodifiableSet(biomes) : Collections.emptySet();
        this.minHeight = minHeight;
        this.maxHeight = maxHeight;
        this.daysMask = daysMask;
        this.daysLoop = Math.max(1, daysLoop);
        this.alwaysVisible = alwaysVisible;
    }

    public float computeTimeAlpha(int timeOfDay) {
        return computeTimeAlpha((float) timeOfDay);
    }

    public float computeTimeAlpha(float timeOfDay) {
        if (alwaysVisible) {
            return 1.0f;
        }
        float t = normalizeTimeFloat(timeOfDay);
        if (isTimeBetweenFloat(t, startFadeIn, endFadeIn)) {
            int span = timeDiff(startFadeIn, endFadeIn);
            return span <= 0 ? 1.0f : timeDiffFloat(startFadeIn, t) / (float) span;
        }
        if (isTimeBetweenFloat(t, endFadeIn, startFadeOut)) {
            return 1.0f;
        }
        if (isTimeBetweenFloat(t, startFadeOut, endFadeOut)) {
            int span = timeDiff(startFadeOut, endFadeOut);
            return span <= 0 ? 0.0f : 1.0f - timeDiffFloat(startFadeOut, t) / (float) span;
        }
        return 0.0f;
    }

    public float computeWeatherAlpha(float rainStrength, float thunderStrength) {
        float clearW = Math.max(0.0f, 1.0f - rainStrength);
        float rainW = Math.max(0.0f, rainStrength - thunderStrength);
        float thunderW = Math.max(0.0f, thunderStrength);
        float alpha = 0.0f;
        if ((weatherMask & WEATHER_CLEAR) != 0) {
            alpha += clearW;
        }
        if ((weatherMask & WEATHER_RAIN) != 0) {
            alpha += rainW;
        }
        if ((weatherMask & WEATHER_THUNDER) != 0) {
            alpha += thunderW;
        }
        return Math.max(0.0f, Math.min(1.0f, alpha));
    }

    public boolean matchesDay(long worldTime) {
        if (daysMask == 0L) {
            return true;
        }
        long effectiveTime = resolveEffectiveWorldTime(worldTime);
        int day = (int) Math.floorMod(effectiveTime / TICKS_PER_DAY, daysLoop);
        return day < 63 && (daysMask & (1L << day)) != 0L;
    }

    public static long resolveEffectiveWorldTime(long worldTime) {
        if (worldTime >= 0L) {
            return worldTime;
        }
        return worldTime == Long.MIN_VALUE ? 0L : -worldTime;
    }

    public boolean matchesBiomeAndHeight(Biome biome, int y) {
        if (y < minHeight || y > maxHeight) {
            return false;
        }
        if (biomes.isEmpty()) {
            return true;
        }
        if (biome == null || biome.getRegistryName() == null) {
            return false;
        }
        String full = biome.getRegistryName().toString().toLowerCase(Locale.ROOT);
        String path = biome.getRegistryName().getPath().toLowerCase(Locale.ROOT);
        return biomes.contains(full) || biomes.contains(path);
    }

    public static int normalizeTime(int t) {
        int m = t % TICKS_PER_DAY;
        return m < 0 ? m + TICKS_PER_DAY : m;
    }

    private static float normalizeTimeFloat(float t) {
        float m = t % (float) TICKS_PER_DAY;
        return m < 0.0f ? m + (float) TICKS_PER_DAY : m;
    }

    private static boolean isTimeBetweenFloat(float t, int start, int end) {
        if (start <= end) {
            return t >= start && t <= end;
        }
        return t >= start || t <= end;
    }

    private static float timeDiffFloat(float from, float to) {
        float d = to - from;
        return d < 0.0f ? d + (float) TICKS_PER_DAY : d;
    }

    private static int timeDiff(int from, int to) {
        int d = to - from;
        return d < 0 ? d + TICKS_PER_DAY : d;
    }
}
