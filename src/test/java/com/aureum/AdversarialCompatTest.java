package com.aureum;

import com.aureum.compat.IncompatibleModRegistry;
import com.aureum.compat.IncompatibleModRegistry.CompatibilityCategory;
import com.aureum.compat.IncompatibleModRegistry.IncompatibleEntry;
import com.aureum.gui.CompatibilityScreen;
import com.aureum.mixin.MixinConfigPlugin;
import net.minecraft.launchwrapper.Launch;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

public class AdversarialCompatTest {

    @Test
    void parseKirinoConfigBasicTrueAndFalse() {
        assertTrue(IncompatibleModRegistry.parseKirinoConfigEnabled("B:enable=true"));
        assertFalse(IncompatibleModRegistry.parseKirinoConfigEnabled("B:enable=false"));
        assertTrue(IncompatibleModRegistry.parseKirinoConfigEnabled("enable=true"));
        assertFalse(IncompatibleModRegistry.parseKirinoConfigEnabled("enable=false"));
    }

    @Test
    void parseKirinoConfigCommentedLinesIgnored() {
        assertFalse(IncompatibleModRegistry.parseKirinoConfigEnabled("# B:enable=true"));
        assertFalse(IncompatibleModRegistry.parseKirinoConfigEnabled("   #B:enable=true\n# enable=true"));
        assertTrue(IncompatibleModRegistry.parseKirinoConfigEnabled("# B:enable=false\nB:enable=true"));
        assertFalse(IncompatibleModRegistry.parseKirinoConfigEnabled("# B:enable=true\nB:enable=false"));
    }

    @Test
    void parseKirinoConfigWhitespaceCrlfAndCase() {
        assertTrue(IncompatibleModRegistry.parseKirinoConfigEnabled("  \t B:ENABLE = TRUE \t \r\n"));
        assertTrue(IncompatibleModRegistry.parseKirinoConfigEnabled("\r\n  b:EnAbLe=TrUe\r\n"));
        assertFalse(IncompatibleModRegistry.parseKirinoConfigEnabled("\r\n  B:ENABLE = FALSE \r\n"));
        assertTrue(IncompatibleModRegistry.parseKirinoConfigEnabled("foo=bar\r\n\tENABLE = true\r\nbaz=qux"));
    }

    @Test
    void parseKirinoConfigDoesNotMatchPrefixKeys() {
        assertFalse(IncompatibleModRegistry.parseKirinoConfigEnabled("B:enableRenderDelegate=true"));
        assertFalse(IncompatibleModRegistry.parseKirinoConfigEnabled("B:enabled=true"));
        assertFalse(IncompatibleModRegistry.parseKirinoConfigEnabled("B:enableKirino=true"));
        assertFalse(IncompatibleModRegistry.parseKirinoConfigEnabled("enableRenderDelegate=true"));
        assertFalse(IncompatibleModRegistry.parseKirinoConfigEnabled("B:enableRenderDelegate=true\nB:enable=false"));
        assertTrue(IncompatibleModRegistry.parseKirinoConfigEnabled("B:enableRenderDelegate=false\nB:enable=true"));
    }

    @Test
    void parseKirinoConfigMalformedAndEmptyInputs() {
        assertFalse(IncompatibleModRegistry.parseKirinoConfigEnabled(null));
        assertFalse(IncompatibleModRegistry.parseKirinoConfigEnabled(""));
        assertFalse(IncompatibleModRegistry.parseKirinoConfigEnabled("   \t\r\n  "));
        assertFalse(IncompatibleModRegistry.parseKirinoConfigEnabled("="));
        assertFalse(IncompatibleModRegistry.parseKirinoConfigEnabled("=true"));
        assertFalse(IncompatibleModRegistry.parseKirinoConfigEnabled("B:enable="));
        assertFalse(IncompatibleModRegistry.parseKirinoConfigEnabled("B:enable=   "));
        assertFalse(IncompatibleModRegistry.parseKirinoConfigEnabled("B:enable=yes"));
        assertFalse(IncompatibleModRegistry.parseKirinoConfigEnabled("B:enable=1"));
        assertFalse(IncompatibleModRegistry.parseKirinoConfigEnabled("B:enable=true=false"));
        assertFalse(IncompatibleModRegistry.parseKirinoConfigEnabled("B:enable"));
    }

