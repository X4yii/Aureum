package com.aureum.features.entitymodels.cem.expr;

public final class CemEvalState {
    private static final double[] EMPTY = new double[0];

    private CemParamSource paramSource;
    private int entityId;
    private double[] localVars = EMPTY;
    private CemSmootherStore smoothers;

    public void reset(CemParamSource paramSource, int entityId, double[] localVars, CemSmootherStore smoothers) {
        this.paramSource = paramSource;
        this.entityId = entityId;
        this.localVars = localVars != null ? localVars : EMPTY;
        this.smoothers = smoothers;
    }

    public double getParam(CemRenderParam param) {
        return paramSource != null ? paramSource.getParam(param) : 0.0;
    }

    public double getLocalVar(int slot) {
        return (slot >= 0 && slot < localVars.length) ? localVars[slot] : 0.0;
    }

    public void setLocalVar(int slot, double value) {
        if (slot >= 0 && slot < localVars.length) {
            localVars[slot] = value;
        }
    }

    public double smooth(int smoothId, double target, double fadeUp, double fadeDown) {
        if (smoothers == null) {
            return target;
        }
        return smoothers.smooth(entityId, smoothId, target, fadeUp, fadeDown);
    }
}
