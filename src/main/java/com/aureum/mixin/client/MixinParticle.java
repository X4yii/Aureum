package com.aureum.mixin.client;

import com.aureum.AureumMod;
import com.aureum.engine.AureumWorldRenderer;
import com.aureum.engine.pipeline.particle.FastParticleRenderer;
import com.aureum.engine.pipeline.particle.ParticleAccessor;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.particle.Particle;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(Particle.class)
public abstract class MixinParticle {
    @Unique
    private int aureum$cachedBlockX = Integer.MIN_VALUE;
    @Unique
    private int aureum$cachedBlockY = Integer.MIN_VALUE;
    @Unique
    private int aureum$cachedBlockZ = Integer.MIN_VALUE;
    @Unique
    private int aureum$cachedAge = Integer.MIN_VALUE;
    @Unique
    private int aureum$cachedStaticLight = 0;

    @WrapMethod(method = "getBrightnessForRender", require = 0)
    private int aureum$wrapBrightnessForRender(float partialTick, Operation<Integer> original) {
        AureumWorldRenderer renderer = AureumWorldRenderer.getInstance();
        if (!renderer.isActive()) {
            return original.call(partialTick);
        }
        ParticleAccessor acc = (ParticleAccessor) this;
        double px = acc.aureum$getPosX();
        double py = acc.aureum$getPosY();
        double pz = acc.aureum$getPosZ();
        int bx = (int) Math.floor(px);
        int by = (int) Math.floor(py);
        int bz = (int) Math.floor(pz);
        int age = acc.aureum$getParticleAge();
        if (bx == aureum$cachedBlockX && by == aureum$cachedBlockY && bz == aureum$cachedBlockZ
                && age >= aureum$cachedAge && (age - aureum$cachedAge) < 4) {
            if (isGpuInstancedParticle(this)) {
                return aureum$cachedStaticLight;
            }
            double ix = acc.aureum$getPrevPosX() + (px - acc.aureum$getPrevPosX()) * partialTick;
            double iy = acc.aureum$getPrevPosY() + (py - acc.aureum$getPrevPosY()) * partialTick;
            double iz = acc.aureum$getPrevPosZ() + (pz - acc.aureum$getPrevPosZ()) * partialTick;
            return applyDynamicLight(aureum$cachedStaticLight, ix, iy, iz);
        }
        int baseLight;
        renderer.setSamplingStaticLightOnly(true);
        try {
            baseLight = original.call(partialTick);
        } finally {
            renderer.setSamplingStaticLightOnly(false);
        }
        aureum$cachedBlockX = bx;
        aureum$cachedBlockY = by;
        aureum$cachedBlockZ = bz;
        aureum$cachedAge = age;
        aureum$cachedStaticLight = baseLight;
        if (isGpuInstancedParticle(this)) {
            return baseLight;
        }
        double ix = acc.aureum$getPrevPosX() + (px - acc.aureum$getPrevPosX()) * partialTick;
        double iy = acc.aureum$getPrevPosY() + (py - acc.aureum$getPrevPosY()) * partialTick;
        double iz = acc.aureum$getPrevPosZ() + (pz - acc.aureum$getPrevPosZ()) * partialTick;
        return applyDynamicLight(baseLight, ix, iy, iz);
    }

    @Unique
    private static boolean isGpuInstancedParticle(Object self) {
        return AureumMod.getConfig().enableFastParticles
                && FastParticleRenderer.isStandardParticleClass(self.getClass())
                && FastParticleRenderer.getInstance().isAcceptingParticles();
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