    @Test
    void parseKirinoConfigRealForgeFormat() {
        String enabledCfg = "# Configuration file\r\n"
                + "\r\n"
                + "general {\r\n"
                + "    \"needs restart\" {\r\n"
                + "        # Enable Kirino Engine\r\n"
                + "        B:enable=true\r\n"
                + "        B:enableRenderDelegate=true\r\n"
                + "    }\r\n"
                + "}\r\n";
        assertTrue(IncompatibleModRegistry.parseKirinoConfigEnabled(enabledCfg));

        String disabledCfg = "# Configuration file\n"
                + "\n"
                + "general {\n"
                + "    \"needs restart\" {\n"
                + "        # B:enable=true\n"
                + "        B:enableRenderDelegate=true\n"
                + "        B:enable=false\n"
                + "    }\n"
                + "}\n";
        assertFalse(IncompatibleModRegistry.parseKirinoConfigEnabled(disabledCfg));
    }

    @Test
    void scanAndRecordConflictsEarlyAndLatePhases(@TempDir Path tempDir) throws Exception {
        Path cfg = tempDir.resolve("kirino_engine.cfg");
        String prevKirinoProp = System.getProperty("crl.dev.kirino");

        try {
            for (boolean earlyMixinPhase : new boolean[]{true, false}) {
                System.clearProperty("crl.dev.kirino");

                Files.writeString(cfg, "general {\n    \"needs restart\" {\n        B:enable=true\n    }\n}\n", StandardCharsets.UTF_8);
                List<IncompatibleEntry> enabledResult = IncompatibleModRegistry.scanAndRecordConflicts(tempDir, earlyMixinPhase);
                assertNotNull(enabledResult);
                assertTrue(IncompatibleModRegistry.hasScanned());
                assertTrue(enabledResult.stream().anyMatch(e -> "kirino".equals(e.modId())));
                assertEquals(enabledResult, IncompatibleModRegistry.getDetectedConflicts());
                assertEquals(enabledResult, IncompatibleModRegistry.getDetectedIncompatible());
                assertTrue(IncompatibleModRegistry.hasConflicts());
                assertThrows(UnsupportedOperationException.class, () -> enabledResult.add(
                        new IncompatibleEntry("x", "X", "r", "a")));

                Files.writeString(cfg, "general {\n    \"needs restart\" {\n        B:enable=false\n    }\n}\n", StandardCharsets.UTF_8);
                List<IncompatibleEntry> disabledResult = IncompatibleModRegistry.scanAndRecordConflicts(tempDir, earlyMixinPhase);
                assertNotNull(disabledResult);
                assertTrue(disabledResult.stream().noneMatch(e -> "kirino".equals(e.modId())));

                Files.delete(cfg);
                List<IncompatibleEntry> missingCfgUnset = IncompatibleModRegistry.scanAndRecordConflicts(tempDir, earlyMixinPhase);
                assertNotNull(missingCfgUnset);
                if (earlyMixinPhase) {
                    assertTrue(missingCfgUnset.stream().noneMatch(e -> "kirino".equals(e.modId())));
                }

                System.setProperty("crl.dev.kirino", "false");
                List<IncompatibleEntry> missingCfgFalse = IncompatibleModRegistry.scanAndRecordConflicts(tempDir, earlyMixinPhase);
                assertNotNull(missingCfgFalse);
                if (earlyMixinPhase) {
                    assertTrue(missingCfgFalse.stream().noneMatch(e -> "kirino".equals(e.modId())));
                }

                System.setProperty("crl.dev.kirino", "true");
                List<IncompatibleEntry> missingCfgTrue = IncompatibleModRegistry.scanAndRecordConflicts(tempDir, earlyMixinPhase);
                assertNotNull(missingCfgTrue);
                if (earlyMixinPhase) {
                    assertTrue(missingCfgTrue.stream().anyMatch(e -> "kirino".equals(e.modId())));
                }

                Path nonExistentDir = tempDir.resolve("does_not_exist_" + earlyMixinPhase);
                List<IncompatibleEntry> missingDirResult = IncompatibleModRegistry.scanAndRecordConflicts(nonExistentDir, earlyMixinPhase);
                assertNotNull(missingDirResult);
                if (earlyMixinPhase) {
                    assertTrue(missingDirResult.stream().anyMatch(e -> "kirino".equals(e.modId())));
                }

                List<IncompatibleEntry> nullPathResult = IncompatibleModRegistry.scanAndRecordConflicts(null, earlyMixinPhase);
                assertNotNull(nullPathResult);
                if (earlyMixinPhase) {
                    assertTrue(nullPathResult.stream().anyMatch(e -> "kirino".equals(e.modId())));
                }

                System.clearProperty("crl.dev.kirino");
                if (earlyMixinPhase) {
                    assertTrue(IncompatibleModRegistry.scanAndRecordConflicts(nonExistentDir, true)
                            .stream().noneMatch(e -> "kirino".equals(e.modId())));
                    assertTrue(IncompatibleModRegistry.scanAndRecordConflicts(null, true)
                            .stream().noneMatch(e -> "kirino".equals(e.modId())));
                }
                assertNotNull(IncompatibleModRegistry.getDetectedReplaced());
                assertEquals(!IncompatibleModRegistry.getDetectedReplaced().isEmpty(), IncompatibleModRegistry.hasReplacedMods());
            }

            assertNotNull(IncompatibleModRegistry.scanAndRecordConflicts(tempDir));
            assertNotNull(IncompatibleModRegistry.scanAndRecordConflicts());
        } finally {
            if (prevKirinoProp == null) {
                System.clearProperty("crl.dev.kirino");
            } else {
                System.setProperty("crl.dev.kirino", prevKirinoProp);
            }
        }
    }

