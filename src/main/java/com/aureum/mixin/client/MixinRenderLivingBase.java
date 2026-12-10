package com.aureum.mixin.client;

import com.aureum.AureumMod;
import com.aureum.config.EngineConfig;
import com.aureum.engine.backend.GlStateAccess;
import com.aureum.features.emissive.EmissiveTexturesManager;
import com.aureum.features.entitymodels.cem.CemRegistry;
import com.aureum.features.entitymodels.cem.render.CemRenderContext;
import com.aureum.features.entitymodels.random.RandomEntitiesManager;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL11;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(RenderLivingBase.class)
public abstract class MixinRenderLivingBase<T extends EntityLivingBase> {
    @WrapMethod(method = "doRender", require = 1)
    private void aureum$wrapDoRender(
            T entity, double x, double y, double z, float entityYaw, float partialTicks, Operation<Void> original
    ) {
        EngineConfig cfg = AureumMod.getConfig();
        boolean cemActive = cfg.enableCem && CemRegistry.getInstance().hasActiveDefinitions();
        boolean randActive = cfg.enableRandomEntities && RandomEntitiesManager.getInstance().hasActiveVariants();
        boolean emissiveActive = cfg.enableEmissiveTextures && EmissiveTexturesManager.getInstance().hasActiveEntityEmissives();
        if (!cemActive && !randActive && !emissiveActive) {
            original.call(entity, x, y, z, entityYaw, partialTicks);
            return;
        }
        if (cemActive) {
            CemRegistry.getInstance().ensureApplied();
        }
        CemRenderContext.pushRender(entity, partialTicks);
        try {
            original.call(entity, x, y, z, entityYaw, partialTicks);
        } finally {
            CemRenderContext.popRender();
        }
    }

