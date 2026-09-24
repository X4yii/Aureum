package com.aureum.features.ctm;

import com.aureum.features.common.OptiFineParserUtils;
import net.minecraft.block.Block;
import net.minecraft.block.properties.IProperty;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.biome.Biome;

import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class CtmRule {
    public static final int ALL_FACES_MASK = 0x3F;

    public record BlockMatcher(String blockKey, int numericId, int metadataMask, Map<String, Set<String>> properties) {
        public BlockMatcher(String blockKey, int numericId, int metadataMask) {
            this(blockKey, numericId, metadataMask, Collections.emptyMap());
        }

        public boolean matches(Block block, int meta) {
            return matches(block, meta, null);
        }

        public boolean matches(Block block, int meta, IBlockState state) {
            if (metadataMask != 0 && (metadataMask & (1 << (meta & 15))) == 0) {
                return false;
            }
            boolean blockMatched = false;
            if (numericId >= 0 && Block.getIdFromBlock(block) == numericId) {
                blockMatched = true;
            } else {
                ResourceLocation reg = block.getRegistryName();
                if (reg != null && (reg.toString().equals(blockKey) || reg.getPath().equals(blockKey))) {
                    blockMatched = true;
                }
            }
            if (!blockMatched) {
                return false;
            }
            if (properties == null || properties.isEmpty()) {
                return true;
            }
            if (state == null) {
                return false;
            }
            for (Map.Entry<String, Set<String>> req : properties.entrySet()) {
                String propName = req.getKey();
                Set<String> allowed = req.getValue();
                boolean foundProp = false;
                for (Map.Entry<IProperty<?>, Comparable<?>> entry : state.getProperties().entrySet()) {
                    if (entry.getKey().getName().equalsIgnoreCase(propName)) {
                        foundProp = true;
                        String valName = getPropertyValueName(entry.getKey(), entry.getValue()).toLowerCase(Locale.ROOT);
                        if (!allowed.contains(valName)) {
                            return false;
                        }
                        break;
                    }
                }
                if (!foundProp) {
                    return false;
                }
            }
            return true;
        }

        @SuppressWarnings("unchecked")
        private static <T extends Comparable<T>> String getPropertyValueName(IProperty<?> prop, Comparable<?> val) {
            return ((IProperty<T>) prop).getName((T) val);
        }
    }

    public final String name;
    public final CtmMethod method;
    public final CtmMethod.ConnectMode connectMode;
    public final CtmMethod.SymmetryMode symmetryMode;
    public final BlockMatcher[] blockMatchers;
    public final Set<String> matchTiles;
    public final int faceMask;
    public final Set<String> biomeNames;
    public final int minHeight;
    public final int maxHeight;
    public final int[][] heightRanges;
    public final boolean innerSeams;
    public final int width;
    public final int height;
    public final int[] weights;
    public final int totalWeight;
    public final ResourceLocation[] tileLocations;
    public final TextureAtlasSprite[] sprites;

    public CtmRule(
            String name,
            CtmMethod method,
            CtmMethod.ConnectMode connectMode,
            CtmMethod.SymmetryMode symmetryMode,
            BlockMatcher[] blockMatchers,
            Set<String> matchTiles,
            int faceMask,
            Set<String> biomeNames,
            int minHeight,
            int maxHeight,
            boolean innerSeams,
            int width,
            int height,
            int[] weights,
            ResourceLocation[] tileLocations,
            TextureAtlasSprite[] sprites
    ) {
        this(name, method, connectMode, symmetryMode, blockMatchers, matchTiles, faceMask, biomeNames,
                minHeight, maxHeight, null, innerSeams, width, height, weights, tileLocations, sprites);
    }

    public CtmRule(
            String name,
            CtmMethod method,
            CtmMethod.ConnectMode connectMode,
            CtmMethod.SymmetryMode symmetryMode,
            BlockMatcher[] blockMatchers,
            Set<String> matchTiles,
            int faceMask,
            Set<String> biomeNames,
            int minHeight,
            int maxHeight,
            int[][] heightRanges,
            boolean innerSeams,
            int width,
            int height,
            int[] weights,
            ResourceLocation[] tileLocations,
            TextureAtlasSprite[] sprites
    ) {
        this.name = name;
        this.method = method;
        this.connectMode = connectMode;
        this.symmetryMode = symmetryMode != null ? symmetryMode : CtmMethod.SymmetryMode.NONE;
        this.blockMatchers = blockMatchers != null ? blockMatchers : new BlockMatcher[0];
        this.matchTiles = matchTiles != null ? Collections.unmodifiableSet(matchTiles) : Collections.emptySet();
        this.faceMask = faceMask;
        this.biomeNames = biomeNames != null ? Collections.unmodifiableSet(biomeNames) : Collections.emptySet();
        this.minHeight = minHeight;
        this.maxHeight = maxHeight;
        this.heightRanges = heightRanges;
        this.innerSeams = innerSeams;
        this.width = Math.max(1, width);
        this.height = Math.max(1, height);
        this.weights = weights;
        int sum = 0;
        if (weights != null) {
            for (int w : weights) {
                sum += Math.max(1, w);
            }
        }
        this.totalWeight = sum;
        this.tileLocations = tileLocations != null ? tileLocations : new ResourceLocation[0];
        this.sprites = sprites != null ? sprites : new TextureAtlasSprite[0];
    }

    public CtmRule withResolvedSprites(TextureAtlasSprite[] resolvedSprites) {
        return new CtmRule(
                name, method, connectMode, symmetryMode,
                blockMatchers, matchTiles, faceMask, biomeNames,
                minHeight, maxHeight, heightRanges, innerSeams, width, height,
                weights, tileLocations, resolvedSprites
        );
    }

    @SuppressWarnings("deprecation")
    public boolean matchesBlockState(IBlockState state) {
        if (blockMatchers.length == 0 || state == null) {
            return false;
        }
        Block block = state.getBlock();
        int meta = block.getMetaFromState(state);
        for (BlockMatcher m : blockMatchers) {
            if (m.matches(block, meta, state)) {
                return true;
            }
        }
        return false;
    }

    public boolean matchesFace(EnumFacing face) {
        return face != null && (faceMask & (1 << face.getIndex())) != 0;
    }

    public boolean matchesHeight(int y) {
        if (heightRanges != null && heightRanges.length > 0) {
            return OptiFineParserUtils.matchesIntRanges(heightRanges, y);
        }
        return y >= minHeight && y <= maxHeight;
    }

    public boolean matchesBiome(Biome biome) {
        if (biomeNames.isEmpty()) {
            return true;
        }
        if (biome == null || biome.getRegistryName() == null) {
            return false;
        }
        String full = biome.getRegistryName().toString().toLowerCase(Locale.ROOT);
        String path = biome.getRegistryName().getPath().toLowerCase(Locale.ROOT);
        return biomeNames.contains(full) || biomeNames.contains(path);
    }
}
