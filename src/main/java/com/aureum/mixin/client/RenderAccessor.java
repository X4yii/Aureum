package com.aureum.mixin.client;

import net.minecraft.client.renderer.entity.Render;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Render.class)
public interface RenderAccessor {
    @Accessor("shadowSize")
    float aureum$getShadowSize();

    @Accessor("shadowSize")
    void aureum$setShadowSize(float shadowSize);

    @Accessor("renderOutlines")
    boolean aureum$isRenderOutlines();
}
