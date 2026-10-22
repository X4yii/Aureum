package com.aureum.features.entitymodels.cem.expr;

public interface CemSymbolResolver {
    CemExpr resolvePartVariable(String partPath, CemModelVariable variable) throws CemBindException;

    CemExpr resolveParameter(CemRenderParam param);

    CemExpr resolveLocalVar(String lowerName) throws CemBindException;
}
