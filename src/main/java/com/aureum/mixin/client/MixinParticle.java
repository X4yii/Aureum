package com.aureum.mixin.client;

import com.aureum.AureumMod;
import com.aureum.engine.AureumWorldRenderer;
import com.aureum.engine.pipeline.particle.FastParticleRenderer;
import com.aureum.engine.pipeline.particle.ParticleAccessor;
import net.minecraft.client.particle.Particle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Particle.class)
public abstract class MixinParticle {
    @Unique
    private int aureum$cachedBlockX = Integer.MIN_VALUE;
    @Unique
    private int aureum$cachedBlockY = Integer.MIN_VALUE;
    @Unique
    private int aureum$cachedBlockZ = Integer.MIN_VALUE;
    @Unique
    private int aureum$cachedStaticLight = 0;

    @Inject(method = "getBrightnessForRender", at = @At("HEAD"), cancellable = true, require = 0)
    private void aureum$useCachedLight(float partialTick, CallbackInfoReturnable<Integer> cir) {
        AureumWorldRenderer renderer = AureumWorldRenderer.getInstance();
        if (!renderer.isActive()) {
            return;
        }
        ParticleAccessor acc = (ParticleAccessor) this;
        double px = acc.aureum$getPosX();
        double py = acc.aureum$getPosY();
        double pz = acc.aureum$getPosZ();
        int bx = (int) Math.floor(px);
        int by = (int) Math.floor(py);
        int bz = (int) Math.floor(pz);
        if (bx == aureum$cachedBlockX && by == aureum$cachedBlockY && bz == aureum$cachedBlockZ
                && (acc.aureum$getParticleAge() & 3) != 0) {
            if (isGpuInstancedParticle(this)) {
                cir.setReturnValue(aureum$cachedStaticLight);
                return;
            }
            double ix = acc.aureum$getPrevPosX() + (px - acc.aureum$getPrevPosX()) * partialTick;
            double iy = acc.aureum$getPrevPosY() + (py - acc.aureum$getPrevPosY()) * partialTick;
            double iz = acc.aureum$getPrevPosZ() + (pz - acc.aureum$getPrevPosZ()) * partialTick;
            cir.setReturnValue(applyDynamicLight(aureum$cachedStaticLight, ix, iy, iz));
            return;
        }
        // Ensure vanilla getBrightnessForRender samples pure static world light without dynamic light contamination.
        renderer.setSamplingStaticLightOnly(true);
    }

    @Inject(method = "getBrightnessForRender", at = @At("RETURN"), cancellable = true, require = 0)
    private void aureum$cacheAndApplyDynamicLight(float partialTick, CallbackInfoReturnable<Integer> cir) {
        AureumWorldRenderer renderer = AureumWorldRenderer.getInstance();
        renderer.setSamplingStaticLightOnly(false);

        ParticleAccessor acc = (ParticleAccessor) this;
        double px = acc.aureum$getPosX();
        double py = acc.aureum$getPosY();
        double pz = acc.aureum$getPosZ();
        int baseLight = cir.getReturnValueI();
        aureum$cachedBlockX = (int) Math.floor(px);
        aureum$cachedBlockY = (int) Math.floor(py);
        aureum$cachedBlockZ = (int) Math.floor(pz);
        aureum$cachedStaticLight = baseLight;
        if (isGpuInstancedParticle(this)) {
            return;
        }
        double ix = acc.aureum$getPrevPosX() + (px - acc.aureum$getPrevPosX()) * partialTick;
        double iy = acc.aureum$getPrevPosY() + (py - acc.aureum$getPrevPosY()) * partialTick;
        double iz = acc.aureum$getPrevPosZ() + (pz - acc.aureum$getPrevPosZ()) * partialTick;
        int lit = applyDynamicLight(baseLight, ix, iy, iz);
        if (lit != baseLight) {
            cir.setReturnValue(lit);
        }
    }

    @Unique
    private static boolean isGpuInstancedParticle(Object self) {
        return AureumMod.getConfig().enableFastParticles
                && FastParticleRenderer.isStandardParticleClass(self.getClass());
    }

    @Unique
    private static int applyDynamicLight(int baseLight, double px, double py, double pz) {
        AureumWorldRenderer renderer = AureumWorldRenderer.getInstance();
        if (!renderer.isActive() || renderer.getActiveDynamicLightCount() <= 0) {
            return baseLight;
        }
        int dynCoord = renderer.getDynamicLightLightmapCoordAt(px, py, pz);
        if (dynCoord <= 0) {
            return baseLight;
        }
        int blockCoord = baseLight & 0xFFFF;
        if (dynCoord > blockCoord) {
            return (baseLight & 0xFFFF0000) | dynCoord;
        }
        return baseLight;
    }
}
