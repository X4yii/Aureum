package com.aureum.features.common;

import net.minecraft.util.ResourceLocation;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class OptiFineParserUtils {
    private OptiFineParserUtils() {
    }

    public static String inferRootPrefix(String baseDir) {
        if (baseDir != null && (baseDir.equals("mcpatcher") || baseDir.startsWith("mcpatcher/"))) {
            return "mcpatcher/";
        }
        return "optifine/";
    }

    public static ResourceLocation resolveResource(
            String raw,
            String defaultNs,
            String baseDir,
            boolean stripTexturesPrefix,
            String ensureExtension
    ) {
        String clean = raw.trim();
        if (ensureExtension != null && ensureExtension.isEmpty() && clean.endsWith(".png")) {
            clean = clean.substring(0, clean.length() - 4);
        }
        String ns = defaultNs;
        int colon = clean.indexOf(':');
        if (colon >= 0) {
            ns = clean.substring(0, colon);
            clean = clean.substring(colon + 1);
        }
        if (clean.startsWith("~/")) {
            clean = inferRootPrefix(baseDir) + clean.substring(2);
        } else if (clean.startsWith("./")) {
            clean = baseDir.isEmpty() ? clean.substring(2) : baseDir + "/" + clean.substring(2);
        } else if (clean.startsWith("/")) {
            clean = clean.substring(1);
        } else if (!clean.contains("/")) {
            clean = baseDir.isEmpty() ? clean : baseDir + "/" + clean;
        }
        if (stripTexturesPrefix && clean.startsWith("textures/")) {
            clean = clean.substring("textures/".length());
        }
        if (ensureExtension != null && !ensureExtension.isEmpty() && !clean.endsWith(ensureExtension)) {
            clean = clean + ensureExtension;
        }
        return new ResourceLocation(ns, clean);
    }

    public static Set<String> parseTokenSet(String raw) {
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

    public static int parseMetadataMask(String raw) {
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
                    for (int m = s; m <= Math.min(15, e); m++) {
                        mask |= (1 << m);
                    }
                }
            } else {
                int m = tryParseInt(token, -1);
                if (m >= 0 && m <= 15) {
                    mask |= (1 << m);
                }
            }
        }
        return mask;
    }

    public static int[][] parseIntRanges(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        List<int[]> ranges = new ArrayList<>();
        for (String token : raw.trim().split("\\s+")) {
            if (token.isEmpty()) {
                continue;
            }
            int dash = token.indexOf('-', token.startsWith("-") ? 1 : 0);
            if (dash > 0 && dash < token.length() - 1) {
                int s = tryParseInt(token.substring(0, dash), Integer.MIN_VALUE);
                int e = tryParseInt(token.substring(dash + 1), Integer.MIN_VALUE);
                if (s != Integer.MIN_VALUE && e != Integer.MIN_VALUE) {
                    ranges.add(s <= e ? new int[]{s, e} : new int[]{e, s});
                }
            } else {
                int v = tryParseInt(token, Integer.MIN_VALUE);
                if (v != Integer.MIN_VALUE) {
                    ranges.add(new int[]{v, v});
                }
            }
        }
        return ranges.isEmpty() ? null : ranges.toArray(new int[0][]);
    }

    public static boolean matchesIntRanges(int[][] ranges, int value) {
        if (ranges == null || ranges.length == 0) {
            return true;
        }
        for (int[] r : ranges) {
            if (value >= r[0] && value <= r[1]) {
                return true;
            }
        }
        return false;
    }

    public static int tryParseInt(String s, int fallback) {
        if (s == null || s.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    public static float tryParseFloat(String s, float fallback) {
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
