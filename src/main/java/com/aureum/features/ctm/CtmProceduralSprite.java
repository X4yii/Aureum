package com.aureum.features.ctm;

import com.aureum.AureumMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.function.Function;

public final class CtmProceduralSprite extends TextureAtlasSprite {
    public enum Mode {
        GLASS_47,
        BOOKSHELF_HORIZONTAL,
        TOP_SEAMLESS
    }

    private static final int BIT_LEFT = 1;
    private static final int BIT_RIGHT = 2;
    private static final int BIT_DOWN = 4;
    private static final int BIT_UP = 8;
    private static final int BIT_UP_LEFT = 16;
    private static final int BIT_UP_RIGHT = 32;
    private static final int BIT_DOWN_LEFT = 64;
    private static final int BIT_DOWN_RIGHT = 128;

    private static final int[] TILE_TO_MASK = buildTileToMaskTable();
    private static final java.util.Map<ResourceLocation, BufferedImage> BASE_IMAGE_CACHE = new java.util.HashMap<>();

    public static void clearBaseImageCache() {
        BASE_IMAGE_CACHE.clear();
    }

    static int getMaskForTile(int tileIndex) {
        return (tileIndex >= 0 && tileIndex < TILE_TO_MASK.length) ? TILE_TO_MASK[tileIndex] : 0;
    }

    private final ResourceLocation basePng;
    private final Mode mode;
    private final int tileIndex;

    public CtmProceduralSprite(String spriteName, ResourceLocation basePng, Mode mode, int tileIndex) {
        super(spriteName);
        this.basePng = basePng;
        this.mode = mode;
        this.tileIndex = tileIndex;
    }

    @Override
    public boolean hasCustomLoader(IResourceManager manager, ResourceLocation location) {
        return true;
    }

    @Override
    public boolean load(
            IResourceManager manager,
            ResourceLocation location,
            Function<ResourceLocation, TextureAtlasSprite> textureGetter
    ) {
        try {
            BufferedImage img = BASE_IMAGE_CACHE.get(basePng);
            if (img == null) {
                try (IResource res = manager.getResource(basePng)) {
                    img = TextureUtil.readBufferedImage(res.getInputStream());
                }
                if (img != null) {
                    BASE_IMAGE_CACHE.put(basePng, img);
                }
            }
            if (img == null) {
                return true;
            }
            int size = img.getWidth();
            int h = Math.min(size, img.getHeight());
            int[] pixels = new int[size * h];
            img.getRGB(0, 0, size, h, pixels, 0, size);

            if (mode == Mode.GLASS_47) {
                applyGlassCtmTile(pixels, size, h, tileIndex);
            } else if (mode == Mode.BOOKSHELF_HORIZONTAL) {
                applyBookshelfHorizontal(pixels, size, h, tileIndex);
            } else if (mode == Mode.TOP_SEAMLESS) {
                applyTopSeamless(pixels, size, h);
            }

            this.width = size;
            this.height = h;
            int mipLevels = Minecraft.getMinecraft().gameSettings.mipmapLevels;
            int[][] mipData = new int[mipLevels + 1][];
            mipData[0] = pixels;
            this.framesTextureData.add(mipData);
            return false;
        } catch (IOException | RuntimeException e) {
            AureumMod.LOGGER.warn("Failed generating built-in CTM sprite {} from {}: {}", getIconName(), basePng, e.getMessage());
            return true;
        }
    }

