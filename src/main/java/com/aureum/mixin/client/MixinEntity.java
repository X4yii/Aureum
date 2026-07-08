package com.aureum.mixin.client;

import com.aureum.engine.AureumWorldRenderer;
import com.aureum.features.dynamiclights.DynamicLightManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
public abstract class MixinEntity {
    @Inject(method = "getBrightnessForRender", at = @At("RETURN"), cancellable = true, require = 0)
    private void aureum$applyDynamicLightToEntity(CallbackInfoReturnable<Integer> cir) {
        AureumWorldRenderer renderer = AureumWorldRenderer.getInstance();
        if (!renderer.isApplyingEntityDynamicLight()) {
            return;
        }
        Entity self = (Entity) (Object) this;
        double pt = renderer.getFramePartialTicks();
        double ix = self.lastTickPosX + (self.posX - self.lastTickPosX) * pt;
        double iy = self.lastTickPosY + (self.posY - self.lastTickPosY) * pt;
        double iz = self.lastTickPosZ + (self.posZ - self.lastTickPosZ) * pt;
        double yOff = (self instanceof EntityLivingBase)
                ? Math.max(DynamicLightManager.ENTITY_FEET_Y_OFFSET, self.getEyeHeight() * 0.65)
                : DynamicLightManager.ENTITY_FEET_Y_OFFSET;
        int dynCoord = Math.max(
                DynamicLightManager.getEntityLightLevel(self) << 4,
                renderer.getDynamicLightLightmapCoordAt(ix, iy + yOff, iz)
        );
        if (dynCoord <= 0) {
            return;
        }
        int combined = cir.getReturnValueI();
        int blockCoord = combined & 0xFFFF;
        if (dynCoord > blockCoord) {
            cir.setReturnValue((combined & 0xFFFF0000) | dynCoord);
        }
    }
}
