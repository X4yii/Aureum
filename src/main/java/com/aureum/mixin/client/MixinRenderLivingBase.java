package com.aureum.mixin.client;

import com.aureum.AureumMod;
import com.aureum.features.entitymodels.cem.CemRegistry;
import com.aureum.features.entitymodels.cem.render.CemRenderContext;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.entity.EntityLivingBase;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(RenderLivingBase.class)
public abstract class MixinRenderLivingBase<T extends EntityLivingBase> {
    @WrapMethod(method = "doRender", require = 0)
    private void aureum$wrapDoRender(
            T entity, double x, double y, double z, float entityYaw, float partialTicks, Operation<Void> original
    ) {
        if (!AureumMod.getConfig().enableCem || !CemRegistry.getInstance().hasActiveDefinitions()) {
            original.call(entity, x, y, z, entityYaw, partialTicks);
            return;
        }
        CemRegistry.getInstance().ensureApplied();
        CemRenderContext.pushRender(entity, partialTicks);
        try {
            original.call(entity, x, y, z, entityYaw, partialTicks);
        } finally {
            CemRenderContext.popRender();
        }
    }

    @WrapMethod(method = "renderModel", require = 0)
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
        if (!AureumMod.getConfig().enableCem || !CemRegistry.getInstance().hasActiveDefinitions()) {
            original.call(entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch, scaleFactor);
            return;
        }
        CemRenderContext.updateRenderParams(
                entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch, scaleFactor, -1.0f
        );
        try {
            original.call(entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch, scaleFactor);
        } finally {
            CemRenderContext.popAdHoc();
        }
    }

    @WrapMethod(method = "renderLayers", require = 0)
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
        if (!AureumMod.getConfig().enableCem || !CemRegistry.getInstance().hasActiveDefinitions()) {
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
