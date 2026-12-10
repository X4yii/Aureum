package com.aureum.features.entitymodels.cem.render;

import com.aureum.features.entitymodels.cem.expr.CemScalablePart;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GLAllocation;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.List;

public final class CemModelRenderer extends ModelRenderer implements CemScalablePart {
    private static final float RAD_TO_DEG = 180.0f / (float) Math.PI;

    private final String cemId;
    private float scaleX = 1.0f;
    private float scaleY = 1.0f;
    private float scaleZ = 1.0f;
    private boolean showBoxes = true;
    private ResourceLocation textureLocation;
    private final List<CemModelSprite> sprites = new ArrayList<>();
    private boolean cemCompiled;
    private int cemDisplayList;

    public CemModelRenderer(ModelBase model, String cemId) {
        super(model);
        this.cemId = cemId;
    }

    public String getCemId() {
        return cemId;
    }

    public void setUniformScale(float scale) {
        this.scaleX = scale;
        this.scaleY = scale;
        this.scaleZ = scale;
    }

    @Override
    public float getScaleX() {
        return scaleX;
    }

    @Override
    public float getScaleY() {
        return scaleY;
    }

    @Override
    public float getScaleZ() {
        return scaleZ;
    }

    @Override
    public void setScaleX(float value) {
        this.scaleX = value;
    }

    @Override
    public void setScaleY(float value) {
        this.scaleY = value;
    }

    @Override
    public void setScaleZ(float value) {
        this.scaleZ = value;
    }

    @Override
    public boolean isShowBoxes() {
        return showBoxes;
    }

    @Override
    public void setShowBoxes(boolean value) {
        this.showBoxes = value;
    }

    public void setTextureLocation(ResourceLocation textureLocation) {
        this.textureLocation = textureLocation;
    }

    public void addSprite(CemModelSprite sprite) {
        if (sprite != null) {
            sprites.add(sprite);
        }
    }

