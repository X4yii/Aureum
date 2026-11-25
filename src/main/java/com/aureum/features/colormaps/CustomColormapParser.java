package com.aureum.features.colormaps;

import com.aureum.features.ctm.CtmParser;
import com.aureum.features.ctm.CtmRule;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import net.minecraft.util.ResourceLocation;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

public final class CustomColormapParser {
    public record ColormapSpec(
            CustomColormap.Format format,
            ResourceLocation source,
            int defaultColor,
            int yOffset,
            int yVariance,
            Set<String> blockKeys,
            CtmRule.BlockMatcher[] blockMatchers
    ) {
    }

    public record ColorPropertiesData(
            Int2IntOpenHashMap skyColorsByDim,
            Int2IntOpenHashMap fogColorsByDim,
            int underwaterColor,
            int underlavaColor,
            int lilypadColor,
            CustomColormap.Format paletteFormat,
            Map<ResourceLocation, CtmRule.BlockMatcher[]> blockPalettes
    ) {
        public static final int UNSET = -1;

        public int skyOverworldColor() {
            return skyColorsByDim.getOrDefault(0, UNSET);
        }

        public int fogOverworldColor() {
            return fogColorsByDim.getOrDefault(0, UNSET);
        }
    }

    private CustomColormapParser() {
    }

    public static ColormapSpec parseCustomProperties(ResourceLocation propsLoc, Properties props) {
        String path = propsLoc.getPath();
        int slash = path.lastIndexOf('/');
        String baseDir = slash >= 0 ? path.substring(0, slash) : "";
        String fileName = slash >= 0 ? path.substring(slash + 1) : path;
        String baseName = fileName.endsWith(".properties")
                ? fileName.substring(0, fileName.length() - ".properties".length())
                : fileName;

        CustomColormap.Format format = CustomColormap.Format.parse(props.getProperty("format"));
        String sourceRaw = props.getProperty("source");
        if (sourceRaw == null || sourceRaw.isBlank()) {
            sourceRaw = baseName + ".png";
        }
        ResourceLocation source = resolveSource(sourceRaw, propsLoc.getNamespace(), baseDir);
        int color = parseHexColor(props.getProperty("color"), 0xFFFFFF);
        int yOffset = tryParseInt(props.getProperty("yOffset"), 0);
        int yVariance = Math.max(0, tryParseInt(props.getProperty("yVariance"), 0));
        String blocksRaw = props.getProperty("blocks");
        Set<String> blocks = parseBlockKeys(blocksRaw);
        CtmRule.BlockMatcher[] matchers = CtmParser.parseMatchBlocks(blocksRaw, 0);

        return new ColormapSpec(format, source, color, yOffset, yVariance, blocks, matchers);
    }

    public static ColorPropertiesData parseColorProperties(String namespace, String baseDir, Properties props) {
        Int2IntOpenHashMap skyByDim = new Int2IntOpenHashMap();
        skyByDim.defaultReturnValue(ColorPropertiesData.UNSET);
        Int2IntOpenHashMap fogByDim = new Int2IntOpenHashMap();
        fogByDim.defaultReturnValue(ColorPropertiesData.UNSET);

        int underwater = parseHexColor(props.getProperty("fog.underwater"),
                parseHexColor(props.getProperty("underwater"), ColorPropertiesData.UNSET));
        int underlava = parseHexColor(props.getProperty("fog.underlava"),
                parseHexColor(props.getProperty("underlava"), ColorPropertiesData.UNSET));
        int lilypad = parseHexColor(props.getProperty("lilypad"), ColorPropertiesData.UNSET);
        CustomColormap.Format paletteFormat = CustomColormap.Format.parse(props.getProperty("palette.format"));

        Map<ResourceLocation, CtmRule.BlockMatcher[]> palettes = new LinkedHashMap<>();
        String palettePrefix = "palette.block.";
        for (String key : props.stringPropertyNames()) {
            if (key.startsWith("sky.world")) {
                int dim = tryParseInt(key.substring("sky.world".length()), Integer.MIN_VALUE);
                if (dim != Integer.MIN_VALUE) {
                    int c = parseHexColor(props.getProperty(key), ColorPropertiesData.UNSET);
                    if (c >= 0) {
                        skyByDim.put(dim, c);
                    }
                }
            } else if (key.equals("sky.end")) {
                int c = parseHexColor(props.getProperty(key), ColorPropertiesData.UNSET);
                if (c >= 0) {
                    skyByDim.put(1, c);
                }
            } else if (key.startsWith("fog.world")) {
                int dim = tryParseInt(key.substring("fog.world".length()), Integer.MIN_VALUE);
                if (dim != Integer.MIN_VALUE) {
                    int c = parseHexColor(props.getProperty(key), ColorPropertiesData.UNSET);
                    if (c >= 0) {
                        fogByDim.put(dim, c);
                    }
                }
            } else if (key.equals("fog.nether")) {
                int c = parseHexColor(props.getProperty(key), ColorPropertiesData.UNSET);
                if (c >= 0) {
                    fogByDim.put(-1, c);
                }
            } else if (key.equals("fog.end")) {
                int c = parseHexColor(props.getProperty(key), ColorPropertiesData.UNSET);
                if (c >= 0) {
                    fogByDim.put(1, c);
                }
            } else if (key.startsWith(palettePrefix)) {
                String relPath = key.substring(palettePrefix.length()).trim();
                if (relPath.isEmpty()) {
                    continue;
                }
                ResourceLocation loc = resolveSource(relPath, namespace, baseDir);
                CtmRule.BlockMatcher[] matchers = CtmParser.parseMatchBlocks(props.getProperty(key), 0);
                if (matchers.length > 0) {
                    palettes.put(loc, matchers);
                }
            }
        }
        return new ColorPropertiesData(skyByDim, fogByDim, underwater, underlava, lilypad, paletteFormat, palettes);
    }

    public static int parseHexColor(String raw, int fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String s = raw.trim();
        if (s.startsWith("#")) {
            s = s.substring(1);
        } else if (s.startsWith("0x") || s.startsWith("0X")) {
            s = s.substring(2);
        }
        try {
            return Integer.parseInt(s, 16) & 0xFFFFFF;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    public static Set<String> parseBlockKeys(String raw) {
        Set<String> out = new LinkedHashSet<>();
        if (raw == null || raw.isBlank()) {
            return out;
        }
        for (String token : raw.trim().split("\\s+")) {
            if (token.isEmpty()) {
                continue;
            }
            String clean = token.toLowerCase(Locale.ROOT);
            int firstColon = clean.indexOf(':');
            if (firstColon < 0) {
                out.add("minecraft:" + clean);
            } else {
                int secondColon = clean.indexOf(':', firstColon + 1);
                out.add(secondColon > 0 ? clean.substring(0, secondColon) : clean);
            }
        }
        return out;
    }

    private static ResourceLocation resolveSource(String raw, String defaultNs, String baseDir) {
        return com.aureum.features.common.OptiFineParserUtils.resolveResource(raw, defaultNs, baseDir, false, ".png");
    }

    private static int tryParseInt(String s, int fallback) {
        return com.aureum.features.common.OptiFineParserUtils.tryParseInt(s, fallback);
    }
}
