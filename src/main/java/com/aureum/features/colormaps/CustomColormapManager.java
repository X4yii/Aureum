package com.aureum.features.colormaps;

import com.aureum.AureumMod;
import com.aureum.core.ResourcePackScanner;
import com.aureum.features.ctm.CtmRule;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.block.Block;
import net.minecraft.block.BlockDoublePlant;
import net.minecraft.block.BlockPlanks;
import net.minecraft.block.BlockRedstoneWire;
import net.minecraft.block.BlockTallGrass;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.IResourceManagerReloadListener;
import net.minecraft.init.Blocks;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.biome.Biome;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

public final class CustomColormapManager implements IResourceManagerReloadListener {
    private static final CustomColormapManager INSTANCE = new CustomColormapManager();
    private static final String[] ROOTS = {"mcpatcher/", "optifine/"};

    public record BlockColormapEntry(CtmRule.BlockMatcher matcher, CustomColormap colormap) {
    }

    public static final class ColormapSnapshot {
        private static final Int2IntOpenHashMap EMPTY_INT_MAP = new Int2IntOpenHashMap();
        static {
            EMPTY_INT_MAP.defaultReturnValue(-1);
        }

        public static final ColormapSnapshot EMPTY = new ColormapSnapshot(
                null, null, null, null, null, null, null, null,
                new Int2ObjectOpenHashMap<>(), new Int2ObjectOpenHashMap<>(),
                EMPTY_INT_MAP, EMPTY_INT_MAP,
                -1, -1, -1,
                Collections.emptyMap()
        );

        public final CustomColormap grass;
        public final CustomColormap foliage;
        public final CustomColormap pine;
        public final CustomColormap birch;
        public final CustomColormap water;
        public final CustomColormap underwater;
        public final CustomColormap underlava;
        public final CustomColormap redstone;
        public final Int2ObjectOpenHashMap<CustomColormap> skyByDim;
        public final Int2ObjectOpenHashMap<CustomColormap> fogByDim;
        public final Int2IntOpenHashMap skyFixedByDim;
        public final Int2IntOpenHashMap fogFixedByDim;
        public final int underwaterFixed;
        public final int underlavaFixed;
        public final int lilypadFixed;
        public final Map<Block, List<BlockColormapEntry>> blockOverrides;

        public ColormapSnapshot(
                CustomColormap grass,
                CustomColormap foliage,
                CustomColormap pine,
                CustomColormap birch,
                CustomColormap water,
                CustomColormap underwater,
                CustomColormap underlava,
                CustomColormap redstone,
                Int2ObjectOpenHashMap<CustomColormap> skyByDim,
                Int2ObjectOpenHashMap<CustomColormap> fogByDim,
                Int2IntOpenHashMap skyFixedByDim,
                Int2IntOpenHashMap fogFixedByDim,
                int underwaterFixed,
                int underlavaFixed,
                int lilypadFixed,
                Map<Block, List<BlockColormapEntry>> blockOverrides
        ) {
            this.grass = grass;
            this.foliage = foliage;
            this.pine = pine;
            this.birch = birch;
            this.water = water;
            this.underwater = underwater;
            this.underlava = underlava;
            this.redstone = redstone;
            this.skyByDim = skyByDim;
            this.fogByDim = fogByDim;
            this.skyFixedByDim = skyFixedByDim;
            this.fogFixedByDim = fogFixedByDim;
            this.underwaterFixed = underwaterFixed;
            this.underlavaFixed = underlavaFixed;
            this.lilypadFixed = lilypadFixed;
            this.blockOverrides = blockOverrides;
        }

        public boolean hasBlockColorOverrides() {
            return grass != null || foliage != null || pine != null || birch != null
                    || water != null || redstone != null || lilypadFixed >= 0 || !blockOverrides.isEmpty();
        }

        public boolean hasFogOverrides() {
            return underwater != null || underlava != null || underwaterFixed >= 0 || underlavaFixed >= 0
                    || !fogByDim.isEmpty() || !fogFixedByDim.isEmpty();
        }

        public boolean hasSkyOverrides() {
            return !skyByDim.isEmpty() || !skyFixedByDim.isEmpty();
        }
    }

    private volatile ColormapSnapshot snapshot = ColormapSnapshot.EMPTY;

