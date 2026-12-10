package com.aureum.mixin.client;

import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(TileEntityRendererDispatcher.class)
public interface TileEntityRendererDispatcherAccessor {
    @Accessor(value = "batchBuffer", remap = false)
    Tessellator getBatchBuffer();
}
