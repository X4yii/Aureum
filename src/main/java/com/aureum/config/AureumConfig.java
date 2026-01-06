package com.aureum.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;

public final class AureumConfig {
    private static final Logger LOGGER = LogManager.getLogger("Aureum/Config");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public enum ProfileMode {
        AUTO,
        ULTRA_LITE,
        BALANCED,
        HIGH_THROUGHPUT
    }

    public enum DynamicLightMode {
        OFF,
        VERTEX,
        FRAGMENT
    }

    public ProfileMode profile = ProfileMode.AUTO;

    // Feature flags por subsistema
    public boolean enableChunkRenderer = true;
    public boolean enableImmediateBatching = true;
    public boolean enableSmartAnimations = true;
    public boolean enableCtm = true;
    public boolean enableCustomSky = true;
    public boolean enableCem = true;
    public boolean enableF3Overlay = true;

    // Luces dinámicas en GPU (UBO)
    public DynamicLightMode dynamicLightMode = DynamicLightMode.VERTEX;
    public int maxDynamicLights = 32;

    // Dynamic FPS configurable
    public boolean enableDynamicFps = true;
    public int unfocusedMaxFps = 15;
    public int minimizedMaxFps = 5;
    public boolean pauseAnimationsWhenUnfocused = true;

    // Concurrencia (0 = automático según perfil)
    public int meshingThreadsOverride = 0;

    public static AureumConfig defaults() {
        return new AureumConfig();
    }

    public static AureumConfig loadOrCreate(Path path) {
        if (Files.exists(path)) {
            try (Reader reader = Files.newBufferedReader(path)) {
                AureumConfig loaded = GSON.fromJson(reader, AureumConfig.class);
                if (loaded != null) {
                    loaded.sanitize();
                    return loaded;
                }
            } catch (Exception e) {
                LOGGER.warn("Failed to parse Aureum config at {}, falling back to defaults", path, e);
            }
        }
        AureumConfig cfg = defaults();
        cfg.save(path);
        return cfg;
    }

    public void save(Path path) {
        try {
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            try (Writer writer = Files.newBufferedWriter(path)) {
                GSON.toJson(this, writer);
            }
        } catch (IOException e) {
            LOGGER.warn("Failed to save Aureum config to {}", path, e);
        }
    }

    public void sanitize() {
        if (profile == null) {
            profile = ProfileMode.AUTO;
        }
        if (dynamicLightMode == null) {
            dynamicLightMode = DynamicLightMode.VERTEX;
        }
        maxDynamicLights = Math.max(0, Math.min(64, maxDynamicLights));
        unfocusedMaxFps = Math.max(0, Math.min(240, unfocusedMaxFps));
        minimizedMaxFps = Math.max(0, Math.min(60, minimizedMaxFps));
        meshingThreadsOverride = Math.max(0, Math.min(32, meshingThreadsOverride));
    }
}
