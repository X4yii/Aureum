package com.aureum.mixin.client;

import com.aureum.AureumMod;
import com.aureum.core.particle.ParticleCullingManager;
import com.aureum.engine.WorldRenderer;
import com.aureum.engine.pipeline.particle.FastParticleRenderer;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleManager;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ParticleManager.class)
public abstract class MixinParticleManager {
    @Inject(method = "addEffect", at = @At("HEAD"), cancellable = true, require = 0)
    private void aureum$cullDistantSpawn(Particle effect, CallbackInfo ci) {
        if (effect == null || !AureumMod.getConfig().enableFastParticles || !WorldRenderer.getInstance().isActive()) {
            return;
        }
        Entity view = Minecraft.getMinecraft().getRenderViewEntity();
        if (view != null && !ParticleCullingManager.shouldSpawn(effect, view)) {
            ci.cancel();
        }
    }

    @WrapMethod(method = "renderParticles", require = 0)
    private void aureum$wrapRenderParticles(Entity entityIn, float partialTicks, Operation<Void> original) {
        WorldRenderer renderer = WorldRenderer.getInstance();
        renderer.setRenderingParticles(true);
        FastParticleRenderer.getInstance().beginRenderParticles();
        try {
            original.call(entityIn, partialTicks);
        } finally {
            renderer.setRenderingParticles(false);
        }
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

    @WrapOperation(
            method = "renderParticles",
            require = 0,
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/Tessellator;draw()V"
            )
    )
    private void aureum$drawAndFlushParticleLayer(Tessellator tessellator, Operation<Void> original) {
        BufferBuilder buf = tessellator.getBuffer();
        if (buf.getVertexCount() > 0) {
            original.call(tessellator);
        } else {
            buf.finishDrawing();
            buf.reset();
        }
        FastParticleRenderer.getInstance().flushLayer();
    }
}
