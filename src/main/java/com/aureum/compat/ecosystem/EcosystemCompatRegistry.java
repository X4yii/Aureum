package com.aureum.compat.ecosystem;

import java.util.StringJoiner;

public final class EcosystemCompatRegistry {
    private EcosystemCompatRegistry() {
    }

    public static void initAll() {
        ExternalSpriteSyncBridge.init();
        DynamicModelCompatBridge.init();
        UniversalTweaksCompatBridge.init();
        AquaAcrobaticsCompatBridge.init();
    }

    public static String compactSummary() {
        StringJoiner joiner = new StringJoiner(", ");
        if (ExternalSpriteSyncBridge.isActive()) {
            joiner.add("SpriteSync:" + ExternalSpriteSyncBridge.statusSummary());
        }
        if (DynamicModelCompatBridge.isVintageFixDynamicResourcesActive()) {
            joiner.add("VintageFix");
        }
        if (UniversalTweaksCompatBridge.isPresent()) {
            joiner.add("UniversalTweaks");
        }
        if (AquaAcrobaticsCompatBridge.isPresent()) {
            joiner.add("AquaAcrobatics");
        }
        String result = joiner.toString();
        return result.isEmpty() ? "None" : result;
    }
}