    public CemModelRenderer findChildDeep(String id) {
        if (id == null || childModels == null) {
            return null;
        }
        for (int i = 0, n = childModels.size(); i < n; i++) {
            ModelRenderer child = childModels.get(i);
            if (child instanceof CemModelRenderer cmr && id.equals(cmr.cemId)) {
                return cmr;
            }
        }
        for (int i = 0, n = childModels.size(); i < n; i++) {
            ModelRenderer child = childModels.get(i);
            if (child instanceof CemModelRenderer cmr) {
                CemModelRenderer found = cmr.findChildDeep(id);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    public boolean isFiniteTransform() {
        return Float.isFinite(rotationPointX)
                && Float.isFinite(rotationPointY)
                && Float.isFinite(rotationPointZ)
                && Float.isFinite(rotateAngleX)
                && Float.isFinite(rotateAngleY)
                && Float.isFinite(rotateAngleZ)
                && Float.isFinite(offsetX)
                && Float.isFinite(offsetY)
                && Float.isFinite(offsetZ)
                && Float.isFinite(scaleX)
                && Float.isFinite(scaleY)
                && Float.isFinite(scaleZ);
    }

    public void disposeDisplayLists() {
        if (cemCompiled && cemDisplayList != 0) {
            GLAllocation.deleteDisplayLists(cemDisplayList);
            cemDisplayList = 0;
            cemCompiled = false;
        }
        if (childModels != null) {
            for (int i = 0, n = childModels.size(); i < n; i++) {
                if (childModels.get(i) instanceof CemModelRenderer cmr) {
                    cmr.disposeDisplayLists();
                }
            }
        }
    }

    @Override
    public void render(float scale) {
        if (isHidden || !showModel || !isFiniteTransform()) {
            return;
        }
        if (scaleX == 0.0f && scaleY == 0.0f && scaleZ == 0.0f) {
            return;
        }
        if (!cemCompiled) {
            compileCemDisplayList(scale);
        }

        ResourceLocation prevTexture = null;
        boolean boundCustomTex = false;
        if (textureLocation != null) {
            prevTexture = CemRenderContext.getCurrent().getLastBoundTexture();
            Minecraft.getMinecraft().getTextureManager().bindTexture(textureLocation);
            CemRenderContext.setLastBoundTexture(textureLocation);
            boundCustomTex = true;
        }

        boolean hasScale = scaleX != 1.0f || scaleY != 1.0f || scaleZ != 1.0f;
        try {
            GlStateManager.translate(offsetX, offsetY, offsetZ);
            try {
                if (rotateAngleX == 0.0f && rotateAngleY == 0.0f && rotateAngleZ == 0.0f) {
                    if (rotationPointX == 0.0f && rotationPointY == 0.0f && rotationPointZ == 0.0f) {
                        renderScaledOrDirect(scale, hasScale);
                    } else {
                        GlStateManager.translate(rotationPointX * scale, rotationPointY * scale, rotationPointZ * scale);
                        try {
                            renderScaledOrDirect(scale, hasScale);
                        } finally {
                            GlStateManager.translate(-rotationPointX * scale, -rotationPointY * scale, -rotationPointZ * scale);
                        }
                    }
                } else {
                    GlStateManager.pushMatrix();
                    try {
                        GlStateManager.translate(rotationPointX * scale, rotationPointY * scale, rotationPointZ * scale);
                        if (rotateAngleZ != 0.0f) {
                            GlStateManager.rotate(rotateAngleZ * RAD_TO_DEG, 0.0f, 0.0f, 1.0f);
                        }
                        if (rotateAngleY != 0.0f) {
                            GlStateManager.rotate(rotateAngleY * RAD_TO_DEG, 0.0f, 1.0f, 0.0f);
                        }
                        if (rotateAngleX != 0.0f) {
                            GlStateManager.rotate(rotateAngleX * RAD_TO_DEG, 1.0f, 0.0f, 0.0f);
                        }
                        if (hasScale) {
                            GlStateManager.scale(scaleX, scaleY, scaleZ);
                        }
                        drawSelfAndChildren(scale);
                    } finally {
                        GlStateManager.popMatrix();
                    }
                }
            } finally {
                GlStateManager.translate(-offsetX, -offsetY, -offsetZ);
            }
        } finally {
            if (boundCustomTex) {
                CemRenderContext.setLastBoundTexture(prevTexture);
                if (prevTexture != null) {
                    Minecraft.getMinecraft().getTextureManager().bindTexture(prevTexture);
                }
            }
        }
    }

    @Override
    public void renderWithRotation(float scale) {
        if (isHidden || !showModel || !isFiniteTransform()) {
            return;
        }
        if (!cemCompiled) {
            compileCemDisplayList(scale);
        }
        GlStateManager.pushMatrix();
        try {
            GlStateManager.translate(offsetX, offsetY, offsetZ);
            GlStateManager.translate(rotationPointX * scale, rotationPointY * scale, rotationPointZ * scale);
            if (rotateAngleY != 0.0f) {
                GlStateManager.rotate(rotateAngleY * RAD_TO_DEG, 0.0f, 1.0f, 0.0f);
            }
            if (rotateAngleX != 0.0f) {
                GlStateManager.rotate(rotateAngleX * RAD_TO_DEG, 1.0f, 0.0f, 0.0f);
            }
            if (rotateAngleZ != 0.0f) {
                GlStateManager.rotate(rotateAngleZ * RAD_TO_DEG, 0.0f, 0.0f, 1.0f);
            }
            if (scaleX != 1.0f || scaleY != 1.0f || scaleZ != 1.0f) {
                GlStateManager.scale(scaleX, scaleY, scaleZ);
            }
            if (showBoxes && cemDisplayList != 0) {
                GlStateManager.callList(cemDisplayList);
            }
        } finally {
            GlStateManager.popMatrix();
        }
    }

    @Override
    public void postRender(float scale) {
        if (isHidden || !showModel || !isFiniteTransform()) {
            return;
        }
        if (offsetX != 0.0f || offsetY != 0.0f || offsetZ != 0.0f) {
            GlStateManager.translate(offsetX, offsetY, offsetZ);
        }
        if (rotateAngleX == 0.0f && rotateAngleY == 0.0f && rotateAngleZ == 0.0f) {
            if (rotationPointX != 0.0f || rotationPointY != 0.0f || rotationPointZ != 0.0f) {
                GlStateManager.translate(rotationPointX * scale, rotationPointY * scale, rotationPointZ * scale);
            }
        } else {
            GlStateManager.translate(rotationPointX * scale, rotationPointY * scale, rotationPointZ * scale);
            if (rotateAngleZ != 0.0f) {
                GlStateManager.rotate(rotateAngleZ * RAD_TO_DEG, 0.0f, 0.0f, 1.0f);
            }
            if (rotateAngleY != 0.0f) {
                GlStateManager.rotate(rotateAngleY * RAD_TO_DEG, 0.0f, 1.0f, 0.0f);
            }
            if (rotateAngleX != 0.0f) {
                GlStateManager.rotate(rotateAngleX * RAD_TO_DEG, 1.0f, 0.0f, 0.0f);
            }
        }
        if (scaleX != 1.0f || scaleY != 1.0f || scaleZ != 1.0f) {
            GlStateManager.scale(scaleX, scaleY, scaleZ);
        }
    }

    private void renderScaledOrDirect(float scale, boolean hasScale) {
        if (hasScale) {
            GlStateManager.pushMatrix();
            try {
                GlStateManager.scale(scaleX, scaleY, scaleZ);
                drawSelfAndChildren(scale);
            } finally {
                GlStateManager.popMatrix();
            }
        } else {
            drawSelfAndChildren(scale);
        }
    }

    private void drawSelfAndChildren(float scale) {
        if (showBoxes && cemDisplayList != 0) {
            GlStateManager.callList(cemDisplayList);
        }
        if (childModels != null) {
            for (int i = 0, n = childModels.size(); i < n; i++) {
                childModels.get(i).render(scale);
            }
        }
    }

    private void compileCemDisplayList(float scale) {
        if (cubeList.isEmpty() && sprites.isEmpty()) {
            cemDisplayList = 0;
            cemCompiled = true;
            return;
        }
        int listId = GLAllocation.generateDisplayLists(1);
        boolean ok = false;
        GlStateManager.glNewList(listId, GL11.GL_COMPILE);
        try {
            Tessellator tessellator = Tessellator.getInstance();
            BufferBuilder buffer = tessellator.getBuffer();
            for (int i = 0, n = cubeList.size(); i < n; i++) {
                cubeList.get(i).render(buffer, scale);
            }
            for (int i = 0, n = sprites.size(); i < n; i++) {
                sprites.get(i).render(tessellator, scale);
            }
            ok = true;
        } finally {
            GlStateManager.glEndList();
            if (!ok) {
                GLAllocation.deleteDisplayLists(listId);
            }
        }
        cemDisplayList = listId;
        cemCompiled = true;
    }
}