    public static void applyGlassCtmTile(int[] pixels, int w, int h, int tileIndex) {
        if (tileIndex <= 0 || tileIndex >= TILE_TO_MASK.length) {
            return;
        }
        int mask = TILE_TO_MASK[tileIndex];
        boolean connL = (mask & BIT_LEFT) != 0;
        boolean connR = (mask & BIT_RIGHT) != 0;
        boolean connU = (mask & BIT_UP) != 0;
        boolean connD = (mask & BIT_DOWN) != 0;
        boolean connUL = connU && connL && (mask & BIT_UP_LEFT) != 0;
        boolean connUR = connU && connR && (mask & BIT_UP_RIGHT) != 0;
        boolean connDL = connD && connL && (mask & BIT_DOWN_LEFT) != 0;
        boolean connDR = connD && connR && (mask & BIT_DOWN_RIGHT) != 0;

        int border = Math.max(1, Math.min(w, h) / 16);
        int fillPixel = findInteriorFillPixel(pixels, w, h, border);
        int fillAlpha = (fillPixel >>> 24) & 0xFF;
        int effectiveBorder = (fillAlpha > 0 && fillAlpha < 250 && Math.min(w, h) >= 16) ? border * 2 : border;

        for (int y = 0; y < h; y++) {
            boolean inTop = y < effectiveBorder;
            boolean inBottom = y >= h - effectiveBorder;
            for (int x = 0; x < w; x++) {
                boolean inLeft = x < effectiveBorder;
                boolean inRight = x >= w - effectiveBorder;
                if (!inTop && !inBottom && !inLeft && !inRight) {
                    continue;
                }
                boolean clear = false;
                if (inTop && inLeft) {
                    clear = connUL;
                } else if (inTop && inRight) {
                    clear = connUR;
                } else if (inBottom && inLeft) {
                    clear = connDL;
                } else if (inBottom && inRight) {
                    clear = connDR;
                } else if (inTop) {
                    clear = connU;
                } else if (inBottom) {
                    clear = connD;
                } else if (inLeft) {
                    clear = connL;
                } else if (inRight) {
                    clear = connR;
                }
                if (clear) {
                    if (effectiveBorder > border) {
                        int pAlpha = (pixels[y * w + x] >>> 24) & 0xFF;
                        boolean onOuter = x < border || y < border || x >= w - border || y >= h - border;
                        if (onOuter || pAlpha > fillAlpha + 24) {
                            pixels[y * w + x] = fillPixel;
                        }
                    } else {
                        pixels[y * w + x] = fillPixel;
                    }
                }
            }
        }
    }

    public static void applyTopSeamless(int[] pixels, int w, int h) {
        int band = Math.max(2, (h * 3) / 16);
        if (band * 2 >= h) {
            return;
        }
        for (int y = 0; y < band; y++) {
            int srcY = band + (y % Math.max(1, h - band));
            System.arraycopy(pixels, srcY * w, pixels, y * w, w);
        }
    }

    public static void applyBookshelfHorizontal(int[] pixels, int w, int h, int tileIndex) {
        boolean connL = tileIndex == 1 || tileIndex == 2;
        boolean connR = tileIndex == 0 || tileIndex == 1;
        if (!connL && !connR) {
            return;
        }
        int border = Math.max(1, w / 16);
        int topBand = Math.max(1, h / 16);
        int bottomBand = h - topBand;
        for (int y = topBand; y < bottomBand; y++) {
            int rowOff = y * w;
            if (connL) {
                int src = pixels[rowOff + border];
                for (int x = 0; x < border; x++) {
                    pixels[rowOff + x] = src;
                }
            }
            if (connR) {
                int src = pixels[rowOff + w - 1 - border];
                for (int x = w - border; x < w; x++) {
                    pixels[rowOff + x] = src;
                }
            }
        }
    }

    private static int findInteriorFillPixel(int[] pixels, int w, int h, int border) {
        int bestAlpha = 256;
        int bestPixel = 0;
        int x0 = Math.min(border, w - 1);
        int y0 = Math.min(border, h - 1);
        int x1 = Math.max(x0 + 1, w - border);
        int y1 = Math.max(y0 + 1, h - border);
        for (int y = y0; y < y1; y++) {
            int rowOff = y * w;
            for (int x = x0; x < x1; x++) {
                int p = pixels[rowOff + x];
                int a = (p >>> 24) & 0xFF;
                if (a == 0) {
                    return 0;
                }
                if (a < bestAlpha) {
                    bestAlpha = a;
                    bestPixel = p;
                }
            }
        }
        return bestPixel;
    }

    private static int[] buildTileToMaskTable() {
        int[] table = new int[47];
        boolean[] seen = new boolean[47];
        for (int m = 0; m < 256; m++) {
            int tile = CtmEvaluator.mapMaskToCtm47(m);
            if (tile >= 0 && tile < 47 && !seen[tile]) {
                table[tile] = m;
                seen[tile] = true;
            }
        }
        return table;
    }
}