    @Test
    void mixinConfigPluginLifecycleAndConflictGating(@TempDir Path tempHome) throws Exception {
        File prevHome = Launch.minecraftHome;
        String prevKirinoProp = System.getProperty("crl.dev.kirino");
        Path configDir = tempHome.resolve("config");
        Files.createDirectories(configDir);
        Path kirinoCfg = configDir.resolve("kirino_engine.cfg");

        try {
            Launch.minecraftHome = tempHome.toFile();
            System.clearProperty("crl.dev.kirino");

            MixinConfigPlugin plugin = new MixinConfigPlugin();
            assertNull(plugin.getRefMapperConfig());
            assertNull(plugin.getMixins());
            assertDoesNotThrow(() -> plugin.acceptTargets(null, null));
            assertDoesNotThrow(() -> plugin.acceptTargets(Set.of("a"), Set.of("b")));
            assertDoesNotThrow(() -> plugin.preApply("target", null, "mixin", null));
            assertDoesNotThrow(() -> plugin.postApply("target", null, "mixin", null));

            Files.writeString(kirinoCfg, "B:enable=true\n", StandardCharsets.UTF_8);
            plugin.onLoad("com.aureum.mixin");
            assertFalse(MixinConfigPlugin.areMixinsEnabled());
            assertFalse(plugin.shouldApplyMixin("net.minecraft.client.Minecraft", "com.aureum.mixin.client.MixinMinecraft"));

            Files.writeString(kirinoCfg, "B:enable=false\n", StandardCharsets.UTF_8);
            plugin.onLoad("com.aureum.mixin");
            assertTrue(MixinConfigPlugin.areMixinsEnabled());
            assertTrue(plugin.shouldApplyMixin("net.minecraft.client.Minecraft", "com.aureum.mixin.client.MixinMinecraft"));

            Files.delete(kirinoCfg);
            System.setProperty("crl.dev.kirino", "true");
            plugin.onLoad(null);
            assertFalse(MixinConfigPlugin.areMixinsEnabled());
            assertFalse(plugin.shouldApplyMixin("net.minecraft.client.Minecraft", "com.aureum.mixin.client.MixinMinecraft"));

            System.clearProperty("crl.dev.kirino");
            plugin.onLoad("com.aureum.mixin");
            assertTrue(MixinConfigPlugin.areMixinsEnabled());
            assertTrue(plugin.shouldApplyMixin("net.minecraft.client.Minecraft", "com.aureum.mixin.client.MixinMinecraft"));
        } finally {
            Launch.minecraftHome = prevHome;
            if (prevKirinoProp == null) {
                System.clearProperty("crl.dev.kirino");
            } else {
                System.setProperty("crl.dev.kirino", prevKirinoProp);
            }
        }
    }

