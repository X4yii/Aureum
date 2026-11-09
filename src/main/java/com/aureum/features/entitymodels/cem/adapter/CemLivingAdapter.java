package com.aureum.features.entitymodels.cem.adapter;

import com.aureum.mixin.client.RenderAccessor;
import com.aureum.mixin.client.RenderLivingBaseAccessor;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.entity.Entity;

import java.util.function.BiFunction;
import java.util.function.Supplier;

public final class CemLivingAdapter implements CemModelAdapter {
    private final Class<? extends Entity> entityClass;
    private final String primaryName;
    private final Supplier<ModelBase> factory;
    private final String[] partNames;
    private final BiFunction<ModelBase, String, ModelRenderer> partLookup;

    public CemLivingAdapter(
            Class<? extends Entity> entityClass,
            String primaryName,
            Supplier<ModelBase> factory,
            String[] partNames,
            BiFunction<ModelBase, String, ModelRenderer> partLookup
    ) {
        this.entityClass = entityClass;
        this.primaryName = primaryName;
        this.factory = factory;
        this.partNames = partNames;
        this.partLookup = partLookup;
    }

    @Override
    public Class<? extends Entity> entityClass() {
        return entityClass;
    }

    @Override
    public String primaryName() {
        return primaryName;
    }

    @Override
    public ModelBase makeModel() {
        return factory.get();
    }

    @Override
    public ModelRenderer getPart(ModelBase model, String partName) {
        return partLookup.apply(model, partName);
    }

    @Override
    public String[] getPartNames() {
        return partNames;
    }

    @Override
    public CemAppliedHandle apply(RenderLivingBase<?> render, ModelBase model, float shadowSize) {
        RenderLivingBaseAccessor livingAcc = (RenderLivingBaseAccessor) render;
        RenderAccessor renderAcc = (RenderAccessor) render;
        ModelBase origModel = livingAcc.aureum$getMainModel();
        float origShadow = renderAcc.aureum$getShadowSize();

        livingAcc.aureum$setMainModel(model);
        if (shadowSize >= 0.0f) {
            renderAcc.aureum$setShadowSize(shadowSize);
        }

        return () -> {
            livingAcc.aureum$setMainModel(origModel);
            renderAcc.aureum$setShadowSize(origShadow);
        };
    }
}
