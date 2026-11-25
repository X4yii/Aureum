package com.aureum.features.entitymodels.random;

import com.aureum.features.common.OptiFineParserUtils;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

public final class RandomEntitiesParser {
    private RandomEntitiesParser() {
    }

    public static List<RandomEntityRule> parse(InputStream stream) throws IOException {
        Properties props = new Properties();
        props.load(stream);
        return parse(props);
    }

    public static List<RandomEntityRule> parse(Properties props) {
        TreeSet<Integer> indices = new TreeSet<>();
        for (String key : props.stringPropertyNames()) {
            int dot = key.indexOf('.');
            if (dot > 0 && dot < key.length() - 1) {
                String prefix = key.substring(0, dot);
                if (prefix.equals("skins") || prefix.equals("textures")) {
                    int idx = OptiFineParserUtils.tryParseInt(key.substring(dot + 1), -1);
                    if (idx >= 1) {
                        indices.add(idx);
                    }
                }
            }
        }
        if (indices.isEmpty()) {
            return Collections.emptyList();
        }
        List<RandomEntityRule> rules = new ArrayList<>(indices.size());
        for (int idx : indices) {
            String suffix = "." + idx;
            String skinsRaw = props.getProperty("skins" + suffix, props.getProperty("textures" + suffix));
            int[] skins = parseIntList(skinsRaw);
            if (skins.length == 0) {
                continue;
            }
            int[] weights = parseWeights(props.getProperty("weights" + suffix), skins.length);
            Set<String> biomes = OptiFineParserUtils.parseTokenSet(props.getProperty("biomes" + suffix));
            int minH = OptiFineParserUtils.tryParseInt(props.getProperty("minHeight" + suffix), 0);
            int maxH = OptiFineParserUtils.tryParseInt(props.getProperty("maxHeight" + suffix), 255);
            int[][] heightRanges = OptiFineParserUtils.parseIntRanges(props.getProperty("heights" + suffix));
            if (heightRanges != null && heightRanges.length > 0) {
                int rMin = Integer.MAX_VALUE;
                int rMax = Integer.MIN_VALUE;
                for (int[] r : heightRanges) {
                    rMin = Math.min(rMin, r[0]);
                    rMax = Math.max(rMax, r[1]);
                }
                minH = rMin;
                maxH = rMax;
            }
            Pattern namePattern = compileNamePattern(props.getProperty("name" + suffix));
            String babyRaw = props.getProperty("baby" + suffix);
            Boolean baby = (babyRaw != null && !babyRaw.isBlank()) ? Boolean.parseBoolean(babyRaw.trim()) : null;
            int moonMask = parseBitMask(props.getProperty("moonPhase" + suffix), 7);
            int[][] dayTimeRanges = parseWrappedIntRanges(props.getProperty("dayTime" + suffix));
            int minDayTime = (dayTimeRanges != null && dayTimeRanges.length > 0) ? dayTimeRanges[0][0] : -1;
            int maxDayTime = (dayTimeRanges != null && dayTimeRanges.length > 0) ? dayTimeRanges[0][1] : -1;
            int weatherMask = parseWeather(props.getProperty("weather" + suffix));
            String healthRaw = props.getProperty("health" + suffix);
            boolean healthPercent = healthRaw != null && healthRaw.contains("%");
            float[][] healthRanges = parseFloatRanges(healthRaw);
            float minHealth = (healthRanges != null && healthRanges.length > 0) ? healthRanges[0][0] : -1.0f;
            float maxHealth = (healthRanges != null && healthRanges.length > 0) ? healthRanges[0][1] : -1.0f;

            rules.add(new RandomEntityRule(
                    skins, weights, biomes, minH, maxH, heightRanges, namePattern, baby,
                    moonMask, minDayTime, maxDayTime, dayTimeRanges, weatherMask,
                    minHealth, maxHealth, healthRanges, healthPercent
            ));
        }
        return rules;
    }

