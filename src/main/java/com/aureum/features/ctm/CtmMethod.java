package com.aureum.features.ctm;

import java.util.Locale;

public enum CtmMethod {
    CTM,
    CTM_COMPACT,
    HORIZONTAL,
    VERTICAL,
    HORIZONTAL_VERTICAL,
    VERTICAL_HORIZONTAL,
    TOP,
    RANDOM,
    REPEAT,
    FIXED;

    public enum ConnectMode {
        BLOCK,
        TILE,
        MATERIAL,
        STATE;

        public static ConnectMode parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return null;
            }
            return switch (raw.trim().toLowerCase(Locale.ROOT)) {
                case "block" -> BLOCK;
                case "tile" -> TILE;
                case "material" -> MATERIAL;
                case "state" -> STATE;
                default -> null;
            };
        }
    }

    public enum SymmetryMode {
        NONE,
        OPPOSITE,
        ALL;

        public static SymmetryMode parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return NONE;
            }
            return switch (raw.trim().toLowerCase(Locale.ROOT)) {
                case "opposite" -> OPPOSITE;
                case "all" -> ALL;
                default -> NONE;
            };
        }
    }

    public static CtmMethod parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "ctm", "glass" -> CTM;
            case "ctm_compact" -> CTM_COMPACT;
            case "horizontal", "bookshelf" -> HORIZONTAL;
            case "vertical" -> VERTICAL;
            case "horizontal+vertical", "h+v" -> HORIZONTAL_VERTICAL;
            case "vertical+horizontal", "v+h" -> VERTICAL_HORIZONTAL;
            case "top" -> TOP;
            case "random" -> RANDOM;
            case "repeat" -> REPEAT;
            case "fixed" -> FIXED;
            default -> null;
        };
    }
}
