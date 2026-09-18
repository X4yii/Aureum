package com.aureum.features.customsky;

import net.minecraft.util.ResourceLocation;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;

public final class CustomSkyParser {
    private CustomSkyParser() {
    }

    public static CustomSkyLayer parse(ResourceLocation propsLoc, InputStream stream) throws IOException {
        Properties props = new Properties();
        props.load(stream);
        return parse(propsLoc, props);
    }

    public static CustomSkyLayer parse(ResourceLocation propsLoc, Properties props) {
        String path = propsLoc.getPath();
        int slash = path.lastIndexOf('/');
        String baseDir = slash >= 0 ? path.substring(0, slash) : "";
        String fileName = slash >= 0 ? path.substring(slash + 1) : path;
        String baseName = fileName.endsWith(".properties")
                ? fileName.substring(0, fileName.length() - ".properties".length())
                : fileName;

        String sourceRaw = props.getProperty("source");
        if (sourceRaw == null || sourceRaw.isBlank()) {
            sourceRaw = baseName + ".png";
        }
        ResourceLocation source = resolveSource(sourceRaw, propsLoc.getNamespace(), baseDir);

        int startFadeIn = parseTime(props.getProperty("startFadeIn"), -1);
        int endFadeIn = parseTime(props.getProperty("endFadeIn"), -1);
        int startFadeOut = parseTime(props.getProperty("startFadeOut"), -1);
        int endFadeOut = parseTime(props.getProperty("endFadeOut"), -1);
        boolean alwaysVisible = false;
        if (startFadeIn < 0 || endFadeIn < 0 || endFadeOut < 0) {
            alwaysVisible = true;
            startFadeIn = 0;
            endFadeIn = 0;
            startFadeOut = CustomSkyLayer.TICKS_PER_DAY - 1;
            endFadeOut = CustomSkyLayer.TICKS_PER_DAY - 1;
        } else if (startFadeOut < 0) {
            int fadeInLen = CustomSkyLayer.normalizeTime(endFadeIn - startFadeIn);
            startFadeOut = CustomSkyLayer.normalizeTime(endFadeOut - fadeInLen);
        }

        CustomSkyLayer.BlendMode blend = CustomSkyLayer.BlendMode.parse(props.getProperty("blend"));
        boolean rotate = Boolean.parseBoolean(props.getProperty("rotate", "true").trim());
        float speed = tryParseFloat(props.getProperty("speed"), 1.0f);
        float[] axis = parseAxis(props.getProperty("axis"));
        int weatherMask = parseWeather(props.getProperty("weather"));
        Set<String> biomes = parseTokenSet(props.getProperty("biomes"));

        int minH = tryParseInt(props.getProperty("minHeight"), 0);
        int maxH = tryParseInt(props.getProperty("maxHeight"), 255);
        int daysLoop = Math.max(1, tryParseInt(props.getProperty("daysLoop"), 8));
        int daysMask = parseDaysMask(props.getProperty("days"));

        return new CustomSkyLayer(
                source,
                startFadeIn, endFadeIn, startFadeOut, endFadeOut,
                blend, rotate, speed,
                axis[0], axis[1], axis[2],
                weatherMask, biomes, minH, maxH,
                daysMask, daysLoop, alwaysVisible
        );
    }

    public static int parseDimensionFromPath(String path) {
        if (path == null) {
            return Integer.MIN_VALUE;
        }
        int idx = path.indexOf("/world");
        if (idx < 0) {
            return Integer.MIN_VALUE;
        }
        int start = idx + 6;
        int end = path.indexOf('/', start);
        if (end <= start) {
            return Integer.MIN_VALUE;
        }
        return tryParseInt(path.substring(start, end), Integer.MIN_VALUE);
    }

    public static int parseTime(String raw, int fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String s = raw.trim();
        int colon = s.indexOf(':');
        if (colon > 0 && colon < s.length() - 1) {
            int hours = tryParseInt(s.substring(0, colon), -1);
            int mins = tryParseInt(s.substring(colon + 1), -1);
            if (hours >= 0 && hours <= 24 && mins >= 0 && mins < 60) {
                int mcHours = (hours + 18) % 24;
                return CustomSkyLayer.normalizeTime(mcHours * 1000 + Math.round(mins * (1000.0f / 60.0f)));
            }
            return fallback;
        }
        int ticks = tryParseInt(s, -1);
        return ticks >= 0 ? CustomSkyLayer.normalizeTime(ticks) : fallback;
    }

    private static ResourceLocation resolveSource(String raw, String defaultNs, String baseDir) {
        return com.aureum.features.common.OptiFineParserUtils.resolveResource(raw, defaultNs, baseDir, false, ".png");
    }

    private static float[] parseAxis(String raw) {
        if (raw == null || raw.isBlank()) {
            return new float[]{1.0f, 0.0f, 0.0f};
        }
        String[] parts = raw.trim().split("\\s+");
        if (parts.length < 3) {
            return new float[]{1.0f, 0.0f, 0.0f};
        }
        return new float[]{
                tryParseFloat(parts[0], 1.0f),
                tryParseFloat(parts[1], 0.0f),
                tryParseFloat(parts[2], 0.0f)
        };
    }

    private static int parseWeather(String raw) {
        if (raw == null || raw.isBlank()) {
            return CustomSkyLayer.WEATHER_CLEAR;
        }
        int mask = 0;
        for (String token : raw.trim().toLowerCase(Locale.ROOT).split("\\s+")) {
            switch (token) {
                case "clear" -> mask |= CustomSkyLayer.WEATHER_CLEAR;
                case "rain" -> mask |= CustomSkyLayer.WEATHER_RAIN;
                case "thunder" -> mask |= CustomSkyLayer.WEATHER_THUNDER;
                default -> {
                }
            }
        }
        return mask == 0 ? CustomSkyLayer.WEATHER_CLEAR : mask;
    }

    private static int parseDaysMask(String raw) {
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        int mask = 0;
        for (String token : raw.trim().split("\\s+")) {
            int dash = token.indexOf('-');
            if (dash > 0 && dash < token.length() - 1) {
                int s = tryParseInt(token.substring(0, dash), -1);
                int e = tryParseInt(token.substring(dash + 1), -1);
                if (s >= 0 && e >= s) {
                    for (int d = s; d <= Math.min(30, e); d++) {
                        mask |= (1 << d);
                    }
                }
            } else {
                int d = tryParseInt(token, -1);
                if (d >= 0 && d <= 30) {
                    mask |= (1 << d);
                }
            }
        }
        return mask;
    }

    private static Set<String> parseTokenSet(String raw) {
        Set<String> set = new LinkedHashSet<>();
        if (raw == null || raw.isBlank()) {
            return set;
        }
        for (String token : raw.trim().split("\\s+")) {
            if (!token.isEmpty()) {
                set.add(token.toLowerCase(Locale.ROOT));
            }
        }
        return set;
    }

    private static int tryParseInt(String s, int fallback) {
        if (s == null || s.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static float tryParseFloat(String s, float fallback) {
        if (s == null || s.isBlank()) {
            return fallback;
        }
        try {
            return Float.parseFloat(s.trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }
}