    public static Pattern compileNamePattern(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.trim();
        try {
            if (s.startsWith("regex:")) {
                return Pattern.compile(s.substring(6));
            }
            if (s.startsWith("iregex:")) {
                return Pattern.compile(s.substring(7), Pattern.CASE_INSENSITIVE);
            }
        } catch (java.util.regex.PatternSyntaxException ignored) {
            return null;
        }
        boolean ci = s.startsWith("ipattern:");
        if (ci) {
            s = s.substring(9);
        } else if (s.startsWith("pattern:")) {
            s = s.substring(8);
        }
        StringBuilder regex = new StringBuilder(s.length() + 16);
        regex.append('^');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '*') {
                regex.append(".*");
            } else if (c == '?') {
                regex.append('.');
            } else if ("\\.[]{}()+-^$|".indexOf(c) >= 0) {
                regex.append('\\').append(c);
            } else {
                regex.append(c);
            }
        }
        regex.append('$');
        return Pattern.compile(regex.toString(), ci ? Pattern.CASE_INSENSITIVE : 0);
    }

    private static int[] parseIntList(String raw) {
        if (raw == null || raw.isBlank()) {
            return new int[0];
        }
        List<Integer> out = new ArrayList<>();
        for (String token : raw.trim().split("\\s+")) {
            int dash = token.indexOf('-');
            if (dash > 0 && dash < token.length() - 1) {
                int s = OptiFineParserUtils.tryParseInt(token.substring(0, dash), -1);
                int e = OptiFineParserUtils.tryParseInt(token.substring(dash + 1), -1);
                if (s >= 1 && e >= s && e - s <= 256) {
                    for (int i = s; i <= e; i++) {
                        out.add(i);
                    }
                }
            } else {
                int v = OptiFineParserUtils.tryParseInt(token, -1);
                if (v >= 1) {
                    out.add(v);
                }
            }
        }
        int[] arr = new int[out.size()];
        for (int i = 0; i < arr.length; i++) {
            arr[i] = out.get(i);
        }
        return arr;
    }

    private static int[] parseWeights(String raw, int count) {
        if (raw == null || raw.isBlank() || count <= 0) {
            return null;
        }
        String[] parts = raw.trim().split("\\s+");
        int[] w = new int[count];
        for (int i = 0; i < count; i++) {
            w[i] = Math.max(0, i < parts.length ? OptiFineParserUtils.tryParseInt(parts[i], 1) : 1);
        }
        return w;
    }

    private static int parseBitMask(String raw, int maxBit) {
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        int mask = 0;
        for (String token : raw.trim().split("\\s+")) {
            int dash = token.indexOf('-');
            if (dash > 0 && dash < token.length() - 1) {
                int s = OptiFineParserUtils.tryParseInt(token.substring(0, dash), -1);
                int e = OptiFineParserUtils.tryParseInt(token.substring(dash + 1), -1);
                if (s >= 0 && e >= s) {
                    for (int b = s; b <= Math.min(maxBit, e); b++) {
                        mask |= (1 << b);
                    }
                }
            } else {
                int v = OptiFineParserUtils.tryParseInt(token, -1);
                if (v >= 0 && v <= maxBit) {
                    mask |= (1 << v);
                }
            }
        }
        return mask;
    }

    private static int parseWeather(String raw) {
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        int mask = 0;
        for (String token : raw.trim().toLowerCase(Locale.ROOT).split("\\s+")) {
            switch (token) {
                case "clear" -> mask |= 1;
                case "rain" -> mask |= 2;
                case "thunder" -> mask |= 4;
                default -> {
                }
            }
        }
        return mask;
    }

    private static int[][] parseWrappedIntRanges(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        List<int[]> ranges = new ArrayList<>();
        for (String token : raw.trim().split("\\s+")) {
            if (token.isEmpty()) {
                continue;
            }
            int dash = token.indexOf('-');
            if (dash > 0 && dash < token.length() - 1) {
                int s = OptiFineParserUtils.tryParseInt(token.substring(0, dash), -1);
                int e = OptiFineParserUtils.tryParseInt(token.substring(dash + 1), -1);
                if (s >= 0 && e >= 0) {
                    ranges.add(new int[]{s, e});
                }
            } else {
                int v = OptiFineParserUtils.tryParseInt(token, -1);
                if (v >= 0) {
                    ranges.add(new int[]{v, v});
                }
            }
        }
        return ranges.isEmpty() ? null : ranges.toArray(new int[0][]);
    }

    private static float[][] parseFloatRanges(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        List<float[]> ranges = new ArrayList<>();
        for (String rawToken : raw.trim().split("\\s+")) {
            String token = rawToken.replace("%", "");
            if (token.isEmpty()) {
                continue;
            }
            int dash = token.indexOf('-');
            try {
                if (dash > 0 && dash < token.length() - 1) {
                    float lo = Float.parseFloat(token.substring(0, dash));
                    float hi = Float.parseFloat(token.substring(dash + 1));
                    ranges.add(new float[]{Math.min(lo, hi), Math.max(lo, hi)});
                } else {
                    float v = Float.parseFloat(token);
                    ranges.add(new float[]{v, v});
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return ranges.isEmpty() ? null : ranges.toArray(new float[0][]);
    }
}
