package com.aureum.features.ctm;

import com.aureum.features.common.OptiFineParserUtils;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

public final class CtmParser {
    private CtmParser() {
    }

    public static CtmRule parse(ResourceLocation propertiesLocation, InputStream stream) throws IOException {
        Properties props = new Properties();
        props.load(stream);
        return parse(propertiesLocation, props);
    }

    public static CtmRule parse(ResourceLocation propertiesLocation, Properties props) {
        CtmMethod method = CtmMethod.parse(props.getProperty("method"));
        if (method == null) {
            return null;
        }

        String path = propertiesLocation.getPath();
        int lastSlash = path.lastIndexOf('/');
        String baseDir = lastSlash >= 0 ? path.substring(0, lastSlash) : "";
        String fileName = lastSlash >= 0 ? path.substring(lastSlash + 1) : path;
        String baseName = fileName.endsWith(".properties")
                ? fileName.substring(0, fileName.length() - ".properties".length())
                : fileName;

        ResourceLocation[] tiles = parseTiles(props.getProperty("tiles"), propertiesLocation.getNamespace(), baseDir);
        if (tiles.length == 0) {
            return null;
        }

        int globalMetaMask = OptiFineParserUtils.parseMetadataMask(props.getProperty("metadata"));
        CtmRule.BlockMatcher[] blockMatchers = parseMatchBlocks(props.getProperty("matchBlocks"), globalMetaMask);
        Set<String> matchTiles = parseMatchTiles(props.getProperty("matchTiles"));

        if (blockMatchers.length == 0 && matchTiles.isEmpty()) {
            if (baseName.startsWith("block")) {
                String maybeId = baseName.substring(5);
                int id = OptiFineParserUtils.tryParseInt(maybeId, -1);
                if (id >= 0) {
                    blockMatchers = new CtmRule.BlockMatcher[]{new CtmRule.BlockMatcher(maybeId, id, globalMetaMask)};
                }
            } else if (!baseName.isEmpty()) {
                matchTiles.add(baseName);
            }
        }

        CtmMethod.ConnectMode connectMode = CtmMethod.ConnectMode.parse(props.getProperty("connect"));
        if (connectMode == null) {
            connectMode = !matchTiles.isEmpty() ? CtmMethod.ConnectMode.TILE : CtmMethod.ConnectMode.BLOCK;
        }
        CtmMethod.SymmetryMode symmetry = CtmMethod.SymmetryMode.parse(props.getProperty("symmetry"));
        int faceMask = parseFaces(props.getProperty("faces"));
        Set<String> biomes = OptiFineParserUtils.parseTokenSet(props.getProperty("biomes"));

        int minH = OptiFineParserUtils.tryParseInt(props.getProperty("minHeight"), 0);
        int maxH = OptiFineParserUtils.tryParseInt(props.getProperty("maxHeight"), 255);
        int[][] heightRanges = OptiFineParserUtils.parseIntRanges(props.getProperty("heights"));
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

        boolean innerSeams = Boolean.parseBoolean(props.getProperty("innerSeams", "false").trim());
        int width = Math.max(1, OptiFineParserUtils.tryParseInt(props.getProperty("width"), 1));
        int height = Math.max(1, OptiFineParserUtils.tryParseInt(props.getProperty("height"), 1));
        int[] weights = parseWeights(props.getProperty("weights"), tiles.length);

        return new CtmRule(
                propertiesLocation.toString(),
                method,
                connectMode,
                symmetry,
                blockMatchers,
                matchTiles,
                faceMask,
                biomes,
                minH,
                maxH,
                heightRanges,
                innerSeams,
                width,
                height,
                weights,
                tiles,
                null
        );
    }

    public static ResourceLocation[] parseTiles(String raw, String namespace, String baseDir) {
        if (raw == null || raw.isBlank()) {
            return new ResourceLocation[0];
        }
        List<ResourceLocation> out = new ArrayList<>();
        for (String token : raw.trim().split("\\s+")) {
            if (token.isEmpty()) {
                continue;
            }
            if (token.equals("<skip>") || token.equals("<default>")) {
                out.add(null);
                continue;
            }
            int dash = token.indexOf('-');
            if (dash > 0 && dash < token.length() - 1 && token.indexOf('/') < 0 && token.indexOf(':') < 0) {
                int start = OptiFineParserUtils.tryParseInt(token.substring(0, dash), -1);
                int end = OptiFineParserUtils.tryParseInt(token.substring(dash + 1), -1);
                if (start >= 0 && end >= start && end - start <= 256) {
                    for (int i = start; i <= end; i++) {
                        out.add(resolveTileLocation(String.valueOf(i), namespace, baseDir));
                    }
                    continue;
                }
            }
            out.add(resolveTileLocation(token, namespace, baseDir));
        }
        return out.toArray(new ResourceLocation[0]);
    }

    private static ResourceLocation resolveTileLocation(String token, String defaultNamespace, String baseDir) {
        return OptiFineParserUtils.resolveResource(token, defaultNamespace, baseDir, true, "");
    }

