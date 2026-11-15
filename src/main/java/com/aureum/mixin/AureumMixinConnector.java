package com.aureum.mixin;

import com.aureum.compat.IncompatibleModRegistry;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.connect.IMixinConnector;
import zone.rong.mixinbooter.service.ModDiscoverer;

import java.util.List;

public final class AureumMixinConnector implements IMixinConnector {
    private static final Logger LOGGER = LogManager.getLogger("Aureum/Mixin");

    @Override
    public void connect() {
        try {
            if (net.minecraftforge.fml.relauncher.FMLLaunchHandler.side() == net.minecraftforge.fml.relauncher.Side.SERVER) {
                LOGGER.info("Detected dedicated server environment; skipping client-only Aureum mixins.");
                return;
            }
        } catch (Throwable ignored) {
        }
        List<IncompatibleModRegistry.IncompatibleEntry> conflicts = IncompatibleModRegistry.scanAndRecordConflicts();
        if (!conflicts.isEmpty()) {
            LOGGER.error(IncompatibleModRegistry.formatConflictSummary(conflicts));
            LOGGER.error("Skipping mixins.aureum.json registration so Forge can display a controlled error screen.");
            return;
        }

        if (isPresent("vintagefix")) {
            LOGGER.info("Detected VintageFix: Aureum will coexist without duplicating memory deduplication.");
        }
        if (isPresent("alfheim")) {
            LOGGER.info("Detected Alfheim: Aureum will coexist with Alfheim's lighting engine.");
        }

        Mixins.registerErrorHandlerClass("com.aureum.mixin.AureumMixinErrorHandler");
        Mixins.addConfiguration("mixins.aureum.json");
        LOGGER.info("Registered mixins.aureum.json via IMixinConnector.");
    }

    private static boolean isPresent(String modId) {
        try {
            return ModDiscoverer.isModPresent(modId);
        } catch (Throwable ignored) {
            return false;
        }
    }
}
