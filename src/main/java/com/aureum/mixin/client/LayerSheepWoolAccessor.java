package com.aureum.mixin.client;

import net.minecraft.client.model.ModelSheep1;
import net.minecraft.client.renderer.entity.layers.LayerSheepWool;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(LayerSheepWool.class)
public interface LayerSheepWoolAccessor {
    @Accessor("sheepModel")
    ModelSheep1 aureum$getSheepModel();

    @Mutable
    @Accessor("sheepModel")
    void aureum$setSheepModel(ModelSheep1 model);
}
