package com.aureum.features.entitymodels.cem.adapter;

import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.entity.Entity;

import java.util.ArrayList;
import java.util.List;

public interface CemModelAdapter {
    Class<? extends Entity> entityClass();

    String primaryName();

    ModelBase makeModel();

    ModelRenderer getPart(ModelBase model, String partName);

    String[] getPartNames();

    default List<ModelRenderer> getAllParts(ModelBase model) {
        String[] names = getPartNames();
        List<ModelRenderer> list = new ArrayList<>(names.length);
        for (String name : names) {
            ModelRenderer mr = getPart(model, name);
            if (mr != null) {
                list.add(mr);
            }
        }
        return list;
    }

    default boolean supportsEntityTextureOverride() {
        return true;
    }

    CemAppliedHandle apply(RenderLivingBase<?> render, ModelBase model, float shadowSize);
}