    private CustomColormapManager() {
    }

    public static CustomColormapManager getInstance() {
        return INSTANCE;
    }

    public boolean hasFogColormaps() {
        return snapshot.hasFogOverrides();
    }

    public boolean hasSkyColormaps() {
        return snapshot.hasSkyOverrides();
    }

    public ColormapSnapshot getSnapshot() {
        return snapshot;
    }

    public int resolveBlockColor(IBlockState state, Biome biome, int y) {
        return resolveBlockColor(state, biome, 0, y, 0);
    }

    @SuppressWarnings("deprecation")
    public int resolveBlockColor(IBlockState state, Biome biome, int x, int y, int z) {
        if (!AureumMod.getConfig().enableCustomColormaps || state == null) {
            return -1;
        }
        ColormapSnapshot snap = this.snapshot;
        if (!snap.hasBlockColorOverrides()) {
            return -1;
        }
        Block block = state.getBlock();
        List<BlockColormapEntry> entries = snap.blockOverrides.get(block);
        if (entries != null) {
            int meta = block.getMetaFromState(state);
            for (int i = entries.size() - 1; i >= 0; i--) {
                BlockColormapEntry entry = entries.get(i);
                if (entry.matcher().matches(block, meta, state)) {
                    return entry.colormap().sample(biome, x, y, z);
                }
            }
        }
        if (block == Blocks.WATER || block == Blocks.FLOWING_WATER) {
            return snap.water != null ? snap.water.sample(biome, x, y, z) : -1;
        }
        if (block == Blocks.GRASS) {
            return snap.grass != null ? snap.grass.sample(biome, x, y, z) : -1;
        }
        if (block == Blocks.TALLGRASS) {
            if (state.getValue(BlockTallGrass.TYPE) != BlockTallGrass.EnumType.DEAD_BUSH) {
                return snap.grass != null ? snap.grass.sample(biome, x, y, z) : -1;
            }
            return -1;
        }
        if (block == Blocks.DOUBLE_PLANT) {
            BlockDoublePlant.EnumPlantType variant = state.getValue(BlockDoublePlant.VARIANT);
            if (variant == BlockDoublePlant.EnumPlantType.GRASS || variant == BlockDoublePlant.EnumPlantType.FERN) {
                return snap.grass != null ? snap.grass.sample(biome, x, y, z) : -1;
            }
            return -1;
        }
        if (block == Blocks.WATERLILY) {
            return snap.lilypadFixed >= 0 ? snap.lilypadFixed : -1;
        }
        if (block == Blocks.REDSTONE_WIRE && snap.redstone != null) {
            return snap.redstone.samplePower(state.getValue(BlockRedstoneWire.POWER));
        }
        if (block == Blocks.LEAVES) {
            BlockPlanks.EnumType type = state.getValue(net.minecraft.block.BlockOldLeaf.VARIANT);
            if (type == BlockPlanks.EnumType.SPRUCE && snap.pine != null) {
                return snap.pine.sample(biome, x, y, z);
            }
            if (type == BlockPlanks.EnumType.BIRCH && snap.birch != null) {
                return snap.birch.sample(biome, x, y, z);
            }
            return snap.foliage != null ? snap.foliage.sample(biome, x, y, z) : -1;
        }
        if (block == Blocks.LEAVES2 || block == Blocks.VINE) {
            return snap.foliage != null ? snap.foliage.sample(biome, x, y, z) : -1;
        }
        return -1;
    }

    public int resolveFogColor(int dimension, Biome biome, int y, boolean inWater, boolean inLava) {
        if (!AureumMod.getConfig().enableCustomColormaps) {
            return -1;
        }
        ColormapSnapshot snap = this.snapshot;
        if (inWater) {
            if (snap.underwater != null) {
                return snap.underwater.sample(biome, y);
            }
            return snap.underwaterFixed;
        }
        if (inLava) {
            if (snap.underlava != null) {
                return snap.underlava.sample(biome, y);
            }
            return snap.underlavaFixed;
        }
        CustomColormap dimFog = snap.fogByDim.get(dimension);
        if (dimFog != null) {
            return dimFog.sample(biome, y);
        }
        return snap.fogFixedByDim.get(dimension);
    }

