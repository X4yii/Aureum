package com.aureum.features.colormaps;

import net.minecraft.world.biome.Biome;

import java.util.Collections;
import java.util.Locale;
import java.util.Set;

public final class CustomColormap {
    public enum Format {
        VANILLA,
        GRID,
        FIXED;

        public static Format parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return VANILLA;
            }
            return switch (raw.trim().toLowerCase(Locale.ROOT)) {
                case "grid" -> GRID;
                case "fixed" -> FIXED;
                default -> VANILLA;
            };
        }
    }

    public final Format format;
    public final int[] pixels;
    public final int width;
    public final int height;
    public final int defaultColor;
    public final int yOffset;
    public final int yVariance;
    public final Set<String> blockKeys;
    private final boolean hasAlphaChannel;

    public CustomColormap(
            Format format,
            int[] pixels,
            int width,
            int height,
            int defaultColor,
            int yOffset,
            int yVariance,
            Set<String> blockKeys
    ) {
        this.format = format != null ? format : Format.VANILLA;
        this.pixels = pixels;
        this.width = width;
        this.height = height;
        this.defaultColor = defaultColor & 0xFFFFFF;
        this.yOffset = yOffset;
        this.yVariance = Math.max(0, yVariance);
        this.blockKeys = blockKeys != null ? Collections.unmodifiableSet(blockKeys) : Collections.emptySet();
        boolean alphaFound = false;
        if (pixels != null) {
            for (int p : pixels) {
                if ((p >>> 24) != 0) {
                    alphaFound = true;
                    break;
                }
            }
        }
        this.hasAlphaChannel = alphaFound;
    }

    public int sampleVanilla(float temperature, float humidity) {
        if (format == Format.FIXED || pixels == null || width <= 0 || height <= 0) {
            return defaultColor;
        }
        float t = clamp01(temperature);
        float h = clamp01(humidity) * t;
        int x = Math.max(0, Math.min(width - 1, (int) ((1.0f - t) * (width - 1))));
        int y = Math.max(0, Math.min(height - 1, (int) ((1.0f - h) * (height - 1))));
        return pixels[y * width + x] & 0xFFFFFF;
    }

    public int sampleGrid(int biomeId, int y) {
        return sampleGrid(biomeId, y, biomeId, 0);
    }

    public int sampleGrid(int biomeId, int y, int x, int z) {
        if (format == Format.FIXED || pixels == null || width <= 0 || height <= 0) {
            return defaultColor;
        }
        if (biomeId < 0 || biomeId >= width) {
            return defaultColor;
        }
        long adjustedY = (long) y - (long) yOffset;
        if (yVariance > 0) {
            int h = x * 374761393 + y * 668265263 + z * 2147483647;
            h = (h ^ (h >>> 13)) * 1274126177;
            long span = (long) yVariance * 2L + 1L;
            long offset = Math.floorMod((long) (h ^ (h >>> 16)), span) - (long) yVariance;
            adjustedY += offset;
        }
        int py = (int) Math.max(0L, Math.min((long) (height - 1), adjustedY));
        int argb = pixels[py * width + biomeId];
        if (hasAlphaChannel && (argb >>> 24) == 0) {
            return defaultColor;
        }
        return argb & 0xFFFFFF;
    }

    public int sample(Biome biome, int y) {
        return sample(biome, 0, y, 0);
    }

    public int sample(Biome biome, int x, int y, int z) {
        if (format == Format.FIXED) {
            return defaultColor;
        }
        if (biome == null) {
            return defaultColor;
        }
        if (format == Format.GRID) {
            return sampleGrid(Biome.getIdForBiome(biome), y, x, z);
        }
        return sampleVanilla(biome.getDefaultTemperature(), biome.getRainfall());
    }

    public int samplePower(int power) {
        if (format == Format.FIXED || pixels == null || width <= 0 || height <= 0) {
            return defaultColor;
        }
        int idx = Math.max(0, Math.min(width - 1, power));
        return pixels[idx] & 0xFFFFFF;
    }

    private static float clamp01(float v) {
        return v < 0.0f ? 0.0f : (v > 1.0f ? 1.0f : v);
    }
}
