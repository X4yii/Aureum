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
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

public final class CtmCompactSprite extends TextureAtlasSprite {
    private static final int BIT_LEFT = 1;
    private static final int BIT_RIGHT = 2;
    private static final int BIT_DOWN = 4;
    private static final int BIT_UP = 8;
    private static final int BIT_UP_LEFT = 16;
    private static final int BIT_UP_RIGHT = 32;
    private static final int BIT_DOWN_LEFT = 64;
    private static final int BIT_DOWN_RIGHT = 128;

    private static final Map<ResourceLocation, BufferedImage> SOURCE_IMAGE_CACHE = new HashMap<>();

    private final ResourceLocation[] sourcePngs;
    private final int tileIndex;

    public CtmCompactSprite(String spriteName, ResourceLocation[] sourcePngs, int tileIndex) {
        super(spriteName);
        this.sourcePngs = sourcePngs;
        this.tileIndex = tileIndex;
    }

    public static void clearSourceImageCache() {
        SOURCE_IMAGE_CACHE.clear();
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
            BufferedImage[] imgs = new BufferedImage[5];
            int size = 0;
            for (int i = 0; i < 5; i++) {
                ResourceLocation loc = i < sourcePngs.length ? sourcePngs[i] : null;
                if (loc == null) {
                    continue;
                }
                BufferedImage img = SOURCE_IMAGE_CACHE.get(loc);
                if (img == null) {
                    try (IResource res = manager.getResource(loc)) {
                        img = TextureUtil.readBufferedImage(res.getInputStream());
                    }
                    if (img != null) {
                        SOURCE_IMAGE_CACHE.put(loc, img);
                    }
                }
                imgs[i] = img;
                if (img != null && size == 0) {
                    size = img.getWidth();
                }
            }
            if (size <= 0 || imgs[0] == null) {
                return true;
            }
            int h = Math.min(size, imgs[0].getHeight());
            int[][] srcPixels = new int[5][];
            for (int i = 0; i < 5; i++) {
                BufferedImage src = imgs[i] != null ? imgs[i] : imgs[0];
                int[] buf = new int[size * h];
                int sw = Math.min(size, src.getWidth());
                int sh = Math.min(h, src.getHeight());
                src.getRGB(0, 0, sw, sh, buf, 0, size);
                srcPixels[i] = buf;
            }

            int[] pixels = compositeTile(srcPixels, size, h, tileIndex);
            this.width = size;
            this.height = h;
            int mipLevels = Minecraft.getMinecraft().gameSettings.mipmapLevels;
            int[][] mipData = new int[mipLevels + 1][];
            mipData[0] = pixels;
            this.framesTextureData.add(mipData);
            return false;
        } catch (IOException | RuntimeException e) {
            AureumMod.LOGGER.warn("Failed compositing CTM compact sprite {}: {}", getIconName(), e.getMessage());
            return true;
        }
    }

    public static int[] compositeTile(int[][] srcPixels, int w, int h, int tileIndex) {
        int mask = CtmProceduralSprite.getMaskForTile(tileIndex);
        boolean connL = (mask & BIT_LEFT) != 0;
        boolean connR = (mask & BIT_RIGHT) != 0;
        boolean connU = (mask & BIT_UP) != 0;
        boolean connD = (mask & BIT_DOWN) != 0;
        boolean connUL = connU && connL && (mask & BIT_UP_LEFT) != 0;
        boolean connUR = connU && connR && (mask & BIT_UP_RIGHT) != 0;
        boolean connDL = connD && connL && (mask & BIT_DOWN_LEFT) != 0;
        boolean connDR = connD && connR && (mask & BIT_DOWN_RIGHT) != 0;

        int tlSrc = selectQuadrantSource(connL, connU, connUL);
        int trSrc = selectQuadrantSource(connR, connU, connUR);
        int blSrc = selectQuadrantSource(connL, connD, connDL);
        int brSrc = selectQuadrantSource(connR, connD, connDR);

        int halfW = w / 2;
        int halfH = h / 2;
        int[] out = new int[w * h];
        copyQuadrant(srcPixels[tlSrc], out, w, 0, 0, halfW, halfH);
        copyQuadrant(srcPixels[trSrc], out, w, halfW, 0, w, halfH);
        copyQuadrant(srcPixels[blSrc], out, w, 0, halfH, halfW, h);
        copyQuadrant(srcPixels[brSrc], out, w, halfW, halfH, w, h);
        return out;
    }

    public static int selectQuadrantSource(boolean horizConn, boolean vertConn, boolean diagConn) {
        if (!horizConn && !vertConn) {
            return 0;
        }
        if (horizConn && !vertConn) {
            return 2;
        }
        if (!horizConn) {
            return 3;
        }
        return diagConn ? 1 : 4;
    }

    private static void copyQuadrant(int[] src, int[] dst, int stride, int x0, int y0, int x1, int y1) {
        int span = x1 - x0;
        if (span <= 0) {
            return;
        }
        for (int y = y0; y < y1; y++) {
            int off = y * stride + x0;
            System.arraycopy(src, off, dst, off, span);
        }
    }
}
