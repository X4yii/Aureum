package com.aureum.compat.ecosystem;

import com.aureum.AureumMod;

import java.lang.reflect.Field;

public final class UniversalTweaksCompatBridge {
    private static final String BUGFIXES_CLASS = "mod.acgaming.universaltweaks.config.UTConfigBugfixes";
    private static final String TWEAKS_CLASS = "mod.acgaming.universaltweaks.config.UTConfigTweaks";

    private static volatile boolean initialized;
    private static volatile boolean present;
    private static volatile Object bugfixesMisc;
    private static volatile Field accurateSmoothLightingField;
    private static volatile Field particleDepthMaskField;
    private static volatile Object tweaksPerformance;
    private static volatile Field disableRainParticlesField;
    private static volatile Object tweaksVoidFog;
    private static volatile Field voidFogToggleField;

    private UniversalTweaksCompatBridge() {
    }

    public static void init() {
        if (!initialized) {
            initialize();
        }
    }

    public static boolean isPresent() {
        if (!initialized) {
            initialize();
        }
        return present;
    }

    public static boolean isAccurateSmoothLightingEnabled() {
        return readBoolean(bugfixesMisc, accurateSmoothLightingField);
    }

    public static boolean isRainParticlesDisabled() {
        return readBoolean(tweaksPerformance, disableRainParticlesField);
    }

    public static boolean isParticleDepthMaskFixEnabled() {
        return readBoolean(bugfixesMisc, particleDepthMaskField);
    }

    public static boolean isVoidFogEnabled() {
        return readBoolean(tweaksVoidFog, voidFogToggleField);
    }

    public static String statusSummary() {
        if (!isPresent()) {
            return "Not Loaded";
        }
        int activeHooks = 0;
        if (isAccurateSmoothLightingEnabled()) {
            activeHooks++;
        }
        if (isRainParticlesDisabled()) {
            activeHooks++;
        }
        if (isParticleDepthMaskFixEnabled()) {
            activeHooks++;
        }
        if (isVoidFogEnabled()) {
            activeHooks++;
        }
        return "Active (" + activeHooks + " hooks)";
    }

    private static boolean readBoolean(Object target, Field field) {
        if (!isPresent() || target == null || field == null) {
            return false;
        }
        try {
            return field.getBoolean(target);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static synchronized void initialize() {
        if (initialized) {
            return;
        }
        ClassLoader cl = UniversalTweaksCompatBridge.class.getClassLoader();
        boolean detected = false;
        try {
            Class<?> bugfixesCls = Class.forName(BUGFIXES_CLASS, false, cl);
            detected = true;
            Object misc = readStaticField(bugfixesCls, "MISC");
            if (misc != null) {
                bugfixesMisc = misc;
                accurateSmoothLightingField = findField(misc.getClass(), "utAccurateSmoothLighting");
                particleDepthMaskField = findField(misc.getClass(), "utParticleDepthMaskToggle");
            }
        } catch (Throwable ignored) {
        }
        try {
            Class<?> tweaksCls = Class.forName(TWEAKS_CLASS, false, cl);
            detected = true;
            Object perf = readStaticField(tweaksCls, "PERFORMANCE");
            if (perf != null) {
                tweaksPerformance = perf;
                disableRainParticlesField = findField(perf.getClass(), "utDisableRainParticles");
            }
            Object world = readStaticField(tweaksCls, "WORLD");
            if (world != null) {
                Field vfField = findField(world.getClass(), "VOID_FOG");
                if (vfField != null) {
                    Object vf = vfField.get(world);
                    if (vf != null) {
                        tweaksVoidFog = vf;
                        voidFogToggleField = findField(vf.getClass(), "utVoidFogToggle");
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        present = detected;
        initialized = true;
        if (detected) {
            AureumMod.LOGGER.info("UniversalTweaks integration detected ({}).", statusSummary());
        }
    }

    private static Object readStaticField(Class<?> cls, String name) {
        try {
            Field f = cls.getField(name);
            return f.get(null);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Field findField(Class<?> cls, String name) {
        try {
            Field f = cls.getField(name);
            f.setAccessible(true);
            return f;
        } catch (Throwable ignored) {
            return null;
        }
    }

    static void resetForTesting() {
        initialized = false;
        present = false;
        bugfixesMisc = null;
        accurateSmoothLightingField = null;
        particleDepthMaskField = null;
        tweaksPerformance = null;
        disableRainParticlesField = null;
        tweaksVoidFog = null;
        voidFogToggleField = null;
    }
}
