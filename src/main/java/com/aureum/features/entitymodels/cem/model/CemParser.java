package com.aureum.features.entitymodels.cem.model;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class CemParser {
    private static final int MAX_SUBMODEL_DEPTH = 32;

    private CemParser() {
    }

    public static CemModelDefinition parseJem(
            ResourceLocation jemLoc,
            String entityName,
            InputStream in,
            IResourceManager resourceManager
    ) {
        JsonElement rootEl = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        return parseRoot(jemLoc, entityName, rootEl, resourceManager);
    }

    public static CemModelDefinition parseJem(
            ResourceLocation jemLoc,
            String entityName,
            String jsonText,
            IResourceManager resourceManager
    ) {
        JsonElement rootEl = JsonParser.parseString(jsonText);
        return parseRoot(jemLoc, entityName, rootEl, resourceManager);
    }

    private static CemModelDefinition parseRoot(
            ResourceLocation jemLoc,
            String entityName,
            JsonElement rootEl,
            IResourceManager resourceManager
    ) {
        if (rootEl == null || !rootEl.isJsonObject()) {
            return null;
        }
        JsonObject root = rootEl.getAsJsonObject();
        String baseDir = CemResourceResolver.parentDir(jemLoc.getPath());
        String defaultNs = jemLoc.getNamespace();

        ResourceLocation texture = null;
        String texStr = getStringOrNull(root, "texture");
        if (texStr != null && !texStr.isEmpty()) {
            texture = CemResourceResolver.resolve(texStr, defaultNs, baseDir, ".png");
        }

        int[] texSize = parseIntArray(root.get("textureSize"), 2);
        int texW = texSize != null ? Math.max(1, texSize[0]) : 64;
        int texH = texSize != null ? Math.max(1, texSize[1]) : 32;
        int[] effectiveTexSize = new int[]{texW, texH};
        float shadowSize = getFloat(root, "shadowSize", -1.0f);

        List<CemModelDefinition.PartDef> rootParts = new ArrayList<>();
        Map<String, JsonObject> idMap = new HashMap<>();

        JsonArray modelsArr = getJsonArray(root, "models");
        if (modelsArr != null) {
            for (JsonElement el : modelsArr) {
                if (!el.isJsonObject()) {
                    continue;
                }
                JsonObject elem = el.getAsJsonObject();
                applyBaseId(elem, idMap);
                String partBaseDir = applyExternalModel(elem, defaultNs, baseDir, resourceManager);
                registerId(elem, idMap);

                CemModelDefinition.PartDef part = parsePart(elem, "", defaultNs, partBaseDir, effectiveTexSize, 0, idMap, resourceManager);
                if (part != null) {
                    rootParts.add(part);
                }
            }
        }

        return new CemModelDefinition(entityName, texture, texW, texH, shadowSize, rootParts);
    }

    private static void applyBaseId(JsonObject elem, Map<String, JsonObject> idMap) {
        String baseId = getStringOrNull(elem, "baseId");
        if (baseId == null || baseId.isEmpty()) {
            return;
        }
        JsonObject baseObj = idMap.get(baseId);
        if (baseObj != null) {
            copyMissingProperties(baseObj, elem);
        }
    }

    private static String applyExternalModel(
            JsonObject elem,
            String defaultNs,
            String baseDir,
            IResourceManager resourceManager
    ) {
        String modelPath = getStringOrNull(elem, "model");
        if (modelPath == null || modelPath.isEmpty()) {
            return baseDir;
        }
        JsonObject external = CemResourceResolver.loadExternalPart(
                modelPath, defaultNs, baseDir, resourceManager
        );
        if (external != null) {
            copyMissingProperties(external, elem);
            ResourceLocation resolved = CemResourceResolver.resolve(modelPath, defaultNs, baseDir, ".jpm");
            return CemResourceResolver.parentDir(resolved.getPath());
        }
        return baseDir;
    }

    private static void registerId(JsonObject elem, Map<String, JsonObject> idMap) {
        String id = getStringOrNull(elem, "id");
        if (id != null && !id.isEmpty()) {
            idMap.putIfAbsent(id, elem);
        }
    }

    private static void copyMissingProperties(JsonObject src, JsonObject dst) {
        for (Map.Entry<String, JsonElement> entry : src.entrySet()) {
            String key = entry.getKey();
            if (!"id".equals(key) && !dst.has(key)) {
                dst.add(key, entry.getValue());
            }
        }
    }

    private static CemModelDefinition.PartDef parsePart(
            JsonObject obj,
            String defaultPartName,
            String defaultNs,
            String baseDir,
            int[] inheritedTexSize,
            int depth,
            Map<String, JsonObject> idMap,
            IResourceManager resourceManager
    ) {
        if (depth > MAX_SUBMODEL_DEPTH) {
            return null;
        }
        String partName = getString(obj, "part", defaultPartName);
        String id = getStringOrNull(obj, "id");
        if (id != null && id.isEmpty()) {
            id = null;
        }
        boolean attach = getBoolean(obj, "attach", false);
        float scale = getFloat(obj, "scale", 1.0f);

        ResourceLocation partTexture = null;
        String texStr = getStringOrNull(obj, "texture");
        if (texStr != null && !texStr.isEmpty()) {
            partTexture = CemResourceResolver.resolve(texStr, defaultNs, baseDir, ".png");
        }

        int[] ownTexSize = parseIntArray(obj.get("textureSize"), 2);
        int[] effectiveTexSize = ownTexSize != null ? ownTexSize : inheritedTexSize;
        int texW = effectiveTexSize != null ? Math.max(1, effectiveTexSize[0]) : 64;
        int texH = effectiveTexSize != null ? Math.max(1, effectiveTexSize[1]) : 32;

        String invert = getString(obj, "invertAxis", "").toLowerCase(Locale.ROOT);
        boolean invX = invert.contains("x");
        boolean invY = invert.contains("y");
        boolean invZ = invert.contains("z");

        float[] translate = parseFloatArray(obj.get("translate"), 3);
        float tx = applySign(translate != null ? translate[0] : 0.0f, invX);
        float ty = applySign(translate != null ? translate[1] : 0.0f, invY);
        float tz = applySign(translate != null ? translate[2] : 0.0f, invZ);

        float[] rotate = parseFloatArray(obj.get("rotate"), 3);
        float rx = applySign(rotate != null ? (float) Math.toRadians(rotate[0]) : 0.0f, invX);
        float ry = applySign(rotate != null ? (float) Math.toRadians(rotate[1]) : 0.0f, invY);
        float rz = applySign(rotate != null ? (float) Math.toRadians(rotate[2]) : 0.0f, invZ);

        String mirrorTex = getString(obj, "mirrorTexture", "").toLowerCase(Locale.ROOT);
        boolean mirrorU = mirrorTex.contains("u");
        boolean mirrorV = mirrorTex.contains("v");

        List<CemModelDefinition.BoxDef> boxes = parseBoxes(getJsonArray(obj, "boxes"), invX, invY, invZ, mirrorU, mirrorV);
        List<CemModelDefinition.SpriteDef> sprites = parseSprites(getJsonArray(obj, "sprites"), invX, invY, invZ);
        List<CemModelDefinition.PartDef> submodels = parseSubmodels(obj, defaultNs, baseDir, effectiveTexSize, depth + 1, idMap, resourceManager);
        List<CemModelDefinition.AnimationDef> animations = parseAnimations(getJsonArray(obj, "animations"));

        return new CemModelDefinition.PartDef(
                partName, id, attach, scale, tx, ty, tz, rx, ry, rz,
                mirrorU, mirrorV, partTexture, texW, texH, boxes, sprites, submodels, animations
        );
    }

    private static List<CemModelDefinition.BoxDef> parseBoxes(
            JsonArray arr, boolean invX, boolean invY, boolean invZ, boolean mirrorU, boolean mirrorV
    ) {
        List<CemModelDefinition.BoxDef> out = new ArrayList<>();
        if (arr == null) {
            return out;
        }
        for (JsonElement el : arr) {
            if (!el.isJsonObject()) {
                continue;
            }
            JsonObject b = el.getAsJsonObject();
            float[] coords = parseFloatArray(b.get("coordinates"), 6);
            if (coords == null) {
                continue;
            }
            float x = invX ? -coords[0] - coords[3] : coords[0];
            float y = invY ? -coords[1] - coords[4] : coords[1];
            float z = invZ ? -coords[2] - coords[5] : coords[2];
            int[] texOff = parseIntArray(b.get("textureOffset"), 2);
            CemModelDefinition.FaceUv uvNorth = firstNonNull(parseFaceUv(b.get("uvNorth")), parseFaceUv(b.get("uvFront")));
            CemModelDefinition.FaceUv uvSouth = firstNonNull(parseFaceUv(b.get("uvSouth")), parseFaceUv(b.get("uvBack")));
            CemModelDefinition.FaceUv uvEast = firstNonNull(parseFaceUv(b.get("uvEast")), parseFaceUv(b.get("uvRight")));
            CemModelDefinition.FaceUv uvWest = firstNonNull(parseFaceUv(b.get("uvWest")), parseFaceUv(b.get("uvLeft")));
            CemModelDefinition.FaceUv uvUp = firstNonNull(parseFaceUv(b.get("uvUp")), parseFaceUv(b.get("uvTop")));
            CemModelDefinition.FaceUv uvDown = firstNonNull(parseFaceUv(b.get("uvDown")), parseFaceUv(b.get("uvBottom")));
            boolean hasPerFaceUv = uvNorth != null || uvSouth != null || uvEast != null
                    || uvWest != null || uvUp != null || uvDown != null;
            if (!hasPerFaceUv && texOff == null) {
                continue;
            }
            out.add(new CemModelDefinition.BoxDef(
                    x, y, z, coords[3], coords[4], coords[5], getFloat(b, "sizeAdd", 0.0f),
                    texOff != null ? texOff[0] : 0, texOff != null ? texOff[1] : 0,
                    hasPerFaceUv, uvNorth, uvSouth, uvEast, uvWest, uvUp, uvDown, mirrorU, mirrorV
            ));
        }
        return out;
    }

    private static List<CemModelDefinition.SpriteDef> parseSprites(
            JsonArray arr, boolean invX, boolean invY, boolean invZ
    ) {
        List<CemModelDefinition.SpriteDef> out = new ArrayList<>();
        if (arr == null) {
            return out;
        }
        for (JsonElement el : arr) {
            if (!el.isJsonObject()) {
                continue;
            }
            JsonObject s = el.getAsJsonObject();
            int[] texOff = parseIntArray(s.get("textureOffset"), 2);
            float[] coords = parseFloatArray(s.get("coordinates"), 6);
            if (texOff == null || coords == null) {
                continue;
            }
            int dx = Math.round(coords[3]);
            int dy = Math.round(coords[4]);
            int dz = Math.round(coords[5]);
            float x = invX ? -coords[0] - dx : coords[0];
            float y = invY ? -coords[1] - dy : coords[1];
            float z = invZ ? -coords[2] - dz : coords[2];
            out.add(new CemModelDefinition.SpriteDef(
                    texOff[0], texOff[1], x, y, z, dx, dy, dz, getFloat(s, "sizeAdd", 0.0f)
            ));
        }
        return out;
    }

    private static List<CemModelDefinition.PartDef> parseSubmodels(
            JsonObject obj,
            String defaultNs,
            String baseDir,
            int[] effectiveTexSize,
            int depth,
            Map<String, JsonObject> idMap,
            IResourceManager resourceManager
    ) {
        List<CemModelDefinition.PartDef> out = new ArrayList<>();
        if (depth > MAX_SUBMODEL_DEPTH) {
            return out;
        }
        JsonElement single = obj.get("submodel");
        if (single != null && single.isJsonObject()) {
            JsonObject subObj = single.getAsJsonObject();
            applyBaseId(subObj, idMap);
            String subBaseDir = applyExternalModel(subObj, defaultNs, baseDir, resourceManager);
            registerId(subObj, idMap);
            CemModelDefinition.PartDef parsed = parsePart(subObj, "", defaultNs, subBaseDir, effectiveTexSize, depth, idMap, resourceManager);
            if (parsed != null) {
                out.add(parsed);
            }
        }
        JsonArray subsArr = getJsonArray(obj, "submodels");
        if (subsArr != null) {
            for (JsonElement sEl : subsArr) {
                if (sEl.isJsonObject()) {
                    JsonObject subObj = sEl.getAsJsonObject();
                    applyBaseId(subObj, idMap);
                    String subBaseDir = applyExternalModel(subObj, defaultNs, baseDir, resourceManager);
                    registerId(subObj, idMap);
                    CemModelDefinition.PartDef parsed = parsePart(subObj, "", defaultNs, subBaseDir, effectiveTexSize, depth, idMap, resourceManager);
                    if (parsed != null) {
                        out.add(parsed);
                    }
                }
            }
        }
        return out;
    }

    private static List<CemModelDefinition.AnimationDef> parseAnimations(JsonArray arr) {
        List<CemModelDefinition.AnimationDef> out = new ArrayList<>();
        if (arr == null) {
            return out;
        }
        for (JsonElement aEl : arr) {
            if (!aEl.isJsonObject()) {
                continue;
            }
            for (Map.Entry<String, JsonElement> entry : aEl.getAsJsonObject().entrySet()) {
                if (entry.getValue().isJsonPrimitive()) {
                    out.add(new CemModelDefinition.AnimationDef(entry.getKey().trim(), entry.getValue().getAsString()));
                }
            }
        }
        return out;
    }

    private static float applySign(float value, boolean invert) {
        return invert ? -value : value;
    }

    private static CemModelDefinition.FaceUv firstNonNull(CemModelDefinition.FaceUv a, CemModelDefinition.FaceUv b) {
        return a != null ? a : b;
    }

    private static CemModelDefinition.FaceUv parseFaceUv(JsonElement el) {
        float[] arr = parseFloatArray(el, 4);
        return arr != null ? new CemModelDefinition.FaceUv(arr[0], arr[1], arr[2], arr[3]) : null;
    }

    private static String getString(JsonObject obj, String key, String def) {
        JsonElement el = obj.get(key);
        return (el != null && el.isJsonPrimitive()) ? el.getAsString() : def;
    }

    private static String getStringOrNull(JsonObject obj, String key) {
        JsonElement el = obj.get(key);
        return (el != null && el.isJsonPrimitive()) ? el.getAsString() : null;
    }

    private static boolean getBoolean(JsonObject obj, String key, boolean def) {
        JsonElement el = obj.get(key);
        return (el != null && el.isJsonPrimitive()) ? el.getAsBoolean() : def;
    }

    private static float getFloat(JsonObject obj, String key, float def) {
        JsonElement el = obj.get(key);
        if (el != null && el.isJsonPrimitive()) {
            try {
                return el.getAsFloat();
            } catch (NumberFormatException ignored) {
                return def;
            }
        }
        return def;
    }

    private static JsonArray getJsonArray(JsonObject obj, String key) {
        JsonElement el = obj.get(key);
        return (el != null && el.isJsonArray()) ? el.getAsJsonArray() : null;
    }

    private static int[] parseIntArray(JsonElement el, int len) {
        if (el == null || !el.isJsonArray() || el.getAsJsonArray().size() < len) {
            return null;
        }
        JsonArray arr = el.getAsJsonArray();
        int[] out = new int[len];
        for (int i = 0; i < len; i++) {
            JsonElement item = arr.get(i);
            if (item == null || !item.isJsonPrimitive()) {
                return null;
            }
            try {
                out[i] = item.getAsInt();
            } catch (NumberFormatException | UnsupportedOperationException ignored) {
                return null;
            }
        }
        return out;
    }

    private static float[] parseFloatArray(JsonElement el, int len) {
        if (el == null || !el.isJsonArray() || el.getAsJsonArray().size() < len) {
            return null;
        }
        JsonArray arr = el.getAsJsonArray();
        float[] out = new float[len];
        for (int i = 0; i < len; i++) {
            JsonElement item = arr.get(i);
            if (item == null || !item.isJsonPrimitive()) {
                return null;
            }
            try {
                out[i] = item.getAsFloat();
            } catch (NumberFormatException | UnsupportedOperationException ignored) {
                return null;
            }
        }
        return out;
    }
}
