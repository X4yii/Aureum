package com.aureum.features.entitymodels.cem.adapter;

import com.aureum.mixin.client.LayerSheepWoolAccessor;
import com.aureum.mixin.client.RenderLivingBaseAccessor;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelQuadruped;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.ModelSheep1;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.client.renderer.entity.layers.LayerRenderer;
import net.minecraft.client.renderer.entity.layers.LayerSheepWool;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.EntitySheep;

import java.util.List;

public final class CemSheepWoolAdapter implements CemModelAdapter {
    private static final String[] PARTS = {"head", "body", "leg1", "leg2", "leg3", "leg4"};

    @Override
    public Class<? extends Entity> entityClass() {
        return EntitySheep.class;
    }

    @Override
    public String primaryName() {
        return "sheep_wool";
    }

    @Override
    public ModelBase makeModel() {
        return new ModelSheep1();
    }

    @Override
    public ModelRenderer getPart(ModelBase model, String partName) {
        if (!(model instanceof ModelQuadruped q)) {
            return null;
        }
        return switch (partName) {
            case "head" -> q.head;
            case "body" -> q.body;
            case "leg1" -> q.leg1;
            case "leg2" -> q.leg2;
            case "leg3" -> q.leg3;
            case "leg4" -> q.leg4;
            default -> null;
        };
    }

    @Override
    public String[] getPartNames() {
        return PARTS;
    }

    @Override
    public boolean supportsEntityTextureOverride() {
        return false;
    }

    @Override
    public CemAppliedHandle apply(RenderLivingBase<?> render, ModelBase model, float shadowSize) {
        if (!(model instanceof ModelSheep1 woolModel)) {
            return null;
        }
        List<LayerRenderer<?>> layers = ((RenderLivingBaseAccessor) render).aureum$getLayerRenderers();
        if (layers == null) {
            return null;
        }
        for (int i = 0, n = layers.size(); i < n; i++) {
            if (layers.get(i) instanceof LayerSheepWool woolLayer) {
                LayerSheepWoolAccessor acc = (LayerSheepWoolAccessor) woolLayer;
                ModelSheep1 orig = acc.aureum$getSheepModel();
                acc.aureum$setSheepModel(woolModel);
                return () -> acc.aureum$setSheepModel(orig);
            }
        }
        return null;
    }
}
