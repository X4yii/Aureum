package com.aureum;

import com.aureum.compat.IncompatibleModRegistry;
import com.aureum.gui.AureumGuiOpener;
import com.aureum.config.AureumConfig;
import com.aureum.config.HardwareAutoConfigurator;
import com.aureum.config.HardwareDetector;
import com.aureum.core.memory.OffHeapArenaManager;
import com.aureum.debug.AureumF3Overlay;
import com.aureum.features.colormaps.CustomColormapManager;
import com.aureum.features.ctm.CtmModpackConfig;
import com.aureum.features.ctm.CtmRegistry;
import com.aureum.features.customsky.CustomSkyRenderer;
import com.aureum.features.entitymodels.cem.CemRegistry;
import com.aureum.features.entitymodels.random.RandomEntitiesManager;
import com.aureum.features.zoom.ZoomController;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.IReloadableResourceManager;
import net.minecraftforge.common.MinecraftForge;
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
        acceptableRemoteVersions = "*",
        dependencies = "required-after:x4ui"
)
public final class AureumMod {
    public static final String MOD_ID = "@{MOD_ID}";
    public static final String MOD_NAME = "@{MOD_NAME}";
    public static final String VERSION = "@{MOD_VERSION}";
    public static final Logger LOGGER = LogManager.getLogger("Aureum");

    private static AureumConfig config;
    private static Path configPath;
    private static HardwareDetector.HardwareReport hardwareReport;
    private static HardwareAutoConfigurator.RuntimeSettings runtimeSettings;
    private static OffHeapArenaManager offHeapArenaManager;
    private static volatile boolean compatibilityBlocked = false;

    @Mod.EventHandler
    public void onPreInit(FMLPreInitializationEvent event) {
        Path configDir = event.getModConfigurationDirectory().toPath();
        IncompatibleModRegistry.scanAndRecordConflicts(configDir, false);
        if (IncompatibleModRegistry.hasConflicts()) {
            compatibilityBlocked = true;
            return;
        }
        configPath = configDir.resolve("aureum.cfg");
        config = AureumConfig.loadOrCreate(configPath);
        CtmModpackConfig.loadOrCreate(event.getModConfigurationDirectory().toPath().resolve("aureum_ctm.cfg"));
        MinecraftForge.EVENT_BUS.register(CtmRegistry.getInstance());
        offHeapArenaManager = new OffHeapArenaManager();
        Runtime.getRuntime().addShutdownHook(new Thread(AureumMod::closeOffHeapArenaManager, "Aureum-Shutdown"));
        LOGGER.info("Aureum pre-initialized. Config loaded from {}", configPath);
    }

    @Mod.EventHandler
    public void onInit(FMLInitializationEvent event) {
        if (compatibilityBlocked) {
            MinecraftForge.EVENT_BUS.register(new CompatScreenTrigger());
            return;
        }
        if (config == null) {
            config = AureumConfig.defaults();
        }
        ZoomController.registerKeybind();
        MinecraftForge.EVENT_BUS.register(ZoomController.getInstance());
        MinecraftForge.EVENT_BUS.register(new AureumF3Overlay());
        if (Minecraft.getMinecraft().getResourceManager() instanceof IReloadableResourceManager rrm) {
            rrm.registerReloadListener(rm -> com.aureum.core.ResourcePackScanner.invalidateCache());
            rrm.registerReloadListener(com.aureum.engine.pipeline.FastCloudRenderer.getInstance());
            rrm.registerReloadListener(CustomSkyRenderer.getInstance());
            rrm.registerReloadListener(CustomColormapManager.getInstance());
            rrm.registerReloadListener(RandomEntitiesManager.getInstance());
            rrm.registerReloadListener(CemRegistry.getInstance());
        }
        MinecraftForge.EVENT_BUS.register(new com.aureum.gui.FpsHud());
        if (IncompatibleModRegistry.hasReplacedMods()) {
            MinecraftForge.EVENT_BUS.register(new CompatScreenTrigger());
        }
    }

    private static final class CompatScreenTrigger {
        private boolean shownNotice = false;

