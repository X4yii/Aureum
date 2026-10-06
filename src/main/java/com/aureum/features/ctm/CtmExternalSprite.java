package com.aureum.features.ctm;

import com.aureum.AureumMod;
import com.aureum.mixin.client.TextureAtlasSpriteAccessor;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.data.AnimationFrame;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import net.minecraft.util.ResourceLocation;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

public final class CtmExternalSprite extends TextureAtlasSprite {
    private final ResourceLocation rawLocation;

    public CtmExternalSprite(ResourceLocation spriteName, ResourceLocation rawLocation) {
        super(spriteName.toString());
        this.rawLocation = rawLocation;
    }

    @Override
    public boolean hasCustomLoader(IResourceManager manager, ResourceLocation location) {
        return true;
    }

    @Override
    public boolean load(IResourceManager manager, ResourceLocation location, Function<ResourceLocation, TextureAtlasSprite> textureGetter) {
        try (IResource res = manager.getResource(rawLocation); InputStream is = res.getInputStream()) {
            BufferedImage img = TextureUtil.readBufferedImage(is);
            if (img == null) {
                return true;
            }
            AnimationMetadataSection animMeta = res.getMetadata("animation");
            int w = img.getWidth();
            int h = img.getHeight();
            this.width = w;
            this.height = (animMeta != null && h > w && w > 0) ? w : h;

            this.framesTextureData.clear();
            if (animMeta != null && h > w && w > 0) {
                int frameCount = h / w;
                for (int f = 0; f < frameCount; f++) {
                    int[] framePixels = new int[w * w];
                    img.getRGB(0, f * w, w, w, framePixels, 0, w);
                    int[][] mip = new int[1][];
                    mip[0] = framePixels;
                    this.framesTextureData.add(mip);
                }
                AnimationMetadataSection effectiveMeta = animMeta;
                if (animMeta.getFrameCount() <= 0) {
                    List<AnimationFrame> frames = new ArrayList<>(frameCount);
                    for (int f = 0; f < frameCount; f++) {
                        frames.add(new AnimationFrame(f, -1));
                    }
                    effectiveMeta = new AnimationMetadataSection(
                            frames,
                            animMeta.getFrameWidth(),
                            animMeta.getFrameHeight(),
                            animMeta.getFrameTime(),
                            animMeta.isInterpolate()
                    );
                }
                if ((Object) this instanceof TextureAtlasSpriteAccessor accessor) {
                    accessor.aureum$setAnimationMetadata(effectiveMeta);
                }
            } else {
                int[] pixels = new int[w * h];
                img.getRGB(0, 0, w, h, pixels, 0, w);
                int[][] mip = new int[1][];
                mip[0] = pixels;
                this.framesTextureData.add(mip);
                if ((Object) this instanceof TextureAtlasSpriteAccessor accessor) {
                    accessor.aureum$setAnimationMetadata(null);
                }
            }
            return false;
        } catch (IOException | RuntimeException e) {
            AureumMod.LOGGER.warn("Failed loading CTM tile {}: {}", rawLocation, e.getMessage());
            return true;
        }
    }
}
