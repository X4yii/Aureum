package com.aureum.mixin.client;

import com.aureum.engine.pipeline.particle.ParticleAccessor;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Particle.class)
public interface MixinParticleAccessor extends ParticleAccessor {
    @Override @Accessor("prevPosX") double aureum$getPrevPosX();
    @Override @Accessor("prevPosY") double aureum$getPrevPosY();
    @Override @Accessor("prevPosZ") double aureum$getPrevPosZ();
    @Override @Accessor("posX") double aureum$getPosX();
    @Override @Accessor("posY") double aureum$getPosY();
    @Override @Accessor("posZ") double aureum$getPosZ();
    @Override @Accessor("particleScale") float aureum$getScale();
    @Override @Accessor("particleRed") float aureum$getRed();
    @Override @Accessor("particleGreen") float aureum$getGreen();
    @Override @Accessor("particleBlue") float aureum$getBlue();
    @Override @Accessor("particleAlpha") float aureum$getAlpha();
    @Override @Accessor("particleAngle") float aureum$getAngle();
    @Override @Accessor("prevParticleAngle") float aureum$getPrevAngle();
    @Override @Accessor("particleTextureIndexX") int aureum$getTexIndexX();
    @Override @Accessor("particleTextureIndexY") int aureum$getTexIndexY();
    @Override @Accessor("particleAge") int aureum$getParticleAge();
    @Override @Accessor("particleTexture") TextureAtlasSprite aureum$getParticleTexture();
}
