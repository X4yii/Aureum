package com.aureum.compat;

import zone.rong.mixinbooter.service.ModDiscoverer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class IncompatibleModRegistry {
    public record IncompatibleEntry(String modId, String displayName, String reason, String action) {
    }

    private static final List<IncompatibleEntry> KNOWN_INCOMPATIBLE = List.of(
            new IncompatibleEntry("optifine", "OptiFine",
                    "Replaces core RenderGlobal, EntityRenderer, and chunk pipelines.",
                    "Remove OptiFine from your mods folder to use Aureum."),
            new IncompatibleEntry("celeritas", "Celeritas",
                    "Replaces the chunk rendering backend and conflicts with Aureum's MDI renderer.",
                    "Remove Celeritas from your mods folder to use Aureum."),
            new IncompatibleEntry("nothirium", "Nothirium",
                    "Replaces the chunk rendering backend and conflicts with Aureum's MDI renderer.",
                    "Remove Nothirium from your mods folder to use Aureum."),
            new IncompatibleEntry("vintagium", "Vintagium",
                    "Replaces the chunk rendering backend and conflicts with Aureum's MDI renderer.",
                    "Remove Vintagium from your mods folder to use Aureum.")
    );

    private static List<IncompatibleEntry> detectedConflicts = List.of();

    private IncompatibleModRegistry() {
    }

    public static List<IncompatibleEntry> scanAndRecordConflicts() {
        List<IncompatibleEntry> found = new ArrayList<>();
        for (IncompatibleEntry entry : KNOWN_INCOMPATIBLE) {
            if (isModPresent(entry.modId())) {
                found.add(entry);
            }
        }
        detectedConflicts = found.isEmpty() ? List.of() : Collections.unmodifiableList(found);
        return detectedConflicts;
    }

    public static List<IncompatibleEntry> getDetectedConflicts() {
        return detectedConflicts;
    }

    public static boolean hasConflicts() {
        return !detectedConflicts.isEmpty();
    }

    public static String formatConflictSummary(List<IncompatibleEntry> conflicts) {
        StringBuilder sb = new StringBuilder();
        sb.append("Aureum cannot start because incompatible render mods are installed:\n");
        for (IncompatibleEntry c : conflicts) {
            sb.append(" - ").append(c.displayName()).append(" (").append(c.modId()).append("): ")
                    .append(c.reason()).append(" ").append(c.action()).append('\n');
        }
        return sb.toString();
    }

    private static boolean isModPresent(String modId) {
        try {
            if (ModDiscoverer.isModPresent(modId)) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        if ("optifine".equals(modId)) {
            try {
                Class.forName("optifine.OptiFineTweaker", false, IncompatibleModRegistry.class.getClassLoader());
                return true;
            } catch (Throwable ignored) {
            }
        }
        return false;
    }
}
