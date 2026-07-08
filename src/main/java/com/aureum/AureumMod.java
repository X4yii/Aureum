package com.aureum;

import com.aureum.compat.IncompatibleModException;
import com.aureum.compat.IncompatibleModRegistry;
import com.aureum.config.AureumConfig;
import com.aureum.config.HardwareDetector;
import com.aureum.config.ProfileManager;
import com.aureum.core.memory.OffHeapArenaManager;
import com.aureum.debug.AureumF3Overlay;
import com.aureum.engine.AureumWorldRenderer;
import com.aureum.features.zoom.ZoomController;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPostInitializationEvent;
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
    private static Path configPath;
    private static HardwareDetector.HardwareReport hardwareReport;
    private static ProfileManager.ResolvedProfile resolvedProfile;
    private static OffHeapArenaManager offHeapArenaManager;

    @Mod.EventHandler
    public void onPreInit(FMLPreInitializationEvent event) {
        if (IncompatibleModRegistry.hasConflicts()) {
            throw new IncompatibleModException(IncompatibleModRegistry.getDetectedConflicts());
        }
        configPath = event.getModConfigurationDirectory().toPath().resolve("aureum.cfg");
        config = AureumConfig.loadOrCreate(configPath);
        offHeapArenaManager = new OffHeapArenaManager();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (offHeapArenaManager != null) {
                offHeapArenaManager.close();
            }
        }, "Aureum-Shutdown"));
        LOGGER.info("Aureum pre-initialized. Config loaded from {}", configPath);
    }

    @Mod.EventHandler
    public void onInit(FMLInitializationEvent event) {
        if (config == null) {
            config = AureumConfig.defaults();
        }
        ZoomController.registerKeybind();
        MinecraftForge.EVENT_BUS.register(ZoomController.getInstance());
        MinecraftForge.EVENT_BUS.register(new AureumF3Overlay());
        if (Loader.isModLoaded("x4ui")) {
            HudBridge.register();
        }
    }

    private static final class HudBridge {
        static void register() {
            MinecraftForge.EVENT_BUS.register(new com.aureum.gui.FpsHud());
        }
    }

    @Mod.EventHandler
    public void onPostInit(FMLPostInitializationEvent event) {
        if (hardwareReport == null) {
            inspectHardwareOnRenderThread();
        }
    }

    public static void inspectHardwareOnRenderThread() {
        if (hardwareReport != null) {
            return;
        }
        if (config == null) {
            config = AureumConfig.defaults();
        }
        hardwareReport = HardwareDetector.detect();
        resolvedProfile = ProfileManager.resolve(config, hardwareReport);
        LOGGER.info("Hardware detected: {} | GL {}.{} | MDI={} | Storage={} | DrawParams={} | Profile={}",
                hardwareReport.gpuRenderer(),
                hardwareReport.glMajor(),
                hardwareReport.glMinor(),
                hardwareReport.supportsMultiDrawIndirect(),
                hardwareReport.supportsBufferStorage(),
                hardwareReport.supportsShaderDrawParameters(),
                resolvedProfile.profile());
        if (!resolvedProfile.modernBackendActive()) {
            LOGGER.warn("Aureum GL 4.5 MDI disabled (GL {}.{}, MDI={}, Storage={}, DrawParams={}); using vanilla renderer.",
                    hardwareReport.glMajor(),
                    hardwareReport.glMinor(),
                    hardwareReport.supportsMultiDrawIndirect(),
                    hardwareReport.supportsBufferStorage(),
                    hardwareReport.supportsShaderDrawParameters());
        }
    }

    public static void saveConfigAndRefreshProfile() {
        if (config != null) {
            config.sanitize();
            if (configPath != null) {
                config.save(configPath);
            }
            if (hardwareReport != null) {
                resolvedProfile = ProfileManager.resolve(config, hardwareReport);
            }
        }
    }

    public static AureumConfig getConfig() {
        if (config == null) {
            config = AureumConfig.defaults();
        }
        return config;
    }

    public static HardwareDetector.HardwareReport getHardwareReport() {
        return hardwareReport;
    }

    public static ProfileManager.ResolvedProfile getResolvedProfile() {
        return resolvedProfile;
    }

    public static OffHeapArenaManager getOffHeapArenaManager() {
        return offHeapArenaManager;
    }
}
