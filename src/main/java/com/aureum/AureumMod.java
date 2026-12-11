package com.aureum;

import com.aureum.compat.IncompatibleModRegistry;
import com.aureum.compat.ecosystem.EcosystemCompatRegistry;
import com.aureum.compat.profiler.ProfilerRegistry;
import com.aureum.compat.profiler.RendererMetadataCollector;
import com.aureum.config.EngineConfig;
import com.aureum.config.HardwareAutoConfigurator;
import com.aureum.config.HardwareDetector;
import com.aureum.config.UnsupportedHardwareGuard;
import com.aureum.core.memory.OffHeapArenaManager;
import com.aureum.debug.DebugOverlay;
import com.aureum.engine.WorldRenderer;
import com.aureum.engine.lighting.LightingEngineRegistry;
import com.aureum.features.colormaps.CustomColormapManager;
import com.aureum.features.ctm.CtmModpackConfig;
import com.aureum.features.ctm.CtmRegistry;
import com.aureum.features.customsky.CustomSkyRenderer;
import com.aureum.features.emissive.EmissiveTexturesManager;
import com.aureum.features.entitymodels.cem.CemRegistry;
import com.aureum.features.entitymodels.random.RandomEntitiesManager;
import com.aureum.features.fpsreducer.FpsReducerController;
import com.aureum.features.leaves.FastLeavesBackdropManager;
import com.aureum.features.water.WaterClarityController;
import com.aureum.features.zoom.ZoomController;
import com.aureum.features.zoom.ZoomVignetteRenderer;
import com.aureum.gui.GuiOpener;
import com.aureum.mixin.MixinConfigPlugin;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.IReloadableResourceManager;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPostInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Path;

@Mod(
        modid = AureumMod.MOD_ID,
        name = AureumMod.MOD_NAME,
        version = AureumMod.VERSION,
        clientSideOnly = true,
        acceptableRemoteVersions = "*",
        dependencies = "required-after:x4ui@[r1.0b8,)"
)
public final class AureumMod {
    public static final String MOD_ID = "@{MOD_ID}";
    public static final String MOD_NAME = "@{MOD_NAME}";
    public static final String VERSION = "@{MOD_VERSION}";
    public static final Logger LOGGER = LogManager.getLogger("Aureum");

    private static volatile EngineConfig config;
    private static volatile Path configPath;
    private static volatile HardwareDetector.HardwareReport hardwareReport;
    private static volatile HardwareAutoConfigurator.RuntimeSettings runtimeSettings;
    private static volatile OffHeapArenaManager offHeapArenaManager;
    private static volatile boolean compatibilityBlocked = false;

    @Mod.EventHandler
    public void onPreInit(FMLPreInitializationEvent event) {
        Path configDir = event.getModConfigurationDirectory().toPath();
        IncompatibleModRegistry.scanAndRecordConflicts(configDir, false);
        if (IncompatibleModRegistry.hasConflicts() || !MixinConfigPlugin.areMixinsEnabled()) {
            compatibilityBlocked = true;
            return;
        }
        configPath = configDir.resolve("aureum.cfg");
        config = EngineConfig.loadOrCreate(configPath);
        CtmModpackConfig.loadOrCreate(event.getModConfigurationDirectory().toPath().resolve("aureum_ctm.cfg"));
        MinecraftForge.EVENT_BUS.register(CtmRegistry.getInstance());
        MinecraftForge.EVENT_BUS.register(EmissiveTexturesManager.getInstance());
        MinecraftForge.EVENT_BUS.register(FastLeavesBackdropManager.getInstance());
        offHeapArenaManager = new OffHeapArenaManager();
        Runtime.getRuntime().addShutdownHook(new Thread(AureumMod::closeOffHeapArenaManager, "OffHeapShutdown"));
        LOGGER.info("Aureum pre-initialized. Config loaded from {}", configPath);
    }

