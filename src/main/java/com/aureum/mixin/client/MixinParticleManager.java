package com.aureum.mixin.client;

import com.aureum.core.particle.ParticleCullingManager;
import com.aureum.engine.AureumWorldRenderer;
import com.aureum.engine.pipeline.particle.FastParticleRenderer;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleManager;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ParticleManager.class)
public abstract class MixinParticleManager {
    @Inject(method = "renderParticles", at = @At("HEAD"), require = 0)
    private void aureum$beginParticles(Entity entityIn, float partialTicks, CallbackInfo ci) {
        AureumWorldRenderer.getInstance().setRenderingParticles(true);
        FastParticleRenderer.getInstance().beginRenderParticles();
    }

    @WrapOperation(
            method = "renderParticles",
            require = 0,
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/particle/Particle;renderParticle(Lnet/minecraft/client/renderer/BufferBuilder;Lnet/minecraft/entity/Entity;FFFFFF)V"
            )
    )
    private void aureum$cullOrBatchParticle(
            Particle particle,
            BufferBuilder buffer,
            Entity entityIn,
            float partialTicks,
            float rotationX,
            float rotationZ,
            float rotationYZ,
            float rotationXY,
            float rotationXZ,
            Operation<Void> original
    ) {
        if (!ParticleCullingManager.shouldRender(particle, entityIn)) {
            return;
        }
        if (FastParticleRenderer.getInstance().tryEnqueue(
                particle, entityIn, partialTicks,
                rotationX, rotationZ, rotationYZ, rotationXY, rotationXZ)) {
            return;
        }
        original.call(particle, buffer, entityIn, partialTicks, rotationX, rotationZ, rotationYZ, rotationXY, rotationXZ);
    }

    @Inject(
            method = "renderParticles",
            require = 0,
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/Tessellator;draw()V",
                    shift = At.Shift.AFTER
            )
    )
    private void aureum$flushParticleLayer(Entity entityIn, float partialTicks, CallbackInfo ci) {
        FastParticleRenderer.getInstance().flushLayer();
    }

    @Inject(method = "renderParticles", at = @At("RETURN"), require = 0)
    private void aureum$endParticles(Entity entityIn, float partialTicks, CallbackInfo ci) {
        AureumWorldRenderer.getInstance().setRenderingParticles(false);
    }
}
