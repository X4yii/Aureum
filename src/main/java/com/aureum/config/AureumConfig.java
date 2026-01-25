package com.aureum.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

public final class AureumConfig {
    private static final Logger LOGGER = LogManager.getLogger("Aureum/Config");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    public static final int CURRENT_CONFIG_VERSION = 1;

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

    public int configVersion = CURRENT_CONFIG_VERSION;
    public ProfileMode profile = ProfileMode.AUTO;

    public boolean enableChunkRenderer = true;
    public boolean enableImmediateBatching = true;
    public boolean enableSmartAnimations = true;
    public boolean enableCtm = true;
    public boolean enableCustomSky = true;
    public boolean enableCem = true;
    public boolean enableF3Overlay = true;

    public DynamicLightMode dynamicLightMode = DynamicLightMode.VERTEX;
    public int maxDynamicLights = 32;

    public boolean enableDynamicFps = true;
    public int unfocusedMaxFps = 15;
    public int minimizedMaxFps = 5;
    public boolean pauseAnimationsWhenUnfocused = true;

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
                LOGGER.warn("Failed to parse Aureum config at {}, backing up to .bak and falling back to defaults", path, e);
                try {
                    Path backup = path.resolveSibling(path.getFileName() + ".bak");
                    Files.copy(path, backup, StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException ignored) {
                }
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
            Path tmp = path.resolveSibling(path.getFileName() + ".tmp");
            try (Writer writer = Files.newBufferedWriter(tmp)) {
                GSON.toJson(this, writer);
            }
            try {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            LOGGER.warn("Failed to save Aureum config to {}", path, e);
        }
    }

    public void sanitize() {
        if (configVersion <= 0) {
            configVersion = CURRENT_CONFIG_VERSION;
        }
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
