package com.aureum.compat;

import zone.rong.mixinbooter.service.ModDiscoverer;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class IncompatibleModRegistry {
    public enum CompatibilityCategory {
        INCOMPATIBLE,
        REPLACED
    }

    public record IncompatibleEntry(
            String modId,
            List<String> aliases,
            String displayName,
            CompatibilityCategory category,
            String replacedFeature,
            String reason,
            String action
    ) {
        public IncompatibleEntry(String modId, String displayName, String reason, String action) {
            this(modId, List.of(), displayName, CompatibilityCategory.INCOMPATIBLE, null, reason, action);
        }

        public boolean isIncompatible() {
            return category == CompatibilityCategory.INCOMPATIBLE;
        }

        public boolean isReplaced() {
            return category == CompatibilityCategory.REPLACED;
        }
    }

    private static final List<IncompatibleEntry> KNOWN_ENTRIES = List.of(
            new IncompatibleEntry(
                    "kirino",
                    List.of("kirinoengine", "kirino_engine"),
                    "Kirino Engine",
                    CompatibilityCategory.INCOMPATIBLE,
                    null,
                    "CleanroomMC's built-in Kirino graphics engine conflicts with Aureum's GL 4.5 MDI renderer.",
                    "Open config/kirino_engine.cfg and set B:enable=false to use Aureum."
            ),
            new IncompatibleEntry(
                    "optifine",
                    List.of(),
                    "OptiFine",
                    CompatibilityCategory.INCOMPATIBLE,
                    null,
                    "Replaces core RenderGlobal, EntityRenderer, and chunk pipelines.",
                    "Remove OptiFine from your mods folder to use Aureum."
            ),
            new IncompatibleEntry(
                    "optinotfine",
                    List.of(),
                    "OptiNotFine",
                    CompatibilityCategory.INCOMPATIBLE,
                    null,
                    "OptiFine compatibility shim that conflicts with Aureum's rendering pipeline.",
                    "Remove OptiNotFine from your mods folder to use Aureum."
            ),
            new IncompatibleEntry(
                    "celeritas",
                    List.of("embeddium", "sodium"),
                    "Celeritas",
                    CompatibilityCategory.INCOMPATIBLE,
                    null,
                    "Replaces the chunk rendering backend and conflicts with Aureum's MDI renderer.",
                    "Remove Celeritas from your mods folder to use Aureum."
            ),
            new IncompatibleEntry(
                    "nothirium",
                    List.of(),
                    "Nothirium",
                    CompatibilityCategory.INCOMPATIBLE,
                    null,
                    "Replaces the chunk rendering backend and conflicts with Aureum's MDI renderer.",
                    "Remove Nothirium from your mods folder to use Aureum."
            ),
            new IncompatibleEntry(
                    "vintagium",
                    List.of(),
                    "Vintagium",
                    CompatibilityCategory.INCOMPATIBLE,
                    null,
                    "Replaces the chunk rendering backend and conflicts with Aureum's MDI renderer.",
                    "Remove Vintagium from your mods folder to use Aureum."
            ),
            new IncompatibleEntry(
                    "shadersmod",
                    List.of("shadersmodcore"),
                    "ShadersMod",
                    CompatibilityCategory.INCOMPATIBLE,
                    null,
                    "Replaces the core OpenGL render pipeline and conflicts with Aureum's GL 4.5 backend.",
                    "Remove ShadersMod from your mods folder to use Aureum."
            ),
            new IncompatibleEntry(
                    "betterfps",
                    List.of(),
                    "BetterFps",
                    CompatibilityCategory.INCOMPATIBLE,
                    null,
                    "Patches core rendering and math classes in ways that conflict with Aureum and CleanroomMC.",
                    "Remove BetterFps from your mods folder to use Aureum."
            ),
            new IncompatibleEntry(
                    "simplezoom",
                    List.of("justzoom", "logical_zoom", "wi_zoom", "wizoom", "okzoomer", "optizoom", "zoommod", "zoom", "camerazoom", "smoothzoom"),
                    "Zoom Mod",
                    CompatibilityCategory.REPLACED,
                    "Aureum Zoom",
                    "Provides camera zoom functionality already built natively into Aureum.",
                    "Remove this mod and bind Aureum's Zoom key in Controls."
            ),
            new IncompatibleEntry(
                    "dynamiclights",
                    List.of(
                            "dynamiclights_onfire",
                            "dynamiclights_theplayer",
                            "dynamiclights_dropitems",
                            "dynamiclights_mobequipment",
                            "dynamiclights_creepers",
                            "dynamiclights_entityclasses",
                            "dynamiclights_flamearrows",
                            "dynamiclights_floodlights",
                            "dynamiclights_otherplayers"
                    ),
                    "Dynamic Lights",
                    CompatibilityCategory.REPLACED,
                    "Aureum GPU Dynamic Lights",
                    "Updates block light on CPU; Aureum provides zero-rebuild GPU volumetric dynamic lighting.",
                    "Remove this mod to avoid redundant CPU lighting overhead."
            ),
            new IncompatibleEntry(
                    "fpsreducer",
                    List.of("dynamicfps", "backgroundfps", "unfocusedcpu"),
                    "FPS Reducer / Dynamic FPS",
                    CompatibilityCategory.REPLACED,
                    "Aureum Dynamic FPS",
                    "Throttles background framerate; Aureum includes native unfocused/minimized FPS limiting.",
                    "Remove this mod and configure Dynamic FPS in Aureum Video Settings."
            ),
            new IncompatibleEntry(
                    "fpsdisplay",
                    List.of("simplefps", "showfps", "fpscounter"),
                    "FPS Display HUD",
                    CompatibilityCategory.REPLACED,
                    "Aureum FPS HUD",
                    "Displays an on-screen FPS counter already integrated into Aureum.",
                    "Remove this mod and enable FPS Display in Aureum Video Settings."
            ),
            new IncompatibleEntry(
                    "entity_model_features",
                    List.of("entity_texture_features", "cem", "customentitymodels", "randomentities"),
                    "CEM / Random Entities",
                    CompatibilityCategory.REPLACED,
                    "Aureum CEM & Random Entities",
                    "Loads OptiFine .jem/.jpm entity models and random entity skins already handled by Aureum.",
                    "Remove this mod to avoid duplicate entity model hooks."
            ),
            new IncompatibleEntry(
                    "nofog",
                    List.of("fogtweaker", "customfog", "betterfog"),
                    "Fog Control Mod",
                    CompatibilityCategory.REPLACED,
                    "Aureum Custom & Atmospheric Fog",
                    "Customizes or disables world fog; Aureum provides native fog control and atmospheric fog.",
                    "Remove this mod and configure Fog settings in Aureum Video Settings."
            ),
            new IncompatibleEntry(
                    "particleculling",
                    List.of("particlereducer"),
                    "Particle Culling Mod",
                    CompatibilityCategory.REPLACED,
                    "Aureum Particle Culling & GPU Particles",
                    "Culls off-screen particles; Aureum already performs frustum culling and GPU instanced particles.",
                    "Remove this mod to avoid redundant particle hooks."
            ),
            new IncompatibleEntry(
                    "smartanimations",
                    List.of("texfix"),
                    "Smart Animations / TexFix",
                    CompatibilityCategory.REPLACED,
                    "Aureum Smart Animations",
                    "Skips unused animated texture uploads; Aureum already includes Smart Animations.",
                    "Remove this mod and enable Smart Animations in Aureum Video Settings."
            ),
            new IncompatibleEntry(
                    "bettergrass",
                    List.of("bettergrasses"),
                    "Better Grass Mod",
                    CompatibilityCategory.REPLACED,
                    "Aureum Better Grass",
                    "Blends side grass textures with adjacent blocks; Aureum includes native Better Grass.",
                    "Remove this mod and enable Better Grass in Aureum Video Settings."
            )
    );

    private static volatile List<IncompatibleEntry> detectedIncompatible = List.of();
    private static volatile List<IncompatibleEntry> detectedReplaced = List.of();
    private static volatile boolean scanned = false;

    private IncompatibleModRegistry() {
    }

    public static List<IncompatibleEntry> scanAndRecordConflicts() {
        return scanAndRecordConflicts(Path.of("config"), true);
    }

    public static List<IncompatibleEntry> scanAndRecordConflicts(Path configDir) {
        return scanAndRecordConflicts(configDir, false);
    }

    public static List<IncompatibleEntry> scanAndRecordConflicts(Path configDir, boolean earlyMixinPhase) {
        List<IncompatibleEntry> incompatible = new ArrayList<>();
        List<IncompatibleEntry> replaced = new ArrayList<>();
        for (IncompatibleEntry entry : KNOWN_ENTRIES) {
            String matchedId = detectEntry(entry, configDir, earlyMixinPhase);
            if (matchedId != null) {
                IncompatibleEntry resolved = matchedId.equals(entry.modId())
                        ? entry
                        : new IncompatibleEntry(
                                matchedId,
                                entry.aliases(),
                                entry.displayName(),
                                entry.category(),
                                entry.replacedFeature(),
                                entry.reason(),
                                entry.action()
                        );
                if (entry.isIncompatible()) {
                    incompatible.add(resolved);
                } else {
                    replaced.add(resolved);
                }
            }
        }
        detectedIncompatible = incompatible.isEmpty() ? List.of() : Collections.unmodifiableList(incompatible);
        detectedReplaced = replaced.isEmpty() ? List.of() : Collections.unmodifiableList(replaced);
        scanned = true;
        return detectedIncompatible;
    }

    public static List<IncompatibleEntry> getKnownEntries() {
        return KNOWN_ENTRIES;
    }

    public static List<IncompatibleEntry> getDetectedConflicts() {
        return detectedIncompatible;
    }

    public static List<IncompatibleEntry> getDetectedIncompatible() {
        return detectedIncompatible;
    }

    public static List<IncompatibleEntry> getDetectedReplaced() {
        return detectedReplaced;
    }

    public static boolean hasScanned() {
        return scanned;
    }

    public static boolean hasConflicts() {
        return !detectedIncompatible.isEmpty();
    }

    public static boolean hasReplacedMods() {
        return !detectedReplaced.isEmpty();
    }

    public static String formatConflictSummary(List<IncompatibleEntry> conflicts) {
        StringBuilder sb = new StringBuilder();
        sb.append("Aureum cannot start because incompatible render mods are active:\n");
        if (conflicts != null) {
            for (IncompatibleEntry c : conflicts) {
                sb.append(" - ").append(c.displayName()).append(" (").append(c.modId()).append("): ")
                        .append(c.reason()).append(" ").append(c.action()).append('\n');
            }
        }
        return sb.toString();
    }

    public static boolean parseKirinoConfigEnabled(String content) {
        if (content == null || content.isBlank()) {
            return false;
        }
        String[] lines = content.split("\\R");
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0 || eq >= line.length() - 1) {
                continue;
            }
            String key = line.substring(0, eq).trim();
            if ("B:enable".equalsIgnoreCase(key) || "enable".equalsIgnoreCase(key)) {
                String val = line.substring(eq + 1).trim().toLowerCase(Locale.ROOT);
                return "true".equals(val);
            }
        }
        return false;
    }

    private static String detectEntry(IncompatibleEntry entry, Path configDir, boolean earlyMixinPhase) {
        if ("kirino".equals(entry.modId())) {
            return isKirinoActive(configDir, earlyMixinPhase) ? "kirino" : null;
        }
        if ("optifine".equals(entry.modId())) {
            if (isModIdPresent("optifine", earlyMixinPhase)
                    || isClassResourcePresent("optifine.OptiFineTweaker")
                    || isClassResourcePresent("optifine.OptiFineForgeTweaker")) {
                return "optifine";
            }
            return null;
        }
        if ("betterfps".equals(entry.modId())) {
            if (isModIdPresent("betterfps", earlyMixinPhase)
                    || isClassResourcePresent("guichaguri.betterfps.tweaker.BetterFpsTweaker")) {
                return "betterfps";
            }
            return null;
        }
        if (isModIdPresent(entry.modId(), earlyMixinPhase)) {
            return entry.modId();
        }
        for (String alias : entry.aliases()) {
            if (isModIdPresent(alias, earlyMixinPhase)) {
                return alias;
            }
        }
        return null;
    }

    private static boolean isKirinoActive(Path configDir, boolean earlyMixinPhase) {
        boolean kirinoPresent = isModIdPresent("kirino", earlyMixinPhase)
                || isModIdPresent("kirinoengine", earlyMixinPhase)
                || isModIdPresent("kirino_engine", earlyMixinPhase)
                || isClassResourcePresent("com.cleanroommc.kirino.config.KirinoConfig")
                || isClassResourcePresent("com.cleanroommc.kirino.engine.KirinoEngine");
        if (!kirinoPresent) {
            return false;
        }
        Boolean configFileState = readKirinoConfigFile(configDir);
        if (configFileState != null) {
            return configFileState;
        }
        if (earlyMixinPhase) {
            return Boolean.getBoolean("crl.dev.kirino");
        }
        try {
            Class<?> cfgClass = Class.forName("com.cleanroommc.kirino.config.KirinoConfig", true,
                    IncompatibleModRegistry.class.getClassLoader());
            Method isEnabled = cfgClass.getMethod("isEnabled");
            Object result = isEnabled.invoke(null);
            if (result instanceof Boolean b) {
                return b;
            }
        } catch (Throwable ignored) {
        }
        try {
            Class<?> cfgClass = Class.forName("com.cleanroommc.kirino.config.KirinoConfig", true,
                    IncompatibleModRegistry.class.getClassLoader());
            Field needsRestartField = cfgClass.getField("NEEDS_RESTART");
            Object needsRestart = needsRestartField.get(null);
            if (needsRestart != null) {
                Field enableField = needsRestart.getClass().getField("enable");
                Object val = enableField.get(needsRestart);
                if (val instanceof Boolean b) {
                    return b;
                }
            }
        } catch (Throwable ignored) {
        }
        return Boolean.getBoolean("crl.dev.kirino");
    }

    private static Boolean readKirinoConfigFile(Path configDir) {
        if (configDir == null) {
            return null;
        }
        Path cfgPath = configDir.resolve("kirino_engine.cfg");
        if (!Files.isRegularFile(cfgPath)) {
            return null;
        }
        try {
            String text = Files.readString(cfgPath, StandardCharsets.UTF_8);
            return parseKirinoConfigEnabled(text);
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    private static boolean isModIdPresent(String modId, boolean earlyMixinPhase) {
        try {
            if (ModDiscoverer.isModPresent(modId)) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        if (!earlyMixinPhase) {
            try {
                Class<?> loaderClass = Class.forName("net.minecraftforge.fml.common.Loader", false,
                        IncompatibleModRegistry.class.getClassLoader());
                Method isModLoaded = loaderClass.getMethod("isModLoaded", String.class);
                Object result = isModLoaded.invoke(null, modId);
                if (result instanceof Boolean b && b) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    private static boolean isClassResourcePresent(String className) {
        ClassLoader cl = IncompatibleModRegistry.class.getClassLoader();
        if (cl == null) {
            return false;
        }
        return cl.getResource(className.replace('.', '/') + ".class") != null;
    }
}
