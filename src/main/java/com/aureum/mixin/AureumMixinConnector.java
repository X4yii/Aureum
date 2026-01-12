package com.aureum.mixin;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.connect.IMixinConnector;
import zone.rong.mixinbooter.service.ModDiscoverer;

public final class AureumMixinConnector implements IMixinConnector {
    private static final Logger LOGGER = LogManager.getLogger("Aureum/Mixin");

    @Override
    public void connect() {
        checkHardConflict("optifine", "OptiFine");
        checkHardConflict("celeritas", "Celeritas");
        checkHardConflict("nothirium", "Nothirium");
        checkHardConflict("vintagium", "Vintagium");

        if (isPresent("vintagefix")) {
            LOGGER.info("Detected VintageFix: Aureum will coexist without duplicating memory deduplication.");
        }
        if (isPresent("alfheim")) {
            LOGGER.info("Detected Alfheim: Aureum will coexist with Alfheim's lighting engine.");
        }
        if (isPresent("kirino")) {
            LOGGER.info("Detected Kirino Engine: Aureum will coordinate overlapping render hooks.");
        }

        Mixins.addConfiguration("mixins.aureum.json");
        LOGGER.info("Registered mixins.aureum.json via IMixinConnector.");
    }

    private static void checkHardConflict(String modId, String displayName) {
        if (isPresent(modId)) {
            LOGGER.error("Incompatible render mod detected: {} ({}). Please remove {} to use Aureum.",
                    displayName, modId, displayName);
        }
    }

    private static boolean isPresent(String modId) {
        try {
            return ModDiscoverer.isModPresent(modId);
        } catch (Throwable ignored) {
            return false;
        }
    }
}
