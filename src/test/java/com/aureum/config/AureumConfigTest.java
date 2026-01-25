package com.aureum.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class AureumConfigTest {
    @Test
    void loadOrCreatePersistsAndSanitizes(@TempDir Path tempDir) {
        Path cfgPath = tempDir.resolve("aureum.json");
        AureumConfig cfg = AureumConfig.loadOrCreate(cfgPath);
        assertEquals(AureumConfig.ProfileMode.AUTO, cfg.profile);
        assertEquals(15, cfg.unfocusedMaxFps);
        assertEquals(5, cfg.minimizedMaxFps);

        cfg.maxDynamicLights = 999;
        cfg.unfocusedMaxFps = -10;
        cfg.sanitize();
        assertEquals(64, cfg.maxDynamicLights);
        assertEquals(0, cfg.unfocusedMaxFps);
        assertEquals(AureumConfig.CURRENT_CONFIG_VERSION, cfg.configVersion);
    }

    @Test
    void invalidConfigIsBackedUpAndReplacedWithDefaults(@TempDir Path tempDir) throws Exception {
        Path cfgPath = tempDir.resolve("aureum.json");
        java.nio.file.Files.writeString(cfgPath, "{ not valid json");
        AureumConfig cfg = AureumConfig.loadOrCreate(cfgPath);
        assertEquals(AureumConfig.ProfileMode.AUTO, cfg.profile);
        assertTrue(java.nio.file.Files.exists(tempDir.resolve("aureum.json.bak")));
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
}
