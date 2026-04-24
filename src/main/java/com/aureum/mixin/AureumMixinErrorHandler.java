package com.aureum.mixin;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import org.spongepowered.asm.mixin.extensibility.IMixinErrorHandler;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Provides clear diagnostic context when a core Aureum Mixin fails to prepare or apply.
 */
public final class AureumMixinErrorHandler implements IMixinErrorHandler {
    private static final Logger LOGGER = LogManager.getLogger("Aureum/Mixin");

    @Override
    public ErrorAction onPrepareError(IMixinConfig config, Throwable th, IMixinInfo mixin, ErrorAction action) {
        if (config != null && "mixins.aureum.json".equals(config.getName())) {
            LOGGER.error("Aureum failed preparing mixin '{}' from {}: {}",
                    mixin != null ? mixin.getName() : "unknown",
                    config.getName(),
                    th != null ? th.toString() : "unknown error");
        }
        return action;
    }

    @Override
    public ErrorAction onApplyError(String targetClassName, Throwable th, IMixinInfo mixin, ErrorAction action) {
        if (mixin != null && mixin.getConfig() != null && "mixins.aureum.json".equals(mixin.getConfig().getName())) {
            LOGGER.error("Aureum failed applying mixin '{}' to '{}' (likely another mod altered the target method): {}",
                    mixin.getName(),
                    targetClassName,
                    th != null ? th.toString() : "unknown error");
        }
        return action;
    }
}
