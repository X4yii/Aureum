package com.aureum.mixin.client;

import com.aureum.engine.AureumWorldRenderer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(World.class)
public abstract class MixinWorld {
    @Inject(method = "getCombinedLight", at = @At("RETURN"), cancellable = true, require = 0)
    private void aureum$applyDynamicLightToEntities(BlockPos pos, int lightValue, CallbackInfoReturnable<Integer> cir) {
        AureumWorldRenderer renderer = AureumWorldRenderer.getInstance();
        if (!renderer.isApplyingEntityDynamicLight() || renderer.isSamplingStaticLightOnly() || pos == null) {
            return;
        }
        int dynCoord = renderer.getDynamicLightLightmapCoordAt(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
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