    public static CtmRule.BlockMatcher[] parseMatchBlocks(String raw, int globalMetaMask) {
        if (raw == null || raw.isBlank()) {
            return new CtmRule.BlockMatcher[0];
        }
        List<CtmRule.BlockMatcher> out = new ArrayList<>();
        for (String token : raw.trim().split("\\s+")) {
            if (token.isEmpty()) {
                continue;
            }
            int numId = OptiFineParserUtils.tryParseInt(token, -1);
            if (numId >= 0) {
                out.add(new CtmRule.BlockMatcher(token, numId, globalMetaMask));
                continue;
            }
            String[] parts = token.split(":");
            if (parts.length == 0 || parts[0].isEmpty()) {
                continue;
            }
            int idx = 0;
            String blockKey;
            int id = -1;
            if (parts.length == 1) {
                blockKey = "minecraft:" + parts[0];
                idx = 1;
            } else if (parts[1].contains("=") || OptiFineParserUtils.tryParseInt(parts[1], -1) >= 0) {
                id = OptiFineParserUtils.tryParseInt(parts[0], -1);
                blockKey = id >= 0 ? parts[0] : "minecraft:" + parts[0];
                idx = 1;
            } else {
                blockKey = parts[0] + ":" + parts[1];
                idx = 2;
            }

            int metaMask = globalMetaMask;
            boolean hasExplicitMeta = false;
            Map<String, Set<String>> propMap = null;
            for (int i = idx; i < parts.length; i++) {
                String seg = parts[i];
                int eq = seg.indexOf('=');
                if (eq > 0 && eq < seg.length() - 1) {
                    if (propMap == null) {
                        propMap = new LinkedHashMap<>();
                    }
                    String pName = seg.substring(0, eq).toLowerCase(Locale.ROOT);
                    String[] vals = seg.substring(eq + 1).toLowerCase(Locale.ROOT).split(",");
                    Set<String> valSet = propMap.computeIfAbsent(pName, k -> new LinkedHashSet<>());
                    for (String v : vals) {
                        if (!v.isEmpty()) {
                            valSet.add(v);
                        }
                    }
                } else {
                    int maybeMeta = OptiFineParserUtils.tryParseInt(seg, -1);
                    if (maybeMeta >= 0 && maybeMeta <= 15) {
                        if (!hasExplicitMeta) {
                            metaMask = 0;
                            hasExplicitMeta = true;
                        }
                        metaMask |= (1 << maybeMeta);
                    }
                }
            }
            out.add(new CtmRule.BlockMatcher(blockKey, id, metaMask,
                    propMap != null ? propMap : Collections.emptyMap()));
        }
        return out.toArray(new CtmRule.BlockMatcher[0]);
    }

    public static Set<String> parseMatchTiles(String raw) {
        Set<String> out = new LinkedHashSet<>();
        if (raw == null || raw.isBlank()) {
            return out;
        }
        for (String token : raw.trim().split("\\s+")) {
            if (token.isEmpty()) {
                continue;
            }
            String clean = token.trim();
            if (clean.endsWith(".png")) {
                clean = clean.substring(0, clean.length() - 4);
            }
            if (clean.startsWith("textures/")) {
                clean = clean.substring("textures/".length());
            }
            out.add(clean);
            if (clean.indexOf(':') < 0) {
                int slash = clean.lastIndexOf('/');
                if (slash >= 0 && slash + 1 < clean.length()) {
                    out.add(clean.substring(slash + 1));
                }
            }
        }
        return out;
    }

    public static int parseFaces(String raw) {
        if (raw == null || raw.isBlank()) {
            return CtmRule.ALL_FACES_MASK;
        }
        int mask = 0;
        for (String token : raw.trim().toLowerCase(Locale.ROOT).split("\\s+")) {
            switch (token) {
                case "all" -> mask |= CtmRule.ALL_FACES_MASK;
                case "bottom", "down" -> mask |= (1 << EnumFacing.DOWN.getIndex());
                case "top", "up" -> mask |= (1 << EnumFacing.UP.getIndex());
                case "north" -> mask |= (1 << EnumFacing.NORTH.getIndex());
                case "south" -> mask |= (1 << EnumFacing.SOUTH.getIndex());
                case "west" -> mask |= (1 << EnumFacing.WEST.getIndex());
                case "east" -> mask |= (1 << EnumFacing.EAST.getIndex());
                case "sides" -> mask |= (1 << EnumFacing.NORTH.getIndex())
                        | (1 << EnumFacing.SOUTH.getIndex())
                        | (1 << EnumFacing.WEST.getIndex())
                        | (1 << EnumFacing.EAST.getIndex());
                default -> {
                }
            }
        }
        return mask == 0 ? CtmRule.ALL_FACES_MASK : mask;
    }

    private static int[] parseWeights(String raw, int tileCount) {
        if (raw == null || raw.isBlank() || tileCount <= 0) {
            return null;
        }
        String[] parts = raw.trim().split("\\s+");
        int[] weights = new int[tileCount];
        for (int i = 0; i < tileCount; i++) {
            int w = i < parts.length ? OptiFineParserUtils.tryParseInt(parts[i], 1) : 1;
            weights[i] = Math.max(1, w);
        }
        return weights;
    }
}
