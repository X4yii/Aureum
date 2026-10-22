package com.aureum.features.entitymodels.cem.expr;

public interface CemParamSource {
    int getEntityId();

    double getParam(CemRenderParam param);
}
