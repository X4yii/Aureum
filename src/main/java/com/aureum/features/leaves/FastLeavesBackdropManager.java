package com.aureum.features.leaves;

import com.aureum.AureumMod;
import com.aureum.engine.backend.GLStateTracker;
import net.minecraft.block.Block;
import net.minecraft.block.BlockLeaves;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.registry.IRegistry;
import net.minecraftforge.client.event.ModelBakeEvent;
import net.minecraftforge.client.event.TextureStitchEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class FastLeavesBackdropManager {
    private static final FastLeavesBackdropManager INSTANCE = new FastLeavesBackdropManager();
    private static final EnumFacing[] FACINGS = EnumFacing.values();

    private record LeafSpriteEntry(
            TextureAtlasSprite sprite,
            int width,
            int height,
            List<int[]> originalFrames,
            List<int[]> filledFrames
    ) {
    }

    private final List<LeafSpriteEntry> trackedSprites = new ArrayList<>();
    private boolean appliedState = false;

    private FastLeavesBackdropManager() {
    }

    public static FastLeavesBackdropManager getInstance() {
        return INSTANCE;
    }

    public static boolean isLeafBlock(Block block) {
        if (block == null) {
            return false;
        }
        if (block instanceof BlockLeaves) {
            return true;
        }
        try {
            IBlockState defaultState = block.getDefaultState();
            return defaultState != null && defaultState.getMaterial() == Material.LEAVES;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    public static ResourceLocation resolveSpritePng(String iconName) {
        if (iconName == null || iconName.isEmpty()) {
            return null;
        }
        int colon = iconName.indexOf(':');
        String rawDomain = colon >= 0 ? iconName.substring(0, colon) : "minecraft";
        String rawPath = colon >= 0 ? iconName.substring(colon + 1) : iconName;
        String domain = rawDomain.isEmpty() ? "minecraft" : rawDomain.toLowerCase(Locale.ROOT);
        String path = rawPath.toLowerCase(Locale.ROOT);
        if (path.isEmpty()) {
            return null;
        }
        if (!path.startsWith("textures/")) {
            path = "textures/" + path;
        }
        if (!path.endsWith(".png")) {
            path = path + ".png";
        }
        return new ResourceLocation(domain, path);
    }

    @SubscribeEvent
    public void onTextureStitchPre(TextureStitchEvent.Pre event) {
        if (event != null && event.getMap() != null && "textures".equals(event.getMap().getBasePath())) {
            trackedSprites.clear();
            appliedState = false;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onModelBake(ModelBakeEvent event) {
        trackedSprites.clear();
        appliedState = false;
        if (event == null || event.getModelManager() == null || event.getModelRegistry() == null) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || mc.getTextureMapBlocks() == null) {
            return;
        }

        TextureMap blockMap = mc.getTextureMapBlocks();
        TextureAtlasSprite missing = blockMap.getMissingSprite();
        Set<TextureAtlasSprite> leafSprites = collectLeafSprites(event, missing);
        if (leafSprites.isEmpty()) {
            return;
        }

        IResourceManager resourceManager = mc.getResourceManager();
        for (TextureAtlasSprite sprite : leafSprites) {
            LeafSpriteEntry entry = buildEntry(sprite, resourceManager);
            if (entry != null) {
                trackedSprites.add(entry);
            }
        }

        if (AureumMod.getConfig().enableFastLeavesFill && !trackedSprites.isEmpty()) {
            applyToAtlas(true);
        }
    }

    public void reapplyToAtlas() {
        boolean wantFill = AureumMod.getConfig().enableFastLeavesFill;
        if (trackedSprites.isEmpty() || wantFill == appliedState) {
            return;
        }
        applyToAtlas(wantFill);
    }

    private Set<TextureAtlasSprite> collectLeafSprites(ModelBakeEvent event, TextureAtlasSprite missing) {
        Set<TextureAtlasSprite> sprites = Collections.newSetFromMap(new IdentityHashMap<>());
        IRegistry<ModelResourceLocation, IBakedModel> registry = event.getModelRegistry();
        var stateMapper = event.getModelManager().getBlockModelShapes().getBlockStateMapper();

        for (Block block : Block.REGISTRY) {
            if (!isLeafBlock(block)) {
                continue;
            }
            Map<IBlockState, ModelResourceLocation> variants;
            try {
                variants = stateMapper.getVariants(block);
            } catch (RuntimeException ignored) {
                continue;
            }
            if (variants == null || variants.isEmpty()) {
                continue;
            }
            for (Map.Entry<IBlockState, ModelResourceLocation> pair : variants.entrySet()) {
                IBlockState state = pair.getKey();
                ModelResourceLocation mrl = pair.getValue();
                if (state == null || mrl == null) {
                    continue;
                }
                IBakedModel model = registry.getObject(mrl);
                if (model == null) {
                    continue;
                }
                collectFromModel(model, state, missing, sprites);
            }
        }
        return sprites;
    }

    private static void collectFromModel(
            IBakedModel model,
            IBlockState state,
            TextureAtlasSprite missing,
            Set<TextureAtlasSprite> out
    ) {
        try {
            TextureAtlasSprite particle = model.getParticleTexture();
            addValidSprite(particle, missing, out);
            for (EnumFacing face : FACINGS) {
                List<BakedQuad> quads = model.getQuads(state, face, 0L);
                if (quads != null) {
                    for (int i = 0, n = quads.size(); i < n; i++) {
                        BakedQuad quad = quads.get(i);
                        if (quad != null) {
                            addValidSprite(quad.getSprite(), missing, out);
                        }
                    }
                }
            }
            List<BakedQuad> general = model.getQuads(state, null, 0L);
            if (general != null) {
                for (int i = 0, n = general.size(); i < n; i++) {
                    BakedQuad quad = general.get(i);
                    if (quad != null) {
                        addValidSprite(quad.getSprite(), missing, out);
                    }
                }
            }
        } catch (RuntimeException ignored) {
        }
    }

    private static void addValidSprite(
            TextureAtlasSprite sprite,
            TextureAtlasSprite missing,
            Set<TextureAtlasSprite> out
    ) {
        if (sprite != null && sprite != missing && sprite.getIconWidth() > 0 && sprite.getIconHeight() > 0) {
            out.add(sprite);
        }
    }

    private static LeafSpriteEntry buildEntry(TextureAtlasSprite sprite, IResourceManager resourceManager) {
        if (sprite == null) {
            return null;
        }
        int width = sprite.getIconWidth();
        int height = sprite.getIconHeight();
        if (width <= 0 || height <= 0) {
            return null;
        }
        long expectedLong = (long) width * (long) height;
        if (expectedLong <= 0L || expectedLong > Integer.MAX_VALUE) {
            return null;
        }
        List<int[]> originalFrames = extractFrames(sprite, width, height, (int) expectedLong, resourceManager);
        if (originalFrames.isEmpty()) {
            return null;
        }
        int baseFillRgb = LeafBackdropProcessor.computeFillRgb(originalFrames.get(0));
        if (baseFillRgb < 0) {
            return null;
        }

        List<int[]> filledFrames = new ArrayList<>(originalFrames.size());
        for (int i = 0, n = originalFrames.size(); i < n; i++) {
            int[] frame = originalFrames.get(i);
            int fillRgb = i == 0 ? baseFillRgb : LeafBackdropProcessor.computeFillRgb(frame);
            if (fillRgb < 0) {
                fillRgb = baseFillRgb;
            }
            filledFrames.add(LeafBackdropProcessor.fillTransparentPixels(frame, fillRgb));
        }
        return new LeafSpriteEntry(sprite, width, height, originalFrames, filledFrames);
    }

    private static List<int[]> extractFrames(
            TextureAtlasSprite sprite,
            int width,
            int height,
            int expectedPixels,
            IResourceManager resourceManager
    ) {
        int frameCount = sprite.getFrameCount();
        if (frameCount > 0) {
            List<int[]> frames = new ArrayList<>(frameCount);
            for (int f = 0; f < frameCount; f++) {
                int[][] mip = sprite.getFrameTextureData(f);
                if (mip != null && mip.length > 0 && mip[0] != null && mip[0].length >= expectedPixels) {
                    frames.add(Arrays.copyOf(mip[0], expectedPixels));
                }
            }
            if (!frames.isEmpty()) {
                return frames;
            }
        }
        return loadFramesFromResources(sprite.getIconName(), width, height, expectedPixels, resourceManager);
    }

    private static List<int[]> loadFramesFromResources(
            String iconName,
            int width,
            int height,
            int expectedPixels,
            IResourceManager resourceManager
    ) {
        if (resourceManager == null || expectedPixels <= 0) {
            return Collections.emptyList();
        }
        ResourceLocation pngLoc = resolveSpritePng(iconName);
        if (pngLoc == null) {
            return Collections.emptyList();
        }
        try (IResource resource = resourceManager.getResource(pngLoc)) {
            BufferedImage img = TextureUtil.readBufferedImage(resource.getInputStream());
            if (img == null || img.getWidth() < width || img.getHeight() < height) {
                return Collections.emptyList();
            }
            int count = Math.max(1, img.getHeight() / height);
            List<int[]> frames = new ArrayList<>(count);
            for (int f = 0; f < count; f++) {
                int[] pixels = new int[expectedPixels];
                img.getRGB(0, f * height, width, height, pixels, 0, width);
                frames.add(pixels);
            }
            return frames;
        } catch (IOException | RuntimeException ignored) {
            return Collections.emptyList();
        }
    }

    private void applyToAtlas(boolean filled) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || mc.getTextureMapBlocks() == null) {
            return;
        }
        TextureMap blockMap = mc.getTextureMapBlocks();
        int atlasMips = Math.max(0, blockMap.getMipmapLevels());

        try (GLStateTracker.Scope ignored = GLStateTracker.pushPixelUnpackState()) {
            GlStateManager.bindTexture(blockMap.getGlTextureId());
            for (int i = 0, n = trackedSprites.size(); i < n; i++) {
                LeafSpriteEntry entry = trackedSprites.get(i);
                int effectiveMips = Math.min(atlasMips, LeafBackdropProcessor.maxMipLevelsFor(entry.width(), entry.height()));
                List<int[]> frames = filled ? entry.filledFrames() : entry.originalFrames();
                List<int[][]> mipFrames = new ArrayList<>(frames.size());
                for (int f = 0, fn = frames.size(); f < fn; f++) {
                    int[] frame = frames.get(f);
                    int[][] chain = filled
                            ? LeafBackdropProcessor.generateMipmapChain(frame, entry.width(), entry.height(), effectiveMips)
                            : generateVanillaMips(frame, entry.width(), effectiveMips);
                    if (chain.length > 0) {
                        mipFrames.add(chain);
                    }
                }
                if (mipFrames.isEmpty()) {
                    continue;
                }
                TextureAtlasSprite sprite = entry.sprite();
                if (sprite.hasAnimationMetadata()) {
                    sprite.setFramesTextureData(mipFrames);
                }
                TextureUtil.uploadTextureMipmap(
                        mipFrames.get(0),
                        entry.width(),
                        entry.height(),
                        sprite.getOriginX(),
                        sprite.getOriginY(),
                        false,
                        false
                );
            }
        } catch (RuntimeException e) {
            AureumMod.LOGGER.warn("Failed updating Fast Leaves backdrop sprites in block atlas: {}", e.getMessage());
            return;
        }
        appliedState = filled;
    }

    private static int[][] generateVanillaMips(int[] frame, int width, int mipLevels) {
        int[][] input = new int[mipLevels + 1][];
        input[0] = frame.clone();
        try {
            return TextureUtil.generateMipmapData(mipLevels, width, input);
        } catch (RuntimeException ignored) {
            return new int[][]{ frame.clone() };
        }
    }
}
