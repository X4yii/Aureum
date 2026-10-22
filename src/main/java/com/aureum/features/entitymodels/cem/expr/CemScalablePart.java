package com.aureum.features.entitymodels.cem.expr;

public interface CemScalablePart {
    float getScaleX();

    float getScaleY();

    float getScaleZ();

    void setScaleX(float value);

    void setScaleY(float value);

    void setScaleZ(float value);

    boolean isShowBoxes();

    void setShowBoxes(boolean value);
}