    @Mod.EventHandler
    public void onInit(FMLInitializationEvent event) {
        GuiOpener.registerTheme();
        if (compatibilityBlocked) {
            MinecraftForge.EVENT_BUS.register(new CompatScreenTrigger());
            return;
        }
        if (config == null) {
            config = EngineConfig.defaults();
        }
        EcosystemCompatRegistry.initAll();
        LightingEngineRegistry.active();
        ProfilerRegistry.active();
        RendererMetadataCollector.setLightingEngineSupplier(LightingEngineRegistry::statusSummary);
        RendererMetadataCollector.setEcosystemSummarySupplier(EcosystemCompatRegistry::compactSummary);

        ZoomController.registerKeybind();
        FpsReducerController.registerKeybind();
        MinecraftForge.EVENT_BUS.register(ZoomController.getInstance());
        MinecraftForge.EVENT_BUS.register(new ZoomVignetteRenderer());
        MinecraftForge.EVENT_BUS.register(FpsReducerController.getInstance());
        MinecraftForge.EVENT_BUS.register(new DebugOverlay());
        MinecraftForge.EVENT_BUS.register(new ClientTickBridge());
        if (Minecraft.getMinecraft().getResourceManager() instanceof IReloadableResourceManager rrm) {
            rrm.registerReloadListener(rm -> com.aureum.core.ResourcePackScanner.invalidateCache());
            rrm.registerReloadListener(com.aureum.engine.pipeline.FastCloudRenderer.getInstance());
            rrm.registerReloadListener(CustomSkyRenderer.getInstance());
            rrm.registerReloadListener(CustomColormapManager.getInstance());
            rrm.registerReloadListener(RandomEntitiesManager.getInstance());
            rrm.registerReloadListener(CemRegistry.getInstance());
        }
        com.aureum.engine.SubsystemLifecycleManager.register(() -> com.aureum.engine.pipeline.FastCloudRenderer.getInstance().invalidate());
        com.aureum.engine.SubsystemLifecycleManager.register(() -> com.aureum.engine.pipeline.FastWeatherRenderer.getInstance().invalidate());
        com.aureum.engine.SubsystemLifecycleManager.register(() -> com.aureum.engine.pipeline.SkyCapRenderer.getInstance().destroy());
        com.aureum.engine.SubsystemLifecycleManager.register(() -> com.aureum.engine.pipeline.particle.FastParticleRenderer.getInstance().destroy());
        com.aureum.engine.SubsystemLifecycleManager.register(com.aureum.features.animations.SmartAnimationTracker::reset);
        com.aureum.engine.SubsystemLifecycleManager.register(com.aureum.core.particle.ParticleCullingManager::reset);
        com.aureum.engine.SubsystemLifecycleManager.register(() -> RandomEntitiesManager.getInstance().clearWorldCache());
        com.aureum.engine.SubsystemLifecycleManager.register(() -> CemRegistry.getInstance().clearWorldCache());
        MinecraftForge.EVENT_BUS.register(new com.aureum.gui.FpsHud());
        if (IncompatibleModRegistry.hasReplacedMods()) {
            MinecraftForge.EVENT_BUS.register(new CompatScreenTrigger());
        }
    }

    private static final class ClientTickBridge {
        @SubscribeEvent
        public void onClientTick(TickEvent.ClientTickEvent event) {
            if (event.phase == TickEvent.Phase.END) {
                WorldRenderer.getInstance().onClientTick();
                ProfilerRegistry.onClientTick();
            }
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
                net.minecraft.client.gui.GuiScreen screen = GuiOpener.createCompatibilityScreen(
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
                net.minecraft.client.gui.GuiScreen screen = GuiOpener.createCompatibilityScreen(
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
        WaterClarityController.applyLightOpacity(config);
        CemRegistry.getInstance().ensureApplied();
    }

    public static boolean isCompatibilityBlocked() {
        return compatibilityBlocked;
    }

    public static void inspectHardwareOnRenderThread() {
        if (compatibilityBlocked || hardwareReport != null) {
            return;
        }
        if (config == null) {
            config = EngineConfig.defaults();
        }
        hardwareReport = HardwareDetector.detect();
        UnsupportedHardwareGuard.enforceOrCrash(hardwareReport);
        if (!config.hardwareInitialized) {
            HardwareAutoConfigurator.applyRecommended(config, hardwareReport);
            if (configPath != null) {
                config.save(configPath);
            }
        }
        runtimeSettings = HardwareAutoConfigurator.resolveRuntime(config, hardwareReport);
        applyOffHeapRetentionBudget(runtimeSettings);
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
    }

    public static void recalculateHardwareConfig() {
        if (config == null) {
            config = EngineConfig.defaults();
        }
        if (hardwareReport == null) {
            hardwareReport = HardwareDetector.detect();
        }
        HardwareAutoConfigurator.applyRecommended(config, hardwareReport);
        if (configPath != null) {
            config.save(configPath);
        }
        runtimeSettings = HardwareAutoConfigurator.resolveRuntime(config, hardwareReport);
        applyOffHeapRetentionBudget(runtimeSettings);
    }

    public static void saveConfigAndRefreshProfile() {
        if (config != null) {
            config.sanitize();
            if (configPath != null) {
                config.saveAsync(configPath);
            }
            if (hardwareReport != null) {
                runtimeSettings = HardwareAutoConfigurator.resolveRuntime(config, hardwareReport);
        applyOffHeapRetentionBudget(runtimeSettings);
            }
        }
    }

    private static void applyOffHeapRetentionBudget(HardwareAutoConfigurator.RuntimeSettings settings) {
        if (offHeapArenaManager != null && settings != null) {
            offHeapArenaManager.setMaxRetainedBytes(
                    HardwareAutoConfigurator.resolveOffHeapRetainedBytes(settings.vramBudgetMb()));
        }
    }

    public static EngineConfig getConfig() {
        if (config == null) {
            config = EngineConfig.defaults();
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

    public static Path getConfigPath() {
        return configPath;
    }

    public static void closeOffHeapArenaManager() {
        if (offHeapArenaManager != null) {
            offHeapArenaManager.close();
        }
    }
}