        @net.minecraftforge.fml.common.eventhandler.SubscribeEvent
        public void onGuiOpen(net.minecraftforge.client.event.GuiOpenEvent event) {
            if (!(event.getGui() instanceof net.minecraft.client.gui.GuiMainMenu)) {
                return;
            }
            if (compatibilityBlocked) {
                net.minecraft.client.gui.GuiScreen screen = AureumGuiOpener.createCompatibilityScreen(
                        event.getGui(),
                        IncompatibleModRegistry.getDetectedIncompatible(),
                        IncompatibleModRegistry.getDetectedReplaced()
                );
                if (screen != null) {
                    event.setGui(screen);
                }
                return;
            }
            if (shownNotice) {
                return;
            }
            shownNotice = true;
            if (!getConfig().suppressReplacedModsNotice && IncompatibleModRegistry.hasReplacedMods()) {
                net.minecraft.client.gui.GuiScreen screen = AureumGuiOpener.createCompatibilityScreen(
                        event.getGui(),
                        java.util.List.of(),
                        IncompatibleModRegistry.getDetectedReplaced()
                );
                if (screen != null) {
                    event.setGui(screen);
                }
            }
        }
    }

    @Mod.EventHandler
    public void onPostInit(FMLPostInitializationEvent event) {
        if (compatibilityBlocked) {
            return;
        }
        if (hardwareReport == null) {
            inspectHardwareOnRenderThread();
        }
        CemRegistry.getInstance().ensureApplied();
    }

    public static boolean isCompatibilityBlocked() {
        return compatibilityBlocked;
    }

    public static void inspectHardwareOnRenderThread() {
        if (hardwareReport != null) {
            return;
        }
        if (config == null) {
            config = AureumConfig.defaults();
        }
        hardwareReport = HardwareDetector.detect();
        if (!config.hardwareInitialized) {
            HardwareAutoConfigurator.applyRecommended(config, hardwareReport);
            if (configPath != null) {
                config.save(configPath);
            }
        }
        runtimeSettings = HardwareAutoConfigurator.resolveRuntime(config, hardwareReport);
        LOGGER.info("Hardware detected: {} | GL {}.{} | RAM={}MB | VRAM={}MB | Cores={} | Workers={} | VRAMBudget={}MB | DynLights={}",
                hardwareReport.gpuRenderer(),
                hardwareReport.glMajor(),
                hardwareReport.glMinor(),
                hardwareReport.systemRamMb(),
                hardwareReport.detectedVramMb(),
                hardwareReport.logicalCores(),
                runtimeSettings.meshingThreads(),
                runtimeSettings.vramBudgetMb(),
                config.dynamicLightMode);
        if (!runtimeSettings.modernBackendActive()) {
            LOGGER.warn("GL 4.3+ MDI disabled (GL {}.{}, MDI={}, Storage={}, DrawParams={}); using vanilla renderer.",
                    hardwareReport.glMajor(),
                    hardwareReport.glMinor(),
                    hardwareReport.supportsMultiDrawIndirect(),
                    hardwareReport.supportsBufferStorage(),
                    hardwareReport.supportsShaderDrawParameters());
        }
    }

    public static void recalculateHardwareConfig() {
        if (config == null) {
            config = AureumConfig.defaults();
        }
        if (hardwareReport == null) {
            hardwareReport = HardwareDetector.detect();
        }
        HardwareAutoConfigurator.applyRecommended(config, hardwareReport);
        if (configPath != null) {
            config.save(configPath);
        }
        runtimeSettings = HardwareAutoConfigurator.resolveRuntime(config, hardwareReport);
    }

    public static void saveConfigAndRefreshProfile() {
        if (config != null) {
            config.sanitize();
            if (configPath != null) {
                config.save(configPath);
            }
            if (hardwareReport != null) {
                runtimeSettings = HardwareAutoConfigurator.resolveRuntime(config, hardwareReport);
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

    public static HardwareAutoConfigurator.RuntimeSettings getRuntimeSettings() {
        return runtimeSettings;
    }

    public static OffHeapArenaManager getOffHeapArenaManager() {
        return offHeapArenaManager;
    }

    public static void closeOffHeapArenaManager() {
        if (offHeapArenaManager != null) {
            offHeapArenaManager.close();
        }
    }
}
