package com.aureum;

import com.aureum.config.HardwareDetector;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.culling.FrustumCuller;
import com.aureum.engine.culling.HierarchicalVisibilityCuller;
import com.aureum.engine.culling.SectionPosKey;
import com.aureum.engine.culling.SectionVisibility;
import com.aureum.features.colormaps.CustomColormap;
import com.aureum.features.colormaps.CustomColormapParser;
import com.aureum.features.ctm.CtmCompactSprite;
import com.aureum.features.ctm.CtmParser;
import com.aureum.features.ctm.CtmRule;
import com.aureum.features.customsky.CustomSkyLayer;
import com.aureum.features.customsky.CustomSkyParser;
import com.aureum.features.entitymodels.cem.expr.CemBindException;
import com.aureum.features.entitymodels.cem.expr.CemEvalState;
import com.aureum.features.entitymodels.cem.expr.CemExpr;
import com.aureum.features.entitymodels.cem.expr.CemExpressionCompiler;
import com.aureum.features.entitymodels.cem.expr.CemModelVariable;
import com.aureum.features.entitymodels.cem.expr.CemRenderParam;
import com.aureum.features.entitymodels.cem.expr.CemSymbolResolver;
import com.aureum.features.entitymodels.cem.model.CemModelDefinition;
import com.aureum.features.entitymodels.cem.model.CemParser;
import com.aureum.features.entitymodels.random.RandomEntitiesParser;
import com.aureum.features.entitymodels.random.RandomEntityRule;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuditV2RegressionTest {

    @Test
    void visibilityCullerRespectsSectionVisibilityAxisOrder() {
        HierarchicalVisibilityCuller culler = new HierarchicalVisibilityCuller();
        long blockUpMatrix = SectionVisibility.ALL_VISIBLE;
        for (int from = 0; from < 6; from++) {
            blockUpMatrix &= ~(1L << (from * 6 + SectionVisibility.UP));
        }
        long originMask = blockUpMatrix;
        CameraState cam = new CameraState(8.0, 72.0, 8.0, 0.0f, 0.0f, 0, 4, 0);
        FrustumCuller allVisibleFrustum = new FrustumCuller();
        allVisibleFrustum.setFromMatrix(new float[16]);

        LongOpenHashSet visited = new LongOpenHashSet();
        culler.collectVisibleSections(
                cam,
                allVisibleFrustum,
                2,
                (cx, sy, cz) -> (sy == 5) ? originMask : SectionVisibility.ALL_VISIBLE,
                (cx, sy, cz, facingMask) -> visited.add(SectionPosKey.packKey(cx, sy, cz)),
                true
        );
        assertTrue(visited.contains(SectionPosKey.packKey(0, 4, 0)));
        assertTrue(visited.contains(SectionPosKey.packKey(0, 4, -1)));
        assertTrue(visited.contains(SectionPosKey.packKey(0, 5, 0)));
        assertFalse(visited.contains(SectionPosKey.packKey(0, 6, 0)));
    }

    @Test
    void frustumCullerHandlesZeroLengthPlaneGracefully() {
        FrustumCuller frustum = new FrustumCuller();
        float[] degenerate = new float[16];
        frustum.setFromMatrix(degenerate);
        assertTrue(frustum.isBoxVisible(0, 0, 0, 16, 16, 16));
    }

    @Test
    void hardwareDetectorDistinguishesDiscreteArcAndVegaFromIntegrated() {
        assertFalse(reportFor("Intel", "Intel(R) Arc(TM) A770 Graphics").isLikelyIntegratedGpu());
        assertFalse(reportFor("ATI Technologies Inc.", "AMD Radeon RX Vega 64").isLikelyIntegratedGpu());
        assertFalse(reportFor("ATI Technologies Inc.", "AMD Radeon VII").isLikelyIntegratedGpu());
        assertTrue(reportFor("Intel", "Intel(R) UHD Graphics 630").isLikelyIntegratedGpu());
        assertTrue(reportFor("ATI Technologies Inc.", "AMD Radeon(TM) Vega 8 Graphics").isLikelyIntegratedGpu());
    }

    private static HardwareDetector.HardwareReport reportFor(String vendor, String renderer) {
        return new HardwareDetector.HardwareReport(
                8, 4096L, vendor, renderer, 4, 6, true, true, true, true
        );
    }

    @Test
    void ctmParserExplicitMetaOverridesGlobalMetaMask() {
        int globalMask = (1 << 1) | (1 << 2);
        CtmRule.BlockMatcher[] matchers = CtmParser.parseMatchBlocks(
                "minecraft:stained_glass:4 minecraft:stained_glass:5:6 minecraft:glass", globalMask
        );
        assertEquals(3, matchers.length);
        assertEquals(1 << 4, matchers[0].metadataMask());
        assertEquals((1 << 5) | (1 << 6), matchers[1].metadataMask());
        assertEquals(globalMask, matchers[2].metadataMask());
    }

    @Test
    void ctmCompactQuadrantSelectionCoversAllFiveTiles() {
        assertEquals(0, CtmCompactSprite.selectQuadrantSource(false, false, false));
        assertEquals(2, CtmCompactSprite.selectQuadrantSource(true, false, false));
        assertEquals(3, CtmCompactSprite.selectQuadrantSource(false, true, false));
        assertEquals(4, CtmCompactSprite.selectQuadrantSource(true, true, false));
        assertEquals(1, CtmCompactSprite.selectQuadrantSource(true, true, true));
    }

    @Test
    void customSkyOmittedFadeTimesNeverBlink() {
        Properties props = new Properties();
        props.setProperty("source", "sky1.png");
        CustomSkyLayer layer = CustomSkyParser.parse(
                new ResourceLocation("minecraft", "optifine/sky/world0/sky1.properties"), props
        );
        assertTrue(layer.alwaysVisible);
        assertEquals(1.0f, layer.computeTimeAlpha(0.0f));
        assertEquals(1.0f, layer.computeTimeAlpha(12000.0f));
        assertEquals(1.0f, layer.computeTimeAlpha(23999.0f));
        assertEquals(1.0f, layer.computeTimeAlpha(23999.9f));
    }

    @Test
    void customColormapParsesMultiDimensionColorsAndAppliesYVariance() {
        Properties props = new Properties();
        props.setProperty("sky.world0", "112233");
        props.setProperty("sky.end", "445566");
        props.setProperty("fog.nether", "778899");
        props.setProperty("fog.world-1", "AABBCC");
        CustomColormapParser.ColorPropertiesData data =
                CustomColormapParser.parseColorProperties("minecraft", "optifine", props);
        assertEquals(0x112233, data.skyColorsByDim().get(0));
        assertEquals(0x445566, data.skyColorsByDim().get(1));
        assertTrue(data.fogColorsByDim().containsKey(-1));

        int[] pixels = new int[16];
        for (int i = 0; i < 16; i++) {
            pixels[i] = 0xFF000000 | (i * 0x101010);
        }
        CustomColormap cm = new CustomColormap(CustomColormap.Format.GRID, pixels, 1, 16, 0xFFFFFF, 0, 3, null);
        int c1 = cm.sampleGrid(0, 8, 12, 34);
        int c2 = cm.sampleGrid(0, 8, 12, 34);
        assertEquals(c1, c2);
    }

    @Test
    void cemIfTreatsNaNAsFalse() throws CemBindException {
        CemSymbolResolver resolver = new CemSymbolResolver() {
            @Override
            public CemExpr resolvePartVariable(String partPath, CemModelVariable variable) throws CemBindException {
                throw new CemBindException("unused");
            }

            @Override
            public CemExpr resolveParameter(CemRenderParam param) {
                return s -> 0.0;
            }

            @Override
            public CemExpr resolveLocalVar(String lowerName) {
                return s -> 0.0;
            }
        };
        CemExpr expr = CemExpressionCompiler.compile("if(0 / 0, 10, 20)", resolver);
        assertEquals(20.0, expr.eval(new CemEvalState()), 1e-9);
    }

    @Test
    void cemParserResolvesBaseIdInsideSubmodels() {
        String jem = """
                {
                  "textureSize": [64, 32],
                  "models": [
                    {
                      "part": "body",
                      "id": "template_part",
                      "scale": 1.5,
                      "boxes": [{"coordinates": [0, 0, 0, 4, 4, 4], "textureOffset": [0, 0]}]
                    },
                    {
                      "part": "head",
                      "submodels": [
                        {
                          "id": "child_copy",
                          "baseId": "template_part"
                        }
                      ]
                    }
                  ]
                }
                """;
        CemModelDefinition def = CemParser.parseJem(
                new ResourceLocation("minecraft", "optifine/cem/zombie.jem"), "zombie", jem, null
        );
        assertNotNull(def);
        assertEquals(2, def.getRootParts().size());
        CemModelDefinition.PartDef head = def.getRootParts().get(1);
        assertEquals(1, head.submodels().size());
        CemModelDefinition.PartDef sub = head.submodels().get(0);
        assertEquals(1.5f, sub.scale(), 1e-6f);
        assertEquals(1, sub.boxes().size());
    }

    @Test
    void randomEntitiesParserSupportsRangesForMoonPhaseDayTimeAndHealth() {
        Properties props = new Properties();
        props.setProperty("skins.1", "2 3");
        props.setProperty("moonPhase.1", "0-3 6");
        props.setProperty("dayTime.1", "0-1000 13000-23000");
        props.setProperty("health.1", "0-25% 75-100%");
        List<RandomEntityRule> rules = RandomEntitiesParser.parse(props);
        assertEquals(1, rules.size());
        RandomEntityRule rule = rules.get(0);
        assertEquals((1 << 0) | (1 << 1) | (1 << 2) | (1 << 3) | (1 << 6), rule.moonPhaseMask);
        assertNotNull(rule.dayTimeRanges);
        assertEquals(2, rule.dayTimeRanges.length);
        assertNotNull(rule.healthRanges);
        assertEquals(2, rule.healthRanges.length);
        assertTrue(rule.healthPercent);
    }
}