    @WrapMethod(method = "renderModel", require = 1)
    private void aureum$wrapRenderModel(
            T entity,
            float limbSwing,
            float limbSwingAmount,
            float ageInTicks,
            float netHeadYaw,
            float headPitch,
            float scaleFactor,
            Operation<Void> original
    ) {
        EngineConfig cfg = AureumMod.getConfig();
        boolean cemActive = cfg.enableCem && CemRegistry.getInstance().hasActiveDefinitions();
        boolean emissiveActive = cfg.enableEmissiveTextures && EmissiveTexturesManager.getInstance().hasActiveEntityEmissives();
        if (!cemActive && !emissiveActive) {
            original.call(entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch, scaleFactor);
            return;
        }
        ResourceLocation prevBoundTex = null;
        if (emissiveActive) {
            prevBoundTex = EmissiveTexturesManager.getInstance().getLastBoundEntityTexture();
            EmissiveTexturesManager.getInstance().setLastBoundEntityTexture(null);
        }
        if (cemActive) {
            CemRenderContext.updateRenderParams(
                    entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch, scaleFactor, -1.0f
            );
        }
        try {
            original.call(entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch, scaleFactor);
            boolean renderingOutlines = ((RenderAccessor) this).aureum$isRenderOutlines();
            if (emissiveActive && !renderingOutlines && !entity.isInvisible()) {
                ResourceLocation baseTex = EmissiveTexturesManager.getInstance().getLastBoundEntityTexture();
                ResourceLocation emissiveTex = EmissiveTexturesManager.getInstance().getEntityEmissiveTexture(baseTex);
                if (emissiveTex != null) {
                    ModelBase model = ((RenderLivingBase<?>) (Object) this).getMainModel();
                    if (model != null) {
                        float prevLx = OpenGlHelper.lastBrightnessX;
                        float prevLy = OpenGlHelper.lastBrightnessY;
                        boolean prevBlend = GlStateAccess.isBlendEnabled();
                        boolean prevLighting = GlStateAccess.isLightingEnabled();
                        boolean prevDepthMask = GlStateAccess.isDepthMask();
                        int prevDepthFunc = GlStateAccess.getDepthFunc();
                        int prevBlendSrcRgb = GlStateAccess.getBlendSrcRgb();
                        int prevBlendDstRgb = GlStateAccess.getBlendDstRgb();
                        int prevBlendSrcAlpha = GlStateAccess.getBlendSrcAlpha();
                        int prevBlendDstAlpha = GlStateAccess.getBlendDstAlpha();
                        boolean prevPolyOffset = GlStateAccess.isPolygonOffsetFillEnabled();
                        float prevPolyFactor = GlStateAccess.getPolygonOffsetFactor();
                        float prevPolyUnits = GlStateAccess.getPolygonOffsetUnits();
                        ResourceLocation prevCemTex = cemActive ? CemRenderContext.getCurrent().getLastBoundTexture() : null;

                        Minecraft.getMinecraft().getTextureManager().bindTexture(emissiveTex);
                        if (cemActive) {
                            CemRenderContext.setLastBoundTexture(emissiveTex);
                        }
                        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, 240.0f, 240.0f);
                        GlStateManager.enableBlend();
                        GlStateManager.tryBlendFuncSeparate(
                                GlStateManager.SourceFactor.SRC_ALPHA,
                                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                                GlStateManager.SourceFactor.ONE,
                                GlStateManager.DestFactor.ZERO
                        );
                        GlStateManager.depthMask(false);
                        GlStateManager.depthFunc(GL11.GL_LEQUAL);
                        GlStateManager.doPolygonOffset(-1.0f, -1.0f);
                        GlStateManager.enablePolygonOffset();
                        GlStateManager.disableLighting();
                        try {
                            model.render(entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch, scaleFactor);
                        } finally {
                            if (cemActive) {
                                CemRenderContext.setLastBoundTexture(prevCemTex);
                            }
                            if (prevLighting) {
                                GlStateManager.enableLighting();
                            } else {
                                GlStateManager.disableLighting();
                            }
                            GlStateManager.doPolygonOffset(prevPolyFactor, prevPolyUnits);
                            if (prevPolyOffset) {
                                GlStateManager.enablePolygonOffset();
                            } else {
                                GlStateManager.disablePolygonOffset();
                            }
                            GlStateManager.depthFunc(prevDepthFunc);
                            GlStateManager.depthMask(prevDepthMask);
                            GlStateManager.tryBlendFuncSeparate(prevBlendSrcRgb, prevBlendDstRgb, prevBlendSrcAlpha, prevBlendDstAlpha);
                            if (prevBlend) {
                                GlStateManager.enableBlend();
                            } else {
                                GlStateManager.disableBlend();
                            }
                            OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, prevLx, prevLy);
                            if (baseTex != null) {
                                Minecraft.getMinecraft().getTextureManager().bindTexture(baseTex);
                            }
                        }
                    }
                }
            }
        } finally {
            if (emissiveActive) {
                EmissiveTexturesManager.getInstance().setLastBoundEntityTexture(prevBoundTex);
            }
            if (cemActive) {
                CemRenderContext.popAdHoc();
            }
        }
    }

    @WrapMethod(method = "renderLayers", require = 1)
    private void aureum$wrapRenderLayers(
            T entity,
            float limbSwing,
            float limbSwingAmount,
            float partialTicks,
            float ageInTicks,
            float netHeadYaw,
            float headPitch,
            float scaleIn,
            Operation<Void> original
    ) {
        EngineConfig cfg = AureumMod.getConfig();
        boolean cemActive = cfg.enableCem && CemRegistry.getInstance().hasActiveDefinitions();
        boolean randActive = cfg.enableRandomEntities && RandomEntitiesManager.getInstance().hasActiveVariants();
        boolean emissiveActive = cfg.enableEmissiveTextures && EmissiveTexturesManager.getInstance().hasActiveEntityEmissives();
        if (!cemActive && !randActive && !emissiveActive) {
            original.call(entity, limbSwing, limbSwingAmount, partialTicks, ageInTicks, netHeadYaw, headPitch, scaleIn);
            return;
        }
        CemRenderContext.updateRenderParams(
                entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch, scaleIn, partialTicks
        );
        try {
            original.call(entity, limbSwing, limbSwingAmount, partialTicks, ageInTicks, netHeadYaw, headPitch, scaleIn);
        } finally {
            CemRenderContext.popAdHoc();
        }
    }
}