    @Test
    void knownEntriesIntegrityGlobalUniquenessAndAllExpandedEntries() {
        List<IncompatibleEntry> entries = IncompatibleModRegistry.getKnownEntries();
        assertNotNull(entries);
        assertFalse(entries.isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> entries.add(
                new IncompatibleEntry("dummy", "Dummy", "r", "a")));

        Set<String> globalIdentifiers = new HashSet<>();
        Map<String, IncompatibleEntry> byModId = new HashMap<>();
        Set<String> incompatibleIds = new HashSet<>();
        Set<String> replacedIds = new HashSet<>();

        for (IncompatibleEntry entry : entries) {
            assertNotNull(entry);
            assertNotNull(entry.modId());
            assertFalse(entry.modId().isBlank());
            assertEquals(entry.modId().trim(), entry.modId());
            String lowerModId = entry.modId().toLowerCase(Locale.ROOT);
            assertEquals(lowerModId, entry.modId(), "Non-lowercase modId: " + entry.modId());
            assertTrue(globalIdentifiers.add(lowerModId), "Duplicate identifier across modIds/aliases: " + lowerModId);
            byModId.put(lowerModId, entry);

            assertNotNull(entry.aliases());
            for (String alias : entry.aliases()) {
                assertNotNull(alias);
                assertFalse(alias.isBlank());
                assertEquals(alias.trim(), alias);
                String lowerAlias = alias.toLowerCase(Locale.ROOT);
                assertEquals(lowerAlias, alias, "Non-lowercase alias: " + alias);
                assertTrue(globalIdentifiers.add(lowerAlias), "Duplicate identifier across modIds/aliases: " + lowerAlias);
            }

            assertNotNull(entry.displayName());
            assertFalse(entry.displayName().isBlank());
            assertNotNull(entry.reason());
            assertFalse(entry.reason().isBlank());
            assertNotNull(entry.action());
            assertFalse(entry.action().isBlank());
            assertNotNull(entry.category());

            if (entry.category() == CompatibilityCategory.INCOMPATIBLE) {
                assertTrue(entry.isIncompatible());
                assertFalse(entry.isReplaced());
                incompatibleIds.add(entry.modId());
            } else if (entry.category() == CompatibilityCategory.REPLACED) {
                assertTrue(entry.isReplaced());
                assertFalse(entry.isIncompatible());
                assertNotNull(entry.replacedFeature());
                assertFalse(entry.replacedFeature().isBlank());
                replacedIds.add(entry.modId());
            }
        }

        for (String expectedIncompat : List.of(
                "kirino", "optifine", "optinotfine", "celeritas",
                "nothirium", "vintagium", "shadersmod", "betterfps")) {
            assertTrue(incompatibleIds.contains(expectedIncompat), "Missing INCOMPATIBLE entry: " + expectedIncompat);
        }

        for (String expectedReplaced : List.of(
                "simplezoom", "dynamiclights", "fpsreducer", "fpsdisplay",
                "entity_model_features", "nofog", "particleculling",
                "smartanimations", "bettergrass")) {
            assertTrue(replacedIds.contains(expectedReplaced), "Missing REPLACED entry: " + expectedReplaced);
        }

        assertTrue(byModId.get("celeritas").aliases().containsAll(List.of("embeddium", "sodium")));
        assertTrue(byModId.get("shadersmod").aliases().contains("shadersmodcore"));
        assertTrue(byModId.get("simplezoom").aliases().containsAll(List.of("zoom", "camerazoom", "smoothzoom")));
        assertTrue(byModId.get("fpsreducer").aliases().containsAll(List.of("dynamicfps", "backgroundfps", "unfocusedcpu")));
        assertTrue(byModId.get("fpsdisplay").aliases().containsAll(List.of("simplefps", "showfps", "fpscounter")));
        assertTrue(byModId.get("entity_model_features").aliases().containsAll(List.of("cem", "customentitymodels", "randomentities")));
        assertTrue(byModId.get("nofog").aliases().containsAll(List.of("fogtweaker", "customfog", "betterfog")));
        assertTrue(byModId.get("particleculling").aliases().contains("particlereducer"));
        assertTrue(byModId.get("smartanimations").aliases().contains("texfix"));
        assertTrue(byModId.get("bettergrass").aliases().contains("bettergrasses"));

        IncompatibleEntry convenience = new IncompatibleEntry("testmod", "Test Mod", "Conflicts", "Remove");
        assertTrue(convenience.isIncompatible());
        assertFalse(convenience.isReplaced());
        assertTrue(convenience.aliases().isEmpty());
        assertNull(convenience.replacedFeature());
    }

