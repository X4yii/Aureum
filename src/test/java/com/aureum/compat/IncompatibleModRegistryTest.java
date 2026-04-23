package com.aureum.compat;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class IncompatibleModRegistryTest {
    @Test
    void formatConflictSummaryIncludesModNamesReasonsAndActions() {
        List<IncompatibleModRegistry.IncompatibleEntry> sample = List.of(
                new IncompatibleModRegistry.IncompatibleEntry("optifine", "OptiFine", "Hooks conflict.", "Remove OptiFine.")
        );
        String msg = IncompatibleModRegistry.formatConflictSummary(sample);
        assertTrue(msg.contains("OptiFine"));
        assertTrue(msg.contains("optifine"));
        assertTrue(msg.contains("Hooks conflict."));
        assertTrue(msg.contains("Remove OptiFine."));
    }
}
