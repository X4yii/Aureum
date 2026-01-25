package com.aureum.api.spi;

public interface IEntityRenderBudgetProvider {
    IEntityRenderBudgetProvider NO_OP = entityId -> false;

    boolean isEntitySleeping(int entityId);
}
