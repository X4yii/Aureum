package com.aureum.compat.ecosystem;

import net.minecraftforge.fml.common.Loader;

public final class AquaAcrobaticsCompatBridge {
    private static final String MOD_ID = "aquaacrobatics";
    private static volatile boolean initialized = false;
    private static volatile boolean present = false;

    private AquaAcrobaticsCompatBridge() {
    }

    public static void init() {
        if (initialized) {
            return;
        }
        initialized = true;
        boolean detected = false;
        try {
            detected = Loader.isModLoaded(MOD_ID);
        } catch (Throwable ignored) {
            detected = false;
        }
        present = detected;
    }

    public static boolean isPresent() {
        return present;
    }

    static void setPresentForTest(boolean value) {
        initialized = true;
        present = value;
    }
}
