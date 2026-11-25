package com.aureum;

import com.aureum.api.IRenderExtension;
import com.aureum.api.spi.AureumSpiRegistry;
import com.aureum.api.spi.IEntityRenderBudgetProvider;
import com.aureum.api.spi.IOcclusionHintProvider;
import com.aureum.compat.IncompatibleModRegistry;
import com.aureum.config.AureumConfig;
import com.aureum.config.HardwareDetector;
import com.aureum.config.ProfileManager;
import com.aureum.core.FrameTimeTracker;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.culling.FrustumCuller;
import com.aureum.engine.culling.HierarchicalVisibilityCuller;
import com.aureum.engine.culling.SectionPosKey;
import com.aureum.engine.culling.SectionVisibility;
import com.aureum.features.colormaps.CustomColormap;
import com.aureum.features.colormaps.CustomColormapParser;
import com.aureum.features.ctm.CtmCompactSprite;
import com.aureum.features.ctm.CtmEvaluator;
import com.aureum.features.ctm.CtmMethod;
import com.aureum.features.ctm.CtmParser;
import com.aureum.features.ctm.CtmRule;
import com.aureum.features.customsky.CustomSkyLayer;
import com.aureum.features.customsky.CustomSkyParser;
import com.aureum.features.entitymodels.cem.expr.CemBindException;
import com.aureum.features.entitymodels.cem.expr.CemEvalState;
import com.aureum.features.entitymodels.cem.expr.CemExpr;
import com.aureum.features.entitymodels.cem.expr.CemExpressionCompiler;
import com.aureum.features.entitymodels.cem.expr.CemModelVariable;
import com.aureum.features.entitymodels.cem.expr.CemParamSource;
import com.aureum.features.entitymodels.cem.expr.CemRenderParam;
import com.aureum.features.entitymodels.cem.expr.CemSmootherStore;
import com.aureum.features.entitymodels.cem.expr.CemSymbolResolver;
import com.aureum.features.entitymodels.cem.model.CemModelDefinition;
import com.aureum.features.entitymodels.cem.model.CemParser;
import com.aureum.features.entitymodels.cem.model.CemResourceResolver;
import com.aureum.features.entitymodels.random.RandomEntitiesParser;
import com.aureum.features.entitymodels.random.RandomEntityRule;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdversarialPre10Test {

    private static final CemSymbolResolver STUB_RESOLVER = new CemSymbolResolver() {
        @Override
        public CemExpr resolvePartVariable(String partPath, CemModelVariable variable) throws CemBindException {
            throw new CemBindException("unused");
        }

        @Override
        public CemExpr resolveParameter(CemRenderParam param) {
            return s -> s.getParam(param);
        }

        @Override
        public CemExpr resolveLocalVar(String lowerName) {
            return s -> 0.0;
        }
    };

    private static CemParamSource paramSource(int entityId, double value) {
        return new CemParamSource() {
            @Override
            public double getParam(CemRenderParam param) {
                return value;
            }

            @Override
            public int getEntityId() {
                return entityId;
            }
        };
    }

    @Test
    void cemDeepRecursionThrowsBindExceptionNotStackOverflow() {
        String deepParens = "(".repeat(100) + "1" + ")".repeat(100);
        assertThrows(CemBindException.class, () -> CemExpressionCompiler.compile(deepParens, STUB_RESOLVER));

        String deepUnaryMinus = "-".repeat(100) + "1";
        assertThrows(CemBindException.class, () -> CemExpressionCompiler.compile(deepUnaryMinus, STUB_RESOLVER));

        String deepUnaryNot = "!".repeat(100) + "1";
        assertThrows(CemBindException.class, () -> CemExpressionCompiler.compile(deepUnaryNot, STUB_RESOLVER));
    }

    @Test
    void cemDivisionByZeroAndNanInfInControlAndMathFunctions() throws CemBindException {
        CemEvalState state = new CemEvalState();
        CemSmootherStore store = new CemSmootherStore();
        state.reset(paramSource(1, Double.NaN), 1, new double[4], store);

        assertTrue(Double.isInfinite(CemExpressionCompiler.compile("1 / 0", STUB_RESOLVER).eval(state)));
        assertTrue(Double.isNaN(CemExpressionCompiler.compile("0 / 0", STUB_RESOLVER).eval(state)));
        assertTrue(Double.isNaN(CemExpressionCompiler.compile("5 % 0", STUB_RESOLVER).eval(state)));
        assertTrue(Double.isNaN(CemExpressionCompiler.compile("fmod(5, 0)", STUB_RESOLVER).eval(state)));

        assertEquals(20.0, CemExpressionCompiler.compile("if(0 / 0, 10, 20)", STUB_RESOLVER).eval(state), 1e-9);
        assertEquals(20.0, CemExpressionCompiler.compile("ifb(0 / 0, 10, 20)", STUB_RESOLVER).eval(state), 1e-9);
        assertEquals(10.0, CemExpressionCompiler.compile("if(1 / 0, 10, 20)", STUB_RESOLVER).eval(state), 1e-9);
        assertEquals(10.0, CemExpressionCompiler.compile("ifb(-1 / 0, 10, 20)", STUB_RESOLVER).eval(state), 1e-9);

        assertTrue(Double.isNaN(CemExpressionCompiler.compile("clamp(0 / 0, 0, 1)", STUB_RESOLVER).eval(state)));
        assertEquals(1.0, CemExpressionCompiler.compile("clamp(1 / 0, 0, 1)", STUB_RESOLVER).eval(state), 1e-9);
        assertEquals(0.0, CemExpressionCompiler.compile("clamp(-1 / 0, 0, 1)", STUB_RESOLVER).eval(state), 1e-9);

        assertEquals(0.0, CemExpressionCompiler.compile("smooth(1, 0 / 0, 0.5)", STUB_RESOLVER).eval(state), 1e-9);
        assertEquals(0.0, CemExpressionCompiler.compile("smooth(2, 1 / 0, 0.5)", STUB_RESOLVER).eval(state), 1e-9);
        assertEquals(5.0, CemExpressionCompiler.compile("smooth(3, 5, 0 / 0, -1)", STUB_RESOLVER).eval(state), 1e-9);

        assertEquals(0.0, CemExpressionCompiler.compile("render.shadow_size", STUB_RESOLVER).eval(state), 1e-9);
        assertEquals(0.0, CemExpressionCompiler.compile("render.leash_offset_x", STUB_RESOLVER).eval(state), 1e-9);

        assertThrows(CemBindException.class, () -> CemExpressionCompiler.compile("if(1, 2, 3, 4)", STUB_RESOLVER));
        assertThrows(CemBindException.class, () -> CemExpressionCompiler.compile("", STUB_RESOLVER));
        assertThrows(CemBindException.class, () -> CemExpressionCompiler.compile("1 + * 2", STUB_RESOLVER));
    }

    @Test
    void cemSmootherStoreHandlesOver128SmoothersAndExtremeInputs() {
        CemSmootherStore store = new CemSmootherStore();
        for (int i = 0; i < 200; i++) {
            double v = store.smooth(42, i, i * 1.5, 0.5, 0.5);
            assertTrue(Double.isFinite(v));
        }
        assertEquals(0.0, store.smooth(99, 1, Double.NaN, 1.0, 1.0), 1e-9);
        assertEquals(0.0, store.smooth(99, 1, Double.POSITIVE_INFINITY, 1.0, 1.0), 1e-9);
        assertEquals(7.5, store.smooth(99, 1, 7.5, Double.NaN, Double.NEGATIVE_INFINITY), 1e-9);
        assertEquals(7.5, store.smooth(99, 1, Double.NaN, 1.0, 1.0), 1e-9);
        assertEquals(12.0, store.smooth(99, 1, 12.0, 0.0, -5.0), 1e-9);

        for (int entityId = 0; entityId < 4200; entityId++) {
            double v = store.smooth(entityId, 0, 1.0, 0.1, 0.1);
            assertTrue(Double.isFinite(v));
        }
    }

    @Test
    void cemParserSupportsUvTopUvBottomAndHandlesMalformedArraysGracefully() {
        String validUvAlias = """
                {
                  "textureSize": [64, 32],
                  "models": [
                    {
                      "part": "head",
                      "boxes": [
                        {
                          "coordinates": [0, 0, 0, 8, 8, 8],
                          "uvTop": [8, 0, 16, 8],
                          "uvBottom": [16, 0, 24, 8]
                        }
                      ]
                    }
                  ]
                }
                """;
        CemModelDefinition def = CemParser.parseJem(
                new ResourceLocation("minecraft", "optifine/cem/zombie.jem"), "zombie", validUvAlias, null
        );
        assertNotNull(def);
        assertEquals(1, def.getRootParts().size());
        assertEquals(1, def.getRootParts().get(0).boxes().size());
        CemModelDefinition.BoxDef box = def.getRootParts().get(0).boxes().get(0);
        assertTrue(box.usePerFaceUv());
        assertNotNull(box.uvUp());
        assertNotNull(box.uvDown());
        assertEquals(8.0f, box.uvUp().u1(), 1e-6f);
        assertEquals(16.0f, box.uvDown().u1(), 1e-6f);

        String cyclicBaseId = """
                {
                  "models": [
                    {
                      "part": "body",
                      "id": "loop",
                      "submodels": [
                        {
                          "baseId": "loop"
                        }
                      ]
                    }
                  ]
                }
                """;
        CemModelDefinition cyclicDef = CemParser.parseJem(
                new ResourceLocation("minecraft", "optifine/cem/loop.jem"), "loop", cyclicBaseId, null
        );
        assertNotNull(cyclicDef);

        String malformedArrayElements = """
                {
                  "textureSize": ["not_an_int", 32],
                  "models": [
                    {
                      "part": "head",
                      "translate": [null, 0, 0],
                      "boxes": [
                        {
                          "coordinates": ["bad", 0, 0, 4, 4, 4],
                          "textureOffset": [0, 0]
                        }
                      ]
                    }
                  ]
                }
                """;
        assertDoesNotThrow(() -> CemParser.parseJem(
                new ResourceLocation("minecraft", "optifine/cem/malformed.jem"), "malformed", malformedArrayElements, null
        ));
    }

    @Test
    void cemResourceResolverHandlesLeadingSlashesAndDotsInParentDir() {
        String slashes = "/".repeat(3);
        ResourceLocation leadingSlash = CemResourceResolver.resolve(
                slashes + "textures/entity/zombie", "minecraft", "optifine/cem/", ".png"
        );
        assertEquals("minecraft", leadingSlash.getNamespace());
        assertEquals("textures/entity/zombie.png", leadingSlash.getPath());

        ResourceLocation dotInDir = CemResourceResolver.resolve(
                "v1.0/head", "minecraft", "optifine/cem/pack.v2/", ".png"
        );
        assertEquals("v1.0/head.png", dotInDir.getPath());

        ResourceLocation relDotDir = CemResourceResolver.resolve(
                "./v1.0/head", "minecraft", "optifine/cem/pack.v2/", ".png"
        );
        assertEquals("optifine/cem/pack.v2/v1.0/head.png", relDotDir.getPath());

        ResourceLocation tildePath = CemResourceResolver.resolve(
                "~/cem/zombie", "minecraft", "mcpatcher/cem/v1.2/", ".png"
        );
        assertEquals("mcpatcher/cem/zombie.png", tildePath.getPath());
    }

    @Test
    void ctmParserHandlesMalformedRangesNegativeHugeMetaAndNamespaceCollision() {
        ResourceLocation[] tiles = CtmParser.parseTiles(
                "10-5 0-999999 -5-10 abc-def <skip> <default> 0-2", "minecraft", "optifine/ctm/test"
        );
        assertTrue(tiles.length >= 5);

        Set<String> namespacedTiles = CtmParser.parseMatchTiles("mod:blocks/planks");
        assertTrue(namespacedTiles.contains("mod:blocks/planks"));
        assertFalse(namespacedTiles.contains("planks"));

        Set<String> bareTiles = CtmParser.parseMatchTiles("textures/blocks/planks.png");
        assertTrue(bareTiles.contains("blocks/planks"));
        assertTrue(bareTiles.contains("planks"));

        Properties props = new Properties();
        props.setProperty("method", "random");
        props.setProperty("tiles", "0 1");
        props.setProperty("metadata", "-5 16 999999 0-999 2");
        props.setProperty("weights", "-10 0");
        props.setProperty("width", "-5");
        props.setProperty("height", "0");
        CtmRule rule = CtmParser.parse(new ResourceLocation("minecraft", "optifine/ctm/test.properties"), props);
        assertNotNull(rule);
        assertEquals(1, rule.width);
        assertEquals(1, rule.height);
        assertEquals(2, rule.totalWeight);

        assertDoesNotThrow(() -> CtmParser.parseMatchBlocks(": :: ::: minecraft:stone:-5:99", 0));
    }

    @Test
    void ctmCompactSpriteAndEvaluatorSurviveExtremeIndicesAndCoords() {
        int[][] src = new int[5][16 * 16];
        for (int i = 0; i < 5; i++) {
            for (int p = 0; p < 256; p++) {
                src[i][p] = 0xFF000000 | (i * 0x222222);
            }
        }
        int[] extremeIndices = {-1, Integer.MIN_VALUE, 0, 26, 46, 47, 1000, Integer.MAX_VALUE};
        for (int idx : extremeIndices) {
            int[] out = CtmCompactSprite.compositeTile(src, 16, 16, idx);
            assertEquals(256, out.length);
        }

        int[][] tiny = new int[5][1];
        assertEquals(1, CtmCompactSprite.compositeTile(tiny, 1, 1, 0).length);

        for (EnumFacing face : EnumFacing.values()) {
            int r1 = CtmEvaluator.selectRepeatIndex(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE, face, 100000, 100000, 7);
            assertTrue(r1 >= 0 && r1 < 7);
            int r2 = CtmEvaluator.selectRepeatIndex(0, 0, 0, face, -5, -5, 0);
            assertEquals(0, r2);
        }

        int[] hugeWeights = {Integer.MAX_VALUE, Integer.MAX_VALUE, 100};
        int sum = 0;
        for (int w : hugeWeights) {
            sum += w;
        }
        int pick = CtmEvaluator.selectRandomIndex(Integer.MIN_VALUE, Integer.MAX_VALUE, -1, 0, 3, hugeWeights, sum);
        assertTrue(pick >= 0 && pick < 3);

        for (int m = -10; m < 300; m++) {
            int mapped = CtmEvaluator.mapMaskToCtm47(m);
            assertTrue(mapped >= 0 && mapped < 47);
        }
    }

    @Test
    void customSkyDaysUpTo62NegativeWorldTimeWrapFadeAndMalformedAxis() {
        Properties props = new Properties();
        props.setProperty("source", "sky.png");
        props.setProperty("startFadeIn", "22:00");
        props.setProperty("endFadeIn", "02:00");
        props.setProperty("startFadeOut", "04:00");
        props.setProperty("endFadeOut", "08:00");
        props.setProperty("days", "0 31 62 63-100");
        props.setProperty("daysLoop", "63");
        props.setProperty("axis", "0 0 0");

        CustomSkyLayer layer = CustomSkyParser.parse(
                new ResourceLocation("minecraft", "optifine/sky/world0/sky1.properties"), props
        );
        assertFalse(layer.alwaysVisible);
        assertTrue(layer.matchesDay(0L));
        assertTrue(layer.matchesDay(31L * 24000L));
        assertTrue(layer.matchesDay(62L * 24000L));
        assertFalse(layer.matchesDay(30L * 24000L));
        assertTrue(layer.matchesDay(-63L * 24000L));
        assertDoesNotThrow(() -> layer.matchesDay(Long.MIN_VALUE));

        float aMid = layer.computeTimeAlpha(18000.0f);
        assertTrue(aMid >= 0.0f && aMid <= 1.0f);
        float aNeg = layer.computeTimeAlpha(-6000.0f);
        assertTrue(aNeg >= 0.0f && aNeg <= 1.0f);
        assertEquals(0.0f, layer.computeTimeAlpha(Float.NaN));
        assertEquals(0.0f, layer.computeTimeAlpha(Float.POSITIVE_INFINITY));

        assertEquals(1.0f, layer.axisX, 1e-6f);
        assertEquals(0.0f, layer.axisY, 1e-6f);
        assertEquals(0.0f, layer.axisZ, 1e-6f);

        assertEquals(-1, CustomSkyParser.parseTime("25:00", -1));
        assertEquals(-1, CustomSkyParser.parseTime("-1:30", -1));
        assertEquals(-1, CustomSkyParser.parseTime("12:60", -1));
        assertEquals(-1, CustomSkyParser.parseTime("abc:def", -1));
        assertEquals(-1, CustomSkyParser.parseTime(":", -1));
        assertEquals(-1, CustomSkyParser.parseTime("-500", -1));

        CustomSkyLayer nanAxis = new CustomSkyLayer(
                new ResourceLocation("minecraft", "sky.png"), 0, 1000, 12000, 13000,
                CustomSkyLayer.BlendMode.ADD, true, 1.0f,
                Float.NaN, 0.0f, 0.0f, 0, null, 0, 255, 0L, 8
        );
        assertTrue(Float.isFinite(nanAxis.axisX) && Float.isFinite(nanAxis.axisY) && Float.isFinite(nanAxis.axisZ));

        CustomSkyLayer infAxis = new CustomSkyLayer(
                new ResourceLocation("minecraft", "sky.png"), 0, 1000, 12000, 13000,
                CustomSkyLayer.BlendMode.ADD, true, 1.0f,
                Float.POSITIVE_INFINITY, 0.0f, 0.0f, 0, null, 0, 255, 0L, 8
        );
        assertTrue(Float.isFinite(infAxis.axisX) && Float.isFinite(infAxis.axisY) && Float.isFinite(infAxis.axisZ));
        float infLenSq = infAxis.axisX * infAxis.axisX + infAxis.axisY * infAxis.axisY + infAxis.axisZ * infAxis.axisZ;
        assertTrue(infLenSq > 0.5f);

        CustomSkyLayer hugeAxis = new CustomSkyLayer(
                new ResourceLocation("minecraft", "sky.png"), 0, 1000, 12000, 13000,
                CustomSkyLayer.BlendMode.ADD, true, 1.0f,
                1e25f, 0.0f, 0.0f, 0, null, 0, 255, 0L, 8
        );
        float hugeLenSq = hugeAxis.axisX * hugeAxis.axisX + hugeAxis.axisY * hugeAxis.axisY + hugeAxis.axisZ * hugeAxis.axisZ;
        assertTrue(hugeLenSq > 0.5f);
    }

    @Test
    void customColormapGridFormatMultiDimAndExtremeYVariance() {
        Properties colorProps = new Properties();
        colorProps.setProperty("palette.format", "grid");
        colorProps.setProperty("sky.world0", "010203");
        colorProps.setProperty("sky.world-1", "#112233");
        colorProps.setProperty("sky.world42", "0x445566");
        colorProps.setProperty("sky.end", "778899");
        colorProps.setProperty("fog.world0", "AABBCC");
        colorProps.setProperty("fog.nether", "DDEEFF");
        colorProps.setProperty("fog.end", "123456");
        colorProps.setProperty("fog.world7", "NOTHEX");

        CustomColormapParser.ColorPropertiesData data =
                CustomColormapParser.parseColorProperties("minecraft", "optifine", colorProps);
        assertEquals(CustomColormap.Format.GRID, data.paletteFormat());
        assertEquals(0x010203, data.skyColorsByDim().get(0));
        assertEquals(0x112233, data.skyColorsByDim().get(-1));
        assertEquals(0x445566, data.skyColorsByDim().get(42));
        assertEquals(0x778899, data.skyColorsByDim().get(1));
        assertEquals(0xAABBCC, data.fogColorsByDim().get(0));
        assertEquals(0xDDEEFF, data.fogColorsByDim().get(-1));
        assertEquals(0x123456, data.fogColorsByDim().get(1));
        assertEquals(CustomColormapParser.ColorPropertiesData.UNSET, data.fogColorsByDim().get(7));

        int[] pixels = new int[4 * 16];
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = 0xFF000000 | (i * 0x010101);
        }

        CustomColormap negOffset = new CustomColormap(CustomColormap.Format.GRID, pixels, 4, 16, 0xABCDEF, -500, -10, null);
        assertEquals(0, negOffset.yVariance);
        assertEquals(0xABCDEF, negOffset.sampleGrid(-1, 10, 0, 0));
        assertEquals(0xABCDEF, negOffset.sampleGrid(4, 10, 0, 0));
        assertEquals(pixels[15 * 4 + 2] & 0xFFFFFF, negOffset.sampleGrid(2, 10, Integer.MIN_VALUE, Integer.MAX_VALUE));

        CustomColormap vanilla = new CustomColormap(CustomColormap.Format.VANILLA, pixels, 4, 16, 0xABCDEF, 0, 0, null);
        assertDoesNotThrow(() -> vanilla.sampleVanilla(Float.NaN, Float.NaN));
        assertDoesNotThrow(() -> vanilla.sampleVanilla(Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY));

        CustomColormap hugeVariance = new CustomColormap(
                CustomColormap.Format.GRID, pixels, 4, 16, 0xABCDEF, 0, Integer.MAX_VALUE, null
        );
        int distinct = 0;
        int first = hugeVariance.sampleGrid(0, 8, 0, 0);
        for (int x = 1; x <= 64; x++) {
            int c = hugeVariance.sampleGrid(0, 8, x, x * 31);
            if (c != first) {
                distinct++;
            }
        }
        assertTrue(distinct > 0);
    }

    @Test
    void randomEntitiesParserHandlesWrapDayTimeMoonPhaseHealthZeroWeightsAndInvalidRegex() {
        Properties props = new Properties();
        props.setProperty("skins.1", "2 3 4");
        props.setProperty("weights.1", "0 0 0");
        props.setProperty("dayTime.1", "22000-2000 6000-12000");
        props.setProperty("moonPhase.1", "0-7 8-99 -3");
        props.setProperty("health.1", "0-25% 100-75% bad%");

        List<RandomEntityRule> rules = RandomEntitiesParser.parse(props);
        assertEquals(1, rules.size());
        RandomEntityRule rule = rules.get(0);
        assertEquals(0xFF, rule.moonPhaseMask);
        assertEquals(2, rule.dayTimeRanges.length);
        assertEquals(22000, rule.dayTimeRanges[0][0]);
        assertEquals(2000, rule.dayTimeRanges[0][1]);
        assertTrue(rule.healthPercent);
        assertEquals(2, rule.healthRanges.length);
        assertEquals(75.0f, rule.healthRanges[1][0], 1e-6f);
        assertEquals(100.0f, rule.healthRanges[1][1], 1e-6f);

        for (long seed = -50; seed < 50; seed++) {
            int skin = rule.selectSkinIndex(seed);
            assertTrue(skin == 2 || skin == 3 || skin == 4);
        }

        Properties badRegexProps = new Properties();
        badRegexProps.setProperty("skins.1", "2");
        badRegexProps.setProperty("name.1", "regex:[unclosed");
        badRegexProps.setProperty("skins.2", "3");
        badRegexProps.setProperty("name.2", "iregex:(unclosed");
        List<RandomEntityRule> parsed = assertDoesNotThrow(() -> RandomEntitiesParser.parse(badRegexProps));
        assertNotNull(parsed);
    }

    @Test
    void spiRegistryNullCompositionAndConcurrentRenderExtensions() throws Exception {
        IOcclusionHintProvider prevOcc = AureumSpiRegistry.getOcclusionHintProvider();
        IEntityRenderBudgetProvider prevEnt = AureumSpiRegistry.getEntityRenderBudgetProvider();
        List<IRenderExtension> created = Collections.synchronizedList(new ArrayList<>());
        try {
            AureumSpiRegistry.setOcclusionHintProvider(null);
            assertFalse(AureumSpiRegistry.getOcclusionHintProvider().isSectionKnownOccludedOrEmpty(0, 0, 0));

            AureumSpiRegistry.addOcclusionHintProvider(null);
            AureumSpiRegistry.addOcclusionHintProvider((cx, sy, cz) -> cx == 1);
            AureumSpiRegistry.addOcclusionHintProvider((cx, sy, cz) -> cz == 2);
            assertTrue(AureumSpiRegistry.getOcclusionHintProvider().isSectionKnownOccludedOrEmpty(1, 0, 0));
            assertTrue(AureumSpiRegistry.getOcclusionHintProvider().isSectionKnownOccludedOrEmpty(0, 0, 2));
            assertFalse(AureumSpiRegistry.getOcclusionHintProvider().isSectionKnownOccludedOrEmpty(0, 0, 0));

            AureumSpiRegistry.setEntityRenderBudgetProvider(null);
            assertFalse(AureumSpiRegistry.getEntityRenderBudgetProvider().isEntitySleeping(10));
            AureumSpiRegistry.addEntityRenderBudgetProvider(null);
            AureumSpiRegistry.addEntityRenderBudgetProvider(id -> id == 10);
            AureumSpiRegistry.addEntityRenderBudgetProvider(id -> id == 20);
            assertTrue(AureumSpiRegistry.getEntityRenderBudgetProvider().isEntitySleeping(10));
            assertTrue(AureumSpiRegistry.getEntityRenderBudgetProvider().isEntitySleeping(20));
            assertFalse(AureumSpiRegistry.getEntityRenderBudgetProvider().isEntitySleeping(30));

            AureumSpiRegistry.registerRenderExtension(null);
            AureumSpiRegistry.unregisterRenderExtension(null);

            ExecutorService pool = Executors.newFixedThreadPool(4);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < 4; t++) {
                futures.add(pool.submit(() -> {
                    try {
                        start.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    for (int i = 0; i < 100; i++) {
                        IRenderExtension ext = new IRenderExtension() {
                        };
                        created.add(ext);
                        AureumSpiRegistry.registerRenderExtension(ext);
                        AureumSpiRegistry.getRenderExtensions().size();
                        AureumSpiRegistry.unregisterRenderExtension(ext);
                    }
                }));
            }
            start.countDown();
            for (Future<?> f : futures) {
                f.get(10, TimeUnit.SECONDS);
            }
            pool.shutdownNow();
            for (IRenderExtension ext : created) {
                assertFalse(AureumSpiRegistry.getRenderExtensions().contains(ext));
            }
        } finally {
            for (IRenderExtension ext : created) {
                AureumSpiRegistry.unregisterRenderExtension(ext);
            }
            AureumSpiRegistry.setOcclusionHintProvider(prevOcc);
            AureumSpiRegistry.setEntityRenderBudgetProvider(prevEnt);
        }
    }

    @Test
    void incompatibleModRegistryContainsKirinoAndOptiFineAndFormatsCleanly() {
        List<IncompatibleModRegistry.IncompatibleEntry> known = IncompatibleModRegistry.getKnownEntries();

        boolean hasOptiFine = false;
        boolean hasKirino = false;
        for (IncompatibleModRegistry.IncompatibleEntry e : known) {
            if ("optifine".equals(e.modId()) && "OptiFine".equals(e.displayName())) {
                hasOptiFine = true;
            }
            if ("kirino".equals(e.modId()) && "Kirino Engine".equals(e.displayName())) {
                hasKirino = true;
            }
        }
        assertTrue(hasOptiFine);
        assertTrue(hasKirino);

        String summary = IncompatibleModRegistry.formatConflictSummary(known);
        assertTrue(summary.contains("OptiFine (optifine)"));
        assertTrue(summary.contains("Kirino Engine (kirino)"));
    }

    @Test
    void profileManagerAndConfigSanitizeHandleExtremeValues() {
        AureumConfig cfg = AureumConfig.defaults();
        cfg.profile = null;
        cfg.dynamicLightMode = null;
        cfg.fpsDisplayMode = null;
        cfg.betterGrassMode = null;
        cfg.maxDynamicLights = -9999;
        cfg.unfocusedMaxFps = Integer.MAX_VALUE;
        cfg.minimizedMaxFps = Integer.MIN_VALUE;
        cfg.meshingThreadsOverride = 99999;
        cfg.fogStartChunks = -100;
        cfg.fogDensity = Float.NaN;
        cfg.zoomDivisor = Float.POSITIVE_INFINITY;
        cfg.enableChunkRenderer = false;
        cfg.sanitize();

        assertEquals(AureumConfig.ProfileMode.AUTO, cfg.profile);
        assertEquals(AureumConfig.DynamicLightMode.REALTIME, cfg.dynamicLightMode);
        assertEquals(AureumConfig.FpsDisplayMode.OFF, cfg.fpsDisplayMode);
        assertEquals(AureumConfig.BetterGrassMode.OFF, cfg.betterGrassMode);
        assertEquals(0, cfg.maxDynamicLights);
        assertEquals(AureumConfig.MAX_UNFOCUSED_FPS, cfg.unfocusedMaxFps);
        assertEquals(0, cfg.minimizedMaxFps);
        assertEquals(AureumConfig.MAX_MESHING_THREADS, cfg.meshingThreadsOverride);
        assertEquals(0, cfg.fogStartChunks);
        assertEquals(1.0f, cfg.fogDensity, 1e-6f);
        assertEquals(4.0f, cfg.zoomDivisor, 1e-6f);

        HardwareDetector.HardwareReport hw = new HardwareDetector.HardwareReport(
                16, 8192L, "NVIDIA Corporation", "GeForce RTX 4080", 4, 6, true, true, true, true
        );
        ProfileManager.ResolvedProfile resolvedDisabled = ProfileManager.resolve(cfg, hw);
        assertFalse(resolvedDisabled.modernBackendActive());
        assertEquals(0, resolvedDisabled.maxDynamicLights());

        cfg.enableChunkRenderer = true;
        cfg.maxDynamicLights = 24;
        ProfileManager.ResolvedProfile resolved24 = ProfileManager.resolve(cfg, hw);
        assertTrue(resolved24.modernBackendActive());
        assertEquals(24, resolved24.maxDynamicLights());

        cfg.maxDynamicLights = 999;
        ProfileManager.ResolvedProfile resolvedCapped = ProfileManager.resolve(cfg, hw);
        assertEquals(64, resolvedCapped.maxDynamicLights());
    }

    @Test
    void frameTimeTrackerRepeatedCallsProduceValidPercentiles() {
        FrameTimeTracker tracker = FrameTimeTracker.getInstance();
        for (int i = 0; i < 150; i++) {
            tracker.recordFrame();
            long spinEnd = System.nanoTime() + 50_000L;
            while (System.nanoTime() < spinEnd) {
                Thread.onSpinWait();
            }
        }
        assertTrue(tracker.hasSamples());
        double avg = tracker.getAvgMs();
        double p95 = tracker.getP95Ms();
        double p99 = tracker.getP99Ms();
        assertTrue(Double.isFinite(avg) && avg > 0.0);
        assertTrue(Double.isFinite(p95) && p95 > 0.0);
        assertTrue(Double.isFinite(p99) && p99 >= p95);
        assertTrue(tracker.getAvgFps() >= 0);
        assertTrue(tracker.getFps1Low() >= 0);
    }

    @Test
    void frustumCullerHandlesNanInfAndInvalidMatrices() {
        FrustumCuller frustum = new FrustumCuller();
        assertThrows(IllegalArgumentException.class, () -> frustum.setFromMatrix(null));
        assertThrows(IllegalArgumentException.class, () -> frustum.setFromMatrix(new float[15]));

        float[] allNaN = new float[16];
        for (int i = 0; i < 16; i++) {
            allNaN[i] = Float.NaN;
        }
        frustum.setFromMatrix(allNaN);
        assertTrue(frustum.isBoxVisible(0, 0, 0, 16, 16, 16));
        assertEquals(FrustumCuller.INSIDE, frustum.classifyBox(0, 0, 0, 16, 16, 16));

        float[] allInf = new float[16];
        for (int i = 0; i < 16; i++) {
            allInf[i] = Float.POSITIVE_INFINITY;
        }
        frustum.setFromMatrix(allInf);
        assertTrue(frustum.isBoxVisible(0, 0, 0, 16, 16, 16));

        float[] finiteNormalNanD = {
                1, 0, 0, 0,
                0, 1, 0, 0,
                0, 0, 1, 0,
                0, 0, 0, Float.NaN
        };
        frustum.setFromMatrix(finiteNormalNanD);
        assertEquals(FrustumCuller.INSIDE, frustum.classifyBox(0, 0, 0, 16, 16, 16));
        float[] finiteNormalNegInfD = {
                1, 0, 0, 0,
                0, 1, 0, 0,
                0, 0, 1, 0,
                0, 0, 0, Float.NEGATIVE_INFINITY
        };
        frustum.setFromMatrix(finiteNormalNegInfD);
        assertTrue(frustum.isBoxVisible(0, 0, 0, 16, 16, 16));
    }

    @Test
    void hierarchicalVisibilityCullerAndSectionPosKeyHandleNegativeAndExtremeCoords() {
        int[][] coords = {
                {0, 0, 0},
                {-1, -1, -1},
                {-33554432, -2048, -33554432},
                {33554431, 2047, 33554431},
                {-1875000, 15, 1875000}
        };
        for (int[] c : coords) {
            long key = SectionPosKey.packKey(c[0], c[1], c[2]);
            assertEquals(c[0], SectionPosKey.unpackChunkX(key));
            assertEquals(c[1], SectionPosKey.unpackSectionY(key));
            assertEquals(c[2], SectionPosKey.unpackChunkZ(key));
        }

        HierarchicalVisibilityCuller culler = new HierarchicalVisibilityCuller();
        FrustumCuller allVisible = new FrustumCuller();
        allVisible.setFromMatrix(new float[16]);

        CameraState negCam = new CameraState(-16000.0, 64.0, -32000.0, 0.0f, 0.0f, -1000, 4, -2000);
        LongOpenHashSet visited = new LongOpenHashSet();
        int count = culler.collectVisibleSections(
                negCam, allVisible, 2,
                (cx, sy, cz) -> SectionVisibility.ALL_VISIBLE,
                (cx, sy, cz, mask) -> visited.add(SectionPosKey.packKey(cx, sy, cz)),
                true
        );
        assertTrue(count > 0);
        assertTrue(visited.contains(SectionPosKey.packKey(-1000, 4, -2000)));

        CameraState belowWorld = new CameraState(0.0, -64.0, 0.0, 0.0f, 0.0f, 0, -4, 0);
        int countBelow = culler.collectVisibleSections(
                belowWorld, allVisible, -5,
                (cx, sy, cz) -> SectionVisibility.ALL_VISIBLE,
                (cx, sy, cz, mask) -> {
                },
                true
        );
        assertTrue(countBelow > 0);

        CameraState aboveWorld = new CameraState(30_000_000.0, 400.0, -30_000_000.0, 0.0f, 0.0f, 1_875_000, 25, -1_875_000);
        int countAbove = culler.collectVisibleSections(
                aboveWorld, allVisible, 2,
                (cx, sy, cz) -> SectionVisibility.ALL_VISIBLE,
                (cx, sy, cz, mask) -> {
                },
                true
        );
        assertTrue(countAbove > 0);
    }
}