    @Test
    void formatConflictSummaryHandlesNullEmptyAndPopulatedLists() {
        String nullSummary = IncompatibleModRegistry.formatConflictSummary(null);
        assertNotNull(nullSummary);
        assertTrue(nullSummary.contains("Aureum cannot start"));
        assertFalse(nullSummary.contains(" - "));

        String emptySummary = IncompatibleModRegistry.formatConflictSummary(List.of());
        assertNotNull(emptySummary);
        assertTrue(emptySummary.contains("Aureum cannot start"));
        assertFalse(emptySummary.contains(" - "));

        IncompatibleEntry e1 = new IncompatibleEntry("kirino", "Kirino Engine", "Conflicts with MDI.", "Set B:enable=false.");
        IncompatibleEntry e2 = new IncompatibleEntry("optifine", "OptiFine", "Replaces RenderGlobal.", "Remove OptiFine.");
        String populated = IncompatibleModRegistry.formatConflictSummary(List.of(e1, e2));
        assertTrue(populated.contains("Kirino Engine (kirino)"));
        assertTrue(populated.contains("Conflicts with MDI."));
        assertTrue(populated.contains("Set B:enable=false."));
        assertTrue(populated.contains("OptiFine (optifine)"));
        assertTrue(populated.contains("Replaces RenderGlobal."));
        assertTrue(populated.contains("Remove OptiFine."));
    }

    @Test
    void compatibilityScreenConstructorSanitizationImmutabilityAndResizeBeforeInit() throws Exception {
        IncompatibleEntry incompat = new IncompatibleEntry("kirino", "Kirino Engine", "Conflicts", "Disable");
        IncompatibleEntry replaced = new IncompatibleEntry(
                "nofog",
                List.of("customfog"),
                "Fog Control Mod",
                CompatibilityCategory.REPLACED,
                "Aureum Custom & Atmospheric Fog",
                "Customizes fog.",
                "Remove this mod."
        );

        CompatibilityScreen bothNull;
        try {
            bothNull = new CompatibilityScreen(null, null, null);
        } catch (LinkageError e) {
            Assumptions.assumeTrue(false, "Headless CompatibilityScreen init unavailable: " + e);
            return;
        }

        assertFalse(bothNull.isBlocking());
        assertTrue(bothNull.getIncompatible().isEmpty());
        assertTrue(bothNull.getReplaced().isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> bothNull.getIncompatible().add(incompat));
        assertThrows(UnsupportedOperationException.class, () -> bothNull.getReplaced().add(replaced));

        CompatibilityScreen allNullElements = new CompatibilityScreen(
                null,
                Arrays.asList(null, null),
                Arrays.asList((IncompatibleEntry) null)
        );
        assertFalse(allNullElements.isBlocking());
        assertTrue(allNullElements.getIncompatible().isEmpty());
        assertTrue(allNullElements.getReplaced().isEmpty());

        CompatibilityScreen emptyLists = new CompatibilityScreen(null, List.of(), List.of());
        assertFalse(emptyLists.isBlocking());
        assertTrue(emptyLists.getIncompatible().isEmpty());
        assertTrue(emptyLists.getReplaced().isEmpty());

        CompatibilityScreen incompatOnly = new CompatibilityScreen(
                null,
                Arrays.asList(null, incompat, null),
                List.of()
        );
        assertTrue(incompatOnly.isBlocking());
        assertEquals(List.of(incompat), incompatOnly.getIncompatible());
        assertTrue(incompatOnly.getReplaced().isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> incompatOnly.getIncompatible().add(incompat));

        CompatibilityScreen replacedOnly = new CompatibilityScreen(
                null,
                List.of(),
                Arrays.asList(null, replaced, null)
        );
        assertFalse(replacedOnly.isBlocking());
        assertTrue(replacedOnly.getIncompatible().isEmpty());
        assertEquals(List.of(replaced), replacedOnly.getReplaced());
        assertThrows(UnsupportedOperationException.class, () -> replacedOnly.getReplaced().add(replaced));

        CompatibilityScreen combined = new CompatibilityScreen(
                null,
                List.of(incompat),
                List.of(replaced)
        );
        assertTrue(combined.isBlocking());
        assertEquals(List.of(incompat), combined.getIncompatible());
        assertEquals(List.of(replaced), combined.getReplaced());

        Method onResize = CompatibilityScreen.class.getDeclaredMethod("onScreenResize", int.class, int.class);
        onResize.setAccessible(true);
        assertDoesNotThrow(() -> onResize.invoke(combined, 800, 600));
        assertDoesNotThrow(() -> onResize.invoke(combined, 0, 0));
        assertDoesNotThrow(() -> onResize.invoke(combined, -100, -100));

        assertEquals("fallback-val", CompatibilityScreen.tr("aureum.nonexistent.key.xyz", "fallback-val"));
    }

