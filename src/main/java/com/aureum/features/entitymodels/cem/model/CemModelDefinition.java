package com.aureum.features.entitymodels.cem.model;

import net.minecraft.util.ResourceLocation;

import java.util.Collections;
import java.util.List;

public final class CemModelDefinition {
    public record FaceUv(float u1, float v1, float u2, float v2) {
    }

    public record BoxDef(
            float x, float y, float z,
            float dx, float dy, float dz,
            float sizeAdd,
            int texU, int texV,
            boolean usePerFaceUv,
            FaceUv uvNorth,
            FaceUv uvSouth,
            FaceUv uvEast,
            FaceUv uvWest,
            FaceUv uvUp,
            FaceUv uvDown,
            boolean mirrorU,
            boolean mirrorV
    ) {
    }

    public record SpriteDef(
            int texU, int texV,
            float posX, float posY, float posZ,
            int sizeX, int sizeY, int sizeZ,
            float sizeAdd
    ) {
    }

    public record AnimationDef(String target, String expression) {
    }

    public record PartDef(
            String partName,
            String id,
            boolean attach,
            float scale,
            float tx, float ty, float tz,
            float rx, float ry, float rz,
            boolean mirrorU,
            boolean mirrorV,
            ResourceLocation textureLocation,
            int textureWidth,
            int textureHeight,
            List<BoxDef> boxes,
            List<SpriteDef> sprites,
            List<PartDef> submodels,
            List<AnimationDef> animations
    ) {
    }

    private final String entityName;
    private final ResourceLocation textureLocation;
    private final int textureWidth;
    private final int textureHeight;
    private final float shadowSize;
    private final List<PartDef> rootParts;

    public CemModelDefinition(
            String entityName,
            ResourceLocation textureLocation,
            int textureWidth,
            int textureHeight,
            float shadowSize,
            List<PartDef> rootParts
    ) {
        this.entityName = entityName;
        this.textureLocation = textureLocation;
        this.textureWidth = textureWidth;
        this.textureHeight = textureHeight;
        this.shadowSize = shadowSize;
        this.rootParts = Collections.unmodifiableList(rootParts);
    }

    public String getEntityName() {
        return entityName;
    }

    public ResourceLocation getTextureLocation() {
        return textureLocation;
    }

    public int getTextureWidth() {
        return textureWidth;
    }

    public int getTextureHeight() {
        return textureHeight;
    }

    public float getShadowSize() {
        return shadowSize;
    }

    public List<PartDef> getRootParts() {
        return rootParts;
    }
}
