package com.aureum.config;

import net.minecraftforge.fml.relauncher.FMLInjectionData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class AureumConfigTest {
    @BeforeAll
    static void initFmlHomeForForgeConfig(@TempDir Path tempDir) throws Exception {
        Field home = FMLInjectionData.class.getDeclaredField("minecraftHome");
        home.setAccessible(true);
        home.set(null, tempDir.toFile());
    }

    @Test
    void loadOrCreatePersistsAndSanitizesForgeCfg(@TempDir Path tempDir) {
        Path cfgPath = tempDir.resolve("aureum.cfg");
        AureumConfig cfg = AureumConfig.loadOrCreate(cfgPath);
        assertTrue(Files.exists(cfgPath));
        assertEquals(AureumConfig.ProfileMode.AUTO, cfg.profile);
        assertTrue(cfg.enableFastClouds);
        assertTrue(cfg.enableFastWeather);
        assertEquals(15, cfg.unfocusedMaxFps);
        assertEquals(5, cfg.minimizedMaxFps);

        cfg.profile = AureumConfig.ProfileMode.HIGH_THROUGHPUT;
        cfg.dynamicLightMode = AureumConfig.DynamicLightMode.FAST;
        cfg.enableFastClouds = false;
        cfg.enableFastWeather = false;
        cfg.maxDynamicLights = 999;
        cfg.unfocusedMaxFps = -10;
        cfg.fogStartChunks = 99;
        cfg.fogDensity = 99.0f;
        cfg.fpsDisplayMode = AureumConfig.FpsDisplayMode.ADVANCED;
        cfg.zoomDivisor = 99.0f;
        cfg.save(cfgPath);

        AureumConfig reloaded = AureumConfig.loadOrCreate(cfgPath);
        assertEquals(AureumConfig.ProfileMode.HIGH_THROUGHPUT, reloaded.profile);
        assertEquals(AureumConfig.DynamicLightMode.FAST, reloaded.dynamicLightMode);
        assertFalse(reloaded.enableFastClouds);
        assertFalse(reloaded.enableFastWeather);
        assertEquals(64, reloaded.maxDynamicLights);
        assertEquals(0, reloaded.unfocusedMaxFps);
        assertEquals(AureumConfig.MAX_FOG_START_CHUNKS, reloaded.fogStartChunks);
        assertEquals(AureumConfig.MAX_FOG_DENSITY, reloaded.fogDensity, 1e-4f);
        assertEquals(AureumConfig.FpsDisplayMode.ADVANCED, reloaded.fpsDisplayMode);
        assertEquals(AureumConfig.MAX_ZOOM_DIVISOR, reloaded.zoomDivisor, 1e-4f);

        reloaded.resetToDefaults();
        assertEquals(AureumConfig.ProfileMode.AUTO, reloaded.profile);
        assertTrue(reloaded.enableFastClouds);
        assertTrue(reloaded.enableFastWeather);
        assertTrue(reloaded.enableCustomFog);
        assertTrue(reloaded.enableAtmosphericFog);
        assertEquals(0, reloaded.fogStartChunks);
        assertEquals(1.0f, reloaded.fogDensity, 1e-4f);
        assertEquals(AureumConfig.FpsDisplayMode.OFF, reloaded.fpsDisplayMode);
        assertTrue(reloaded.enableZoom);
        assertEquals(4.0f, reloaded.zoomDivisor, 1e-4f);
        assertEquals(32, reloaded.maxDynamicLights);
    }

    @Test
    void invalidEnumAndOutOfRangeValuesInForgeCfgFallBackSafely(@TempDir Path tempDir) throws Exception {
        Path cfgPath = tempDir.resolve("aureum.cfg");
        Files.writeString(cfgPath, """
                engine {
                    S:profile=NOT_A_PROFILE
                    I:meshingThreadsOverride=999
                }
                quality {
                    S:dynamicLightMode=BROKEN_MODE
                    I:maxDynamicLights=-50
                }
                """);
        AureumConfig cfg = AureumConfig.loadOrCreate(cfgPath);
        assertEquals(AureumConfig.ProfileMode.AUTO, cfg.profile);
        assertEquals(AureumConfig.DynamicLightMode.REALTIME, cfg.dynamicLightMode);
        assertEquals(32, cfg.meshingThreadsOverride);
        assertEquals(0, cfg.maxDynamicLights);
    }

    @Test
    void profileManagerSelectsModernBackendWhenSupported() {
        HardwareDetector.HardwareReport modernGpu = new HardwareDetector.HardwareReport(
                16, 8192, "NVIDIA Corporation", "NVIDIA GeForce RTX 4070",
                4, 6, true, true, true, true
        );
        ProfileManager.ResolvedProfile resolved = ProfileManager.resolve(AureumConfig.defaults(), modernGpu);
        assertEquals(ProfileManager.ActiveProfile.HIGH_THROUGHPUT, resolved.profile());
        assertTrue(resolved.modernBackendActive());
        assertEquals(15, resolved.meshingThreads());
    }

    @Test
    void profileManagerFallsBackOnLegacyGpu() {
        HardwareDetector.HardwareReport legacyIgpu = new HardwareDetector.HardwareReport(
                4, 2048, "Intel", "Intel(R) HD Graphics 4000",
                3, 3, false, false, false, false
        );
        ProfileManager.ResolvedProfile resolved = ProfileManager.resolve(AureumConfig.defaults(), legacyIgpu);
        assertEquals(ProfileManager.ActiveProfile.ULTRA_LITE, resolved.profile());
        assertFalse(resolved.modernBackendActive());
    }

    @Test
    void ultraLiteModernGl45ScalesThreadsWithCores() {
        HardwareDetector.HardwareReport modernIgpu = new HardwareDetector.HardwareReport(
                12, 4096, "Intel", "Mesa Intel(R) UHD Graphics (TGL GT2)",
                4, 6, true, true, true, true
        );
        AureumConfig cfg = AureumConfig.defaults();
        cfg.profile = AureumConfig.ProfileMode.ULTRA_LITE;
        ProfileManager.ResolvedProfile resolved = ProfileManager.resolve(cfg, modernIgpu);
        assertEquals(ProfileManager.ActiveProfile.ULTRA_LITE, resolved.profile());
        assertTrue(resolved.modernBackendActive());
        assertEquals(6, resolved.meshingThreads());
    }

    @Test
    void highThroughputOnFourThreadCpuCapsWorkersToPreventStarvation() {
        HardwareDetector.HardwareReport quadThread = new HardwareDetector.HardwareReport(
                4, 4096, "Intel", "Mesa Intel(R) UHD Graphics (TGL GT2)",
                4, 6, true, true, true, true
        );
        AureumConfig cfg = AureumConfig.defaults();
        cfg.profile = AureumConfig.ProfileMode.HIGH_THROUGHPUT;
        ProfileManager.ResolvedProfile resolved = ProfileManager.resolve(cfg, quadThread);
        assertEquals(2, resolved.meshingThreads());
    }

    @Test
    void tierT1OpenGl43WithoutDsaActivatesModernMdiBackend() {
        HardwareDetector.HardwareReport gl43NoDsa = new HardwareDetector.HardwareReport(
                8, 4096, "Intel", "Intel UHD",
                4, 3, true, true, true, false
        );
        assertTrue(gl43NoDsa.supportsModernMdiBackend());
        ProfileManager.ResolvedProfile resolved = ProfileManager.resolve(AureumConfig.defaults(), gl43NoDsa);
        assertTrue(resolved.modernBackendActive());

        HardwareDetector.HardwareReport gl42 = new HardwareDetector.HardwareReport(
                8, 4096, "Intel", "Intel HD",
                4, 2, true, true, true, false
        );
        assertFalse(gl42.supportsModernMdiBackend());
    }
}
