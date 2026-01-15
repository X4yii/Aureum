package com.aureum.api.spi;

/**
 * Optional provider for entity/tile-entity render budget hints
 * (e.g., sleeping or throttled distant entities).
 */
public interface IEntityRenderBudgetProvider {
    IEntityRenderBudgetProvider NO_OP = entityId -> false;

    boolean isEntitySleeping(int entityId);
}
