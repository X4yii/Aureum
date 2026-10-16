package com.aureum.mixin.client;

import net.minecraft.client.model.ModelBase;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.client.renderer.entity.layers.LayerRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

@Mixin(RenderLivingBase.class)
public interface RenderLivingBaseAccessor {
    @Accessor("mainModel")
    ModelBase aureum$getMainModel();

    @Accessor("mainModel")
    void aureum$setMainModel(ModelBase model);

    @Accessor("layerRenderers")
    List<LayerRenderer<?>> aureum$getLayerRenderers();
}
