package com.aureum.features.emissive;

import com.aureum.AureumMod;
import com.aureum.core.ResourcePackScanner;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.event.TextureStitchEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class EmissiveTexturesManager {
    private static final EmissiveTexturesManager INSTANCE = new EmissiveTexturesManager();
    private static final String[] PROPERTY_PATHS = {
            "optifine/emissive.properties",
            "mcpatcher/emissive.properties"
    };
    private static final String[] BLOCK_PREFIXES = {
            "textures/blocks/",
            "textures/block/"
    };

    private volatile String activeSuffix = null;
    private volatile Map<String, String> pendingBlockEmissiveNames = Collections.emptyMap();
    private volatile Map<TextureAtlasSprite, TextureAtlasSprite> blockEmissiveSprites = Collections.emptyMap();
    private volatile Map<ResourceLocation, ResourceLocation> entityEmissiveTextures = Collections.emptyMap();
    private ResourceLocation lastBoundEntityTexture;

    private EmissiveTexturesManager() {
    }

    public static EmissiveTexturesManager getInstance() {
        return INSTANCE;
    }

    public void setLastBoundEntityTexture(ResourceLocation location) {
        this.lastBoundEntityTexture = location;
    }

    public ResourceLocation getLastBoundEntityTexture() {
        return lastBoundEntityTexture;
    }

    public boolean hasActiveBlockEmissives() {
        return !blockEmissiveSprites.isEmpty();
    }

    public boolean hasActiveEntityEmissives() {
        return !entityEmissiveTextures.isEmpty();
    }

    public String getActiveSuffix() {
        return activeSuffix;
    }

    public TextureAtlasSprite getBlockEmissiveSprite(TextureAtlasSprite baseSprite) {
        if (baseSprite == null || blockEmissiveSprites.isEmpty()) {
            return null;
        }
        return blockEmissiveSprites.get(baseSprite);
    }

    public ResourceLocation getEntityEmissiveTexture(ResourceLocation baseTexture) {
        if (baseTexture == null || entityEmissiveTextures.isEmpty()) {
            return null;
        }
        return entityEmissiveTextures.get(baseTexture);
    }

    public static String parseSuffix(String propertiesText) {
        if (propertiesText == null || propertiesText.isEmpty()) {
            return null;
        }
        String cleaned = propertiesText.charAt(0) == '\uFEFF' ? propertiesText.substring(1) : propertiesText;
        String[] lines = cleaned.split("\\R");
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("!")) {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = line.substring(0, eq).trim();
            if ("suffix.emissive".equals(key)) {
                String val = line.substring(eq + 1).trim();
                return val.isEmpty() ? null : val;
            }
        }
        return null;
    }

    public static void extractBlockEmissiveMapping(String domain, String path, String pngSuffix, Map<String, String> out) {
        if (domain == null || path == null || pngSuffix == null || out == null) {
            return;
        }
        if (!pngSuffix.endsWith(".png") || pngSuffix.length() <= ".png".length()) {
            return;
        }
        if (!path.startsWith("textures/") || !path.endsWith(pngSuffix)) {
            return;
        }
        int prefixLen = "textures/".length();
        int emissiveEnd = path.length() - ".png".length();
        int baseEnd = path.length() - pngSuffix.length();
        if (baseEnd <= prefixLen || emissiveEnd <= prefixLen) {
            return;
        }
        String emissiveIcon = path.substring(prefixLen, emissiveEnd);
        String baseIcon = path.substring(prefixLen, baseEnd);
        if (!baseIcon.isEmpty() && !baseIcon.endsWith("/")) {
            out.put(domain + ":" + baseIcon, domain + ":" + emissiveIcon);
        }
    }

    private void scanPacks(IResourceManager resourceManager) {
        if (resourceManager == null) {
            this.activeSuffix = null;
            this.pendingBlockEmissiveNames = Collections.emptyMap();
            this.entityEmissiveTextures = Collections.emptyMap();
            return;
        }
        String suffix = resolveSuffix(resourceManager);
        this.activeSuffix = suffix;
        if (suffix == null || suffix.isEmpty()) {
            this.pendingBlockEmissiveNames = Collections.emptyMap();
            this.entityEmissiveTextures = Collections.emptyMap();
            return;
        }
        Map<String, String> blockMap = new HashMap<>();
        Map<ResourceLocation, ResourceLocation> entityMap = new HashMap<>();
        String pngSuffix = suffix + ".png";

        Set<String> domains = resourceManager.getResourceDomains();
        if (domains == null || domains.isEmpty()) {
            domains = Collections.singleton("minecraft");
        }
        for (String domain : domains) {
            for (String prefix : BLOCK_PREFIXES) {
                List<ResourceLocation> blockFiles = ResourcePackScanner.findResources(domain, prefix, pngSuffix);
                for (ResourceLocation loc : blockFiles) {
                    extractBlockEmissiveMapping(domain, loc.getPath(), pngSuffix, blockMap);
                }
            }
            List<ResourceLocation> entityFiles = ResourcePackScanner.findResources(domain, "textures/entity/", pngSuffix);
            for (ResourceLocation loc : entityFiles) {
                String path = loc.getPath();
                if (!path.endsWith(pngSuffix)) {
                    continue;
                }
                String basePath = path.substring(0, path.length() - pngSuffix.length()) + ".png";
                entityMap.put(new ResourceLocation(domain, basePath), loc);
            }
        }
        this.pendingBlockEmissiveNames = blockMap.isEmpty() ? Collections.emptyMap() : blockMap;
        this.entityEmissiveTextures = entityMap.isEmpty() ? Collections.emptyMap() : entityMap;
        if (!blockMap.isEmpty() || !entityMap.isEmpty()) {
            AureumMod.LOGGER.info("Emissive Textures scanned (suffix='{}', blockCandidates={}, entities={}).",
                    suffix, blockMap.size(), entityMap.size());
        }
    }

    private static boolean isBlocksAtlas(TextureMap map) {
        if (map == null) {
            return false;
        }
        String basePath = map.getBasePath();
        return TextureMap.LOCATION_BLOCKS_TEXTURE.getPath().equals(basePath) || "textures".equals(basePath);
    }

    @SubscribeEvent
    public void onTextureStitchPre(TextureStitchEvent.Pre event) {
        TextureMap map = event.getMap();
        if (!isBlocksAtlas(map)) {
            return;
        }
        ResourcePackScanner.invalidateCache();
        IResourceManager rm = Minecraft.getMinecraft().getResourceManager();
        scanPacks(rm);
        if (pendingBlockEmissiveNames.isEmpty()) {
            return;
        }
        for (String emissiveName : pendingBlockEmissiveNames.values()) {
            map.registerSprite(new ResourceLocation(emissiveName));
        }
    }

    @SubscribeEvent
    public void onTextureStitchPost(TextureStitchEvent.Post event) {
        TextureMap map = event.getMap();
        if (!isBlocksAtlas(map)) {
            return;
        }
        if (pendingBlockEmissiveNames.isEmpty()) {
            this.blockEmissiveSprites = Collections.emptyMap();
            return;
        }
        Map<TextureAtlasSprite, TextureAtlasSprite> resolved = new IdentityHashMap<>(pendingBlockEmissiveNames.size());
        TextureAtlasSprite missing = map.getMissingSprite();
        for (Map.Entry<String, String> entry : pendingBlockEmissiveNames.entrySet()) {
            TextureAtlasSprite base = map.getAtlasSprite(entry.getKey());
            TextureAtlasSprite emissive = map.getAtlasSprite(entry.getValue());
            if (base != null && emissive != null && base != missing && emissive != missing && base != emissive) {
                resolved.put(base, emissive);
            }
        }
        this.blockEmissiveSprites = resolved.isEmpty() ? Collections.emptyMap() : resolved;
        if (!resolved.isEmpty()) {
            AureumMod.LOGGER.info("Emissive Textures active on blocks atlas: {} sprites.", resolved.size());
        }
    }

    private static String resolveSuffix(IResourceManager resourceManager) {
        if (resourceManager == null) {
            return null;
        }
        String found = resolveSuffixInDomain(resourceManager, "minecraft");
        if (found != null) {
            return found;
        }
        Set<String> domains = resourceManager.getResourceDomains();
        if (domains != null) {
            for (String domain : domains) {
                if (!"minecraft".equals(domain)) {
                    found = resolveSuffixInDomain(resourceManager, domain);
                    if (found != null) {
                        return found;
                    }
                }
            }
        }
        return null;
    }

    private static String resolveSuffixInDomain(IResourceManager resourceManager, String domain) {
        for (String path : PROPERTY_PATHS) {
            try {
                IResource res = resourceManager.getResource(new ResourceLocation(domain, path));
                if (res != null) {
                    try (InputStream in = res.getInputStream()) {
                        String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                        String parsed = parseSuffix(text);
                        if (parsed != null) {
                            return parsed;
                        }
                    }
                }
            } catch (IOException ignored) {
            }
        }
        return null;
    }
}
