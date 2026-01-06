package com.aureum;

import com.aureum.config.AureumConfig;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Path;

@Mod(
        modid = AureumMod.MOD_ID,
        name = AureumMod.MOD_NAME,
        version = AureumMod.VERSION,
        clientSideOnly = true,
        acceptableRemoteVersions = "*"
)
public final class AureumMod {
    public static final String MOD_ID = "@{MOD_ID}";
    public static final String MOD_NAME = "@{MOD_NAME}";
    public static final String VERSION = "@{MOD_VERSION}";
    public static final Logger LOGGER = LogManager.getLogger("Aureum");

    private static AureumConfig config;

    @Mod.EventHandler
    public void onPreInit(FMLPreInitializationEvent event) {
        Path configPath = event.getModConfigurationDirectory().toPath().resolve("aureum.json");
        config = AureumConfig.loadOrCreate(configPath);
        LOGGER.info("Aureum pre-initialized. Config loaded from {}", configPath);
    }

    public static AureumConfig getConfig() {
        if (config == null) {
            config = AureumConfig.defaults();
        }
        return config;
    }
}