    @Test
    void compatibilityScreenWrapTextAdversarialInputs() {
        assertTrue(CompatibilityScreen.wrapText(null, 200, null).isEmpty());
        assertTrue(CompatibilityScreen.wrapText("", 200, null).isEmpty());
        assertTrue(CompatibilityScreen.wrapText("   \t\r\n  ", 200, null).isEmpty());

        for (int narrowWidth : new int[]{Integer.MIN_VALUE, -500, -1, 0, 1, 10, 40}) {
            List<String> lines = CompatibilityScreen.wrapText("Alpha beta gamma delta epsilon", narrowWidth, null);
            assertFalse(lines.isEmpty());
            for (String line : lines) {
                assertFalse(line.isBlank());
                assertTrue(line.length() <= 8, "Expected line length <= 8 for width " + narrowWidth + ", got: " + line);
            }
            assertThrows(UnsupportedOperationException.class, () -> lines.add("x"));
        }

        String giganticWord = "A".repeat(500);
        List<String> brokenWord = CompatibilityScreen.wrapText(giganticWord, 1, null);
        assertEquals(63, brokenWord.size());
        StringBuilder rejoined = new StringBuilder();
        for (String chunk : brokenWord) {
            assertTrue(chunk.length() >= 1 && chunk.length() <= 8);
            rejoined.append(chunk);
        }
        assertEquals(giganticWord, rejoined.toString());

        String multiParagraph = "First line one\r\n\r\n   Second   paragraph   here\nThird\rFourth";
        List<String> wrappedParagraphs = CompatibilityScreen.wrapText(multiParagraph, 300, null);
        assertEquals(4, wrappedParagraphs.size());
        assertEquals("First line one", wrappedParagraphs.get(0));
        assertEquals("Second paragraph here", wrappedParagraphs.get(1));
        assertEquals("Third", wrappedParagraphs.get(2));
        assertEquals("Fourth", wrappedParagraphs.get(3));

        List<String> maxWidthLines = CompatibilityScreen.wrapText("Single line with huge width", Integer.MAX_VALUE, null);
        assertEquals(List.of("Single line with huge width"), maxWidthLines);
    }

    @Test
    void compatibilityScreenWindowSizeClamping() {
        int[] widths = {-500, -1, 0, 1, 100, 280, 304, 400, 564, 1920, 10000, Integer.MAX_VALUE};
        int prevW = 0;
        for (int sw : widths) {
            int w = CompatibilityScreen.computeWindowWidth(sw);
            assertTrue(w >= 280 && w <= 540, "Width out of bounds for " + sw + ": " + w);
            assertTrue(w >= prevW, "Width decreased for " + sw + ": " + w + " < " + prevW);
            prevW = w;
        }
        assertEquals(280, CompatibilityScreen.computeWindowWidth(0));
        assertEquals(280, CompatibilityScreen.computeWindowWidth(-100));
        assertEquals(376, CompatibilityScreen.computeWindowWidth(400));
        assertEquals(540, CompatibilityScreen.computeWindowWidth(1920));
        assertEquals(540, CompatibilityScreen.computeWindowWidth(Integer.MAX_VALUE));

        int[] heights = {-500, -1, 0, 1, 100, 190, 214, 300, 364, 1080, 10000, Integer.MAX_VALUE};
        int prevH = 0;
        for (int sh : heights) {
            int h = CompatibilityScreen.computeWindowHeight(sh);
            assertTrue(h >= 190 && h <= 340, "Height out of bounds for " + sh + ": " + h);
            assertTrue(h >= prevH, "Height decreased for " + sh + ": " + h + " < " + prevH);
            prevH = h;
        }
        assertEquals(190, CompatibilityScreen.computeWindowHeight(0));
        assertEquals(190, CompatibilityScreen.computeWindowHeight(-100));
        assertEquals(276, CompatibilityScreen.computeWindowHeight(300));
        assertEquals(340, CompatibilityScreen.computeWindowHeight(1080));
        assertEquals(340, CompatibilityScreen.computeWindowHeight(Integer.MAX_VALUE));
    }
}
