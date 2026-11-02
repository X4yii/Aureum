package com.aureum.features.entitymodels.cem.render;

public interface CemModelRendererHook {
    void aureum$setModelUpdater(CemModelUpdater updater);

    CemModelUpdater aureum$getModelUpdater();
}
