package com.aureum.features.entitymodels.cem.model;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

public final class CemResourceResolver {
    private CemResourceResolver() {
    }

    public static String parentDir(String path) {
        int idx = path.lastIndexOf('/');
        return idx >= 0 ? path.substring(0, idx + 1) : "";
    }

    public static ResourceLocation resolve(String path, String defaultNs, String baseDir, String defaultExt) {
        String p = path.trim();
        while (p.startsWith("/")) {
            p = p.substring(1);
        }
        int lastSlash = p.lastIndexOf('/');
        String filePart = lastSlash >= 0 ? p.substring(lastSlash + 1) : p;
        if (defaultExt != null && !filePart.endsWith(defaultExt) && !filePart.contains(".")) {
            p = p + defaultExt;
        }
        if (p.startsWith("./")) {
            return new ResourceLocation(defaultNs, baseDir + p.substring(2));
        }
        if (p.startsWith("~/")) {
            return new ResourceLocation(defaultNs,
                    com.aureum.features.common.OptiFineParserUtils.inferRootPrefix(baseDir) + p.substring(2));
        }
        if (p.indexOf(':') >= 0) {
            return new ResourceLocation(p);
        }
        if (!p.contains("/")) {
            return new ResourceLocation(defaultNs, baseDir + p);
        }
        return new ResourceLocation(defaultNs, p);
    }

    public static JsonObject loadExternalPart(
            String modelPath,
            String defaultNs,
            String baseDir,
            IResourceManager resourceManager
    ) {
        if (modelPath == null || modelPath.isEmpty() || resourceManager == null) {
            return null;
        }
        ResourceLocation jpmLoc = resolve(modelPath, defaultNs, baseDir, ".jpm");
        try (IResource res = resourceManager.getResource(jpmLoc);
             InputStream is = res.getInputStream()) {
            JsonElement parsed = JsonParser.parseReader(new InputStreamReader(is, StandardCharsets.UTF_8));
            return (parsed != null && parsed.isJsonObject()) ? parsed.getAsJsonObject() : null;
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }
}