    public int resolveSkyColor(int dimension, Biome biome, int y) {
        if (!AureumMod.getConfig().enableCustomColormaps) {
            return -1;
        }
        ColormapSnapshot snap = this.snapshot;
        CustomColormap dimSky = snap.skyByDim.get(dimension);
        if (dimSky != null) {
            return dimSky.sample(biome, y);
        }
        return snap.skyFixedByDim.get(dimension);
    }

    @Override
    public void onResourceManagerReload(IResourceManager rm) {
        CustomColormap grass = loadStandardColormap(rm, "colormap/grass.png");
        CustomColormap foliage = loadStandardColormap(rm, "colormap/foliage.png");
        CustomColormap pine = loadStandardColormap(rm, "colormap/pine.png");
        CustomColormap birch = loadStandardColormap(rm, "colormap/birch.png");
        CustomColormap water = loadStandardColormap(rm, "colormap/water.png");
        CustomColormap underwater = loadStandardColormap(rm, "colormap/underwater.png");
        CustomColormap underlava = loadStandardColormap(rm, "colormap/underlava.png");
        CustomColormap redstone = loadStandardColormap(rm, "colormap/redstone.png");

        Int2ObjectOpenHashMap<CustomColormap> skyByDim = new Int2ObjectOpenHashMap<>();
        Int2ObjectOpenHashMap<CustomColormap> fogByDim = new Int2ObjectOpenHashMap<>();
        CustomColormap sky0 = loadStandardColormap(rm, "colormap/sky0.png");
        if (sky0 != null) {
            skyByDim.put(0, sky0);
        }
        CustomColormap fog0 = loadStandardColormap(rm, "colormap/fog0.png");
        if (fog0 != null) {
            fogByDim.put(0, fog0);
        }
        for (String root : ROOTS) {
            List<ResourceLocation> pngs = ResourcePackScanner.findResources("minecraft", root + "colormap/", ".png");
            for (ResourceLocation loc : pngs) {
                String p = loc.getPath();
                int slash = p.lastIndexOf('/');
                String file = slash >= 0 ? p.substring(slash + 1) : p;
                if (file.startsWith("sky") && file.endsWith(".png")) {
                    int dim = tryParseDimensionSuffix(file.substring(3, file.length() - 4));
                    if (dim != Integer.MIN_VALUE) {
                        CustomColormap cm = loadColormapImage(rm, loc, CustomColormap.Format.VANILLA, 0xFFFFFF, 0, 0, Collections.emptySet());
                        if (cm != null) {
                            skyByDim.put(dim, cm);
                        }
                    }
                } else if (file.startsWith("fog") && file.endsWith(".png")) {
                    int dim = tryParseDimensionSuffix(file.substring(3, file.length() - 4));
                    if (dim != Integer.MIN_VALUE) {
                        CustomColormap cm = loadColormapImage(rm, loc, CustomColormap.Format.VANILLA, 0xFFFFFF, 0, 0, Collections.emptySet());
                        if (cm != null) {
                            fogByDim.put(dim, cm);
                        }
                    }
                }
            }
        }

        Int2IntOpenHashMap skyFixedByDim = new Int2IntOpenHashMap();
        skyFixedByDim.defaultReturnValue(-1);
        Int2IntOpenHashMap fogFixedByDim = new Int2IntOpenHashMap();
        fogFixedByDim.defaultReturnValue(-1);
        int underwaterFixed = -1;
        int underlavaFixed = -1;
        int lilypadFixed = -1;
        Map<Block, List<BlockColormapEntry>> blockOverrides = new IdentityHashMap<>();

        for (String root : ROOTS) {
            ResourceLocation colorPropsLoc = new ResourceLocation("minecraft", root + "color.properties");
            Properties colorProps = tryLoadProperties(rm, colorPropsLoc);
            if (colorProps != null) {
                CustomColormapParser.ColorPropertiesData data =
                        CustomColormapParser.parseColorProperties("minecraft", root.substring(0, root.length() - 1), colorProps);
                skyFixedByDim.putAll(data.skyColorsByDim());
                fogFixedByDim.putAll(data.fogColorsByDim());
                if (data.underwaterColor() >= 0) underwaterFixed = data.underwaterColor();
                if (data.underlavaColor() >= 0) underlavaFixed = data.underlavaColor();
                if (data.lilypadColor() >= 0) lilypadFixed = data.lilypadColor();

                for (Map.Entry<ResourceLocation, CtmRule.BlockMatcher[]> e : data.blockPalettes().entrySet()) {
                    CustomColormap cm = loadColormapImage(rm, e.getKey(), data.paletteFormat(), 0xFFFFFF, 0, 0, Collections.emptySet());
                    if (cm != null) {
                        registerBlockOverrides(blockOverrides, cm, e.getValue());
                    }
                }
            }
        }

        List<ResourceLocation> customProps = new ArrayList<>();
        for (String root : ROOTS) {
            customProps.addAll(ResourcePackScanner.findResources("minecraft", root + "colormap/", ".properties"));
        }
        for (ResourceLocation loc : customProps) {
            Properties p = tryLoadProperties(rm, loc);
            if (p == null) {
                continue;
            }
            CustomColormapParser.ColormapSpec spec = CustomColormapParser.parseCustomProperties(loc, p);
            CustomColormap cm = spec.format() == CustomColormap.Format.FIXED
                    ? new CustomColormap(CustomColormap.Format.FIXED, null, 0, 0, spec.defaultColor(), spec.yOffset(), spec.yVariance(), spec.blockKeys())
                    : loadColormapImage(rm, spec.source(), spec.format(), spec.defaultColor(), spec.yOffset(), spec.yVariance(), spec.blockKeys());
            if (cm != null && spec.blockMatchers().length > 0) {
                registerBlockOverrides(blockOverrides, cm, spec.blockMatchers());
            }
        }

        snapshot = new ColormapSnapshot(
                grass, foliage, pine, birch, water, underwater, underlava, redstone,
                skyByDim, fogByDim, skyFixedByDim, fogFixedByDim,
                underwaterFixed, underlavaFixed, lilypadFixed,
                blockOverrides
        );
    }

