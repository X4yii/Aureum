package com.aureum.mixin.client;

import com.aureum.engine.AureumWorldRenderer;
import com.aureum.features.dynamiclights.DynamicLightManager;
import com.aureum.features.dynamiclights.DynamicLightSampler;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(Entity.class)
public abstract class MixinEntity {
    @WrapMethod(method = "getBrightnessForRender", require = 0)
    private int aureum$wrapBrightnessForRender(Operation<Integer> original) {
        AureumWorldRenderer renderer = AureumWorldRenderer.getInstance();
        boolean applyDyn = renderer.isApplyingEntityDynamicLight();
        if (applyDyn) {
            renderer.setSamplingStaticLightOnly(true);
        }
        int combined;
        try {
            combined = original.call();
        } finally {
            if (applyDyn) {
                renderer.setSamplingStaticLightOnly(false);
            }
        }
        if (!applyDyn) {
            return combined;
        }
        Entity self = (Entity) (Object) this;
        double pt = renderer.getFramePartialTicks();
        double ix = self.lastTickPosX + (self.posX - self.lastTickPosX) * pt;
        double iy = self.lastTickPosY + (self.posY - self.lastTickPosY) * pt;
        double iz = self.lastTickPosZ + (self.posZ - self.lastTickPosZ) * pt;
        double yOff = DynamicLightSampler.computeEntitySampleYOffset(self);
        int dynCoord = Math.max(
                DynamicLightManager.getEntityLightLevel(self) << 4,
                renderer.getDynamicLightLightmapCoordAt(ix, iy + yOff, iz)
        );
        if (dynCoord <= 0) {
            return combined;
        }
        return DynamicLightSampler.combineLightmapCoord(combined, dynCoord);
    }
}
