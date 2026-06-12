package com.aureum.engine.pipeline.particle;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;

/**
 * Mixin-backed accessor for reading Particle fields without reflection or widening access transformers.
 */
public interface ParticleAccessor {
    double aureum$getPrevPosX();

    double aureum$getPrevPosY();

    double aureum$getPrevPosZ();

    double aureum$getPosX();

    double aureum$getPosY();

    double aureum$getPosZ();

    float aureum$getScale();

    float aureum$getRed();

    float aureum$getGreen();

    float aureum$getBlue();

    float aureum$getAlpha();

    float aureum$getAngle();

    float aureum$getPrevAngle();

    int aureum$getTexIndexX();

    int aureum$getTexIndexY();

    int aureum$getParticleAge();

    TextureAtlasSprite aureum$getParticleTexture();
}