    private static int tryParseDimensionSuffix(String suffix) {
        if (suffix == null || suffix.isEmpty()) {
            return Integer.MIN_VALUE;
        }
        try {
            return Integer.parseInt(suffix);
        } catch (NumberFormatException ignored) {
            return Integer.MIN_VALUE;
        }
    }

    private static void registerBlockOverrides(
            Map<Block, List<BlockColormapEntry>> out,
            CustomColormap cm,
            CtmRule.BlockMatcher[] matchers
    ) {
        for (CtmRule.BlockMatcher matcher : matchers) {
            Block b = matcher.numericId() >= 0
                    ? Block.getBlockById(matcher.numericId())
                    : Block.getBlockFromName(matcher.blockKey());
            if (b != null) {
                out.computeIfAbsent(b, k -> new ArrayList<>(1)).add(new BlockColormapEntry(matcher, cm));
            }
        }
    }

    private static CustomColormap loadStandardColormap(IResourceManager rm, String relPath) {
        CustomColormap loaded = null;
        for (String root : ROOTS) {
            ResourceLocation loc = new ResourceLocation("minecraft", root + relPath);
            CustomColormap cm = loadColormapImage(rm, loc, CustomColormap.Format.VANILLA, 0xFFFFFF, 0, 0, Collections.emptySet());
            if (cm != null) {
                loaded = cm;
            }
        }
        return loaded;
    }

    private static CustomColormap loadColormapImage(
            IResourceManager rm,
            ResourceLocation loc,
            CustomColormap.Format format,
            int defaultColor,
            int yOffset,
            int yVariance,
            Set<String> blockKeys
    ) {
        try (IResource res = rm.getResource(loc); InputStream is = res.getInputStream()) {
            BufferedImage img = TextureUtil.readBufferedImage(is);
            if (img == null) {
                return null;
            }
            int w = img.getWidth();
            int h = img.getHeight();
            int[] px = new int[w * h];
            img.getRGB(0, 0, w, h, px, 0, w);
            return new CustomColormap(format, px, w, h, defaultColor, yOffset, yVariance, blockKeys);
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    private static Properties tryLoadProperties(IResourceManager rm, ResourceLocation loc) {
        try (IResource res = rm.getResource(loc); InputStream is = res.getInputStream()) {
            Properties props = new Properties();
            props.load(is);
            return props;
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }
}
