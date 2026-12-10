package com.aureum.features.zoom;

import com.aureum.AureumMod;
import com.aureum.config.EngineConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraftforge.client.event.EntityViewRenderEvent;
import net.minecraftforge.client.event.GuiOpenEvent;
import net.minecraftforge.client.event.MouseEvent;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.lwjgl.input.Keyboard;

public final class ZoomController {
    private static final float KEY_REPEAT_DELAY_SEC = 0.25f;
    private static final float KEY_REPEAT_INTERVAL_SEC = 0.08f;

    private static final ZoomController INSTANCE = new ZoomController();
    private static KeyBinding zoomKey;
    private static KeyBinding zoomInKey;
    private static KeyBinding zoomOutKey;
    private static KeyBinding zoomResetKey;

    private float progress = 0.0f;
    private float easedProgress = 0.0f;
    private float currentDivisor = 1.0f;
    private float activeScrollDivisor = 4.0f;
    private float smoothedTargetDivisor = 4.0f;
    private boolean hasRememberedScroll = false;
    private boolean wasZoomActive = false;
    private boolean prevZoomKeyDown = false;
    private boolean prevResetKeyDown = false;
    private boolean toggledActive = false;
    private boolean persistentSuspended = false;
    private EngineConfig.ZoomMode lastZoomMode = null;
    private float keyInHoldSec = 0.0f;
    private float keyOutHoldSec = 0.0f;
    private boolean settingsCaptured = false;
    private boolean savedSmoothCamera = false;
    private float savedMouseSensitivity = -1.0f;
    private long lastFrameNs = 0L;

    private ZoomController() {
    }

    public static ZoomController getInstance() {
        return INSTANCE;
    }

    public static void registerKeybind() {
        if (zoomKey == null) {
            zoomKey = new KeyBinding("key.aureum.zoom", Keyboard.KEY_C, "key.categories.aureum");
            ClientRegistry.registerKeyBinding(zoomKey);
        }
        if (zoomInKey == null) {
            zoomInKey = new KeyBinding("key.aureum.zoom_in", Keyboard.KEY_NONE, "key.categories.aureum");
            ClientRegistry.registerKeyBinding(zoomInKey);
        }
        if (zoomOutKey == null) {
            zoomOutKey = new KeyBinding("key.aureum.zoom_out", Keyboard.KEY_NONE, "key.categories.aureum");
            ClientRegistry.registerKeyBinding(zoomOutKey);
        }
        if (zoomResetKey == null) {
            zoomResetKey = new KeyBinding("key.aureum.zoom_reset", Keyboard.KEY_NONE, "key.categories.aureum");
            ClientRegistry.registerKeyBinding(zoomResetKey);
        }
    }

    public boolean isZoomActive() {
        return AureumMod.getConfig().enableZoom && currentDivisor > 1.02f;
    }

    public float getEasedProgress() {
        return easedProgress;
    }

    public boolean shouldHideHand() {
        EngineConfig cfg = AureumMod.getConfig();
        return cfg.enableZoom && cfg.zoomHideHand && (wasZoomActive || currentDivisor > 1.02f);
    }

    public boolean shouldSuppressBobbing() {
        EngineConfig cfg = AureumMod.getConfig();
        return cfg.enableZoom && cfg.zoomDisableBobbing && (wasZoomActive || currentDivisor > 1.02f);
    }

    public void resetScrollToBase() {
        EngineConfig cfg = AureumMod.getConfig();
        activeScrollDivisor = ZoomMath.clampDivisor(cfg.zoomDivisor);
        hasRememberedScroll = false;
    }

    @SubscribeEvent
    public void onGuiOpen(GuiOpenEvent event) {
        if (event.getGui() != null) {
            toggledActive = false;
            prevZoomKeyDown = false;
            prevResetKeyDown = false;
            keyInHoldSec = 0.0f;
            keyOutHoldSec = 0.0f;
            wasZoomActive = false;
            progress = 0.0f;
            easedProgress = 0.0f;
            currentDivisor = 1.0f;
            restoreCameraSettings(Minecraft.getMinecraft());
        }
    }

    @SubscribeEvent
    public void onFovModifier(EntityViewRenderEvent.FOVModifier event) {
        if (com.aureum.engine.WorldRenderer.getInstance().isRenderingHand()) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        EngineConfig cfg = AureumMod.getConfig();
        if (mc == null || mc.gameSettings == null) {
            return;
        }

        long now = System.nanoTime();
        float dt = lastFrameNs == 0L ? 0.016f : (now - lastFrameNs) / 1_000_000_000.0f;
        lastFrameNs = now;

        EngineConfig.ZoomMode mode = cfg.zoomMode != null ? cfg.zoomMode : EngineConfig.ZoomMode.HOLD;
        if (mode != lastZoomMode) {
            lastZoomMode = mode;
            toggledActive = false;
            persistentSuspended = false;
        }

        boolean inGame = mc.currentScreen == null;
        boolean keyDown = cfg.enableZoom && inGame && zoomKey != null && zoomKey.isKeyDown();
        boolean risingEdge = keyDown && !prevZoomKeyDown;
        prevZoomKeyDown = keyDown;

        boolean zoomIntent;
        if (!cfg.enableZoom || !inGame) {
            zoomIntent = false;
            if (!cfg.enableZoom) {
                toggledActive = false;
                persistentSuspended = false;
            }
        } else {
            zoomIntent = switch (mode) {
                case HOLD -> keyDown;
                case TOGGLE -> {
                    if (risingEdge) {
                        toggledActive = !toggledActive;
                    }
                    yield toggledActive;
                }
                case PERSISTENT -> {
                    if (risingEdge) {
                        persistentSuspended = !persistentSuspended;
                    }
                    yield !persistentSuspended;
                }
            };
        }

        if (zoomIntent && !wasZoomActive) {
            if (!cfg.zoomRememberScroll || !hasRememberedScroll) {
                activeScrollDivisor = ZoomMath.clampDivisor(cfg.zoomDivisor);
            }
            smoothedTargetDivisor = activeScrollDivisor;
            hasRememberedScroll = true;
            if (!settingsCaptured) {
                savedSmoothCamera = mc.gameSettings.smoothCamera;
                savedMouseSensitivity = mc.gameSettings.mouseSensitivity;
                settingsCaptured = true;
            }
        } else if (!zoomIntent && wasZoomActive) {
            keyInHoldSec = 0.0f;
            keyOutHoldSec = 0.0f;
        }
        wasZoomActive = zoomIntent;

        if (zoomIntent) {
            handleAdjustmentKeybinds(cfg, dt);
        }

        smoothedTargetDivisor = ZoomMath.stepTargetDivisor(
                smoothedTargetDivisor, activeScrollDivisor, cfg.zoomTransition, cfg.zoomTransitionSpeed, dt
        );
        progress = ZoomMath.stepProgress(progress, zoomIntent, cfg.zoomTransition, cfg.zoomTransitionSpeed, dt);
        easedProgress = ZoomMath.evaluateEase(progress, cfg.zoomTransition);
        currentDivisor = ZoomMath.interpolateDivisor(easedProgress, smoothedTargetDivisor);

        if (zoomIntent || currentDivisor > 1.001f) {
            applyCameraSettings(mc, cfg);
        } else if (settingsCaptured) {
            restoreCameraSettings(mc);
        }

        if (currentDivisor > 1.001f) {
            event.setFOV(ZoomMath.computeZoomFov(event.getFOV(), currentDivisor));
        }
    }

    private void handleAdjustmentKeybinds(EngineConfig cfg, float dt) {
        boolean resetDown = zoomResetKey != null && zoomResetKey.isKeyDown();
        if (resetDown && !prevResetKeyDown) {
            activeScrollDivisor = ZoomMath.clampDivisor(cfg.zoomDivisor);
        }
        prevResetKeyDown = resetDown;

        float safeDt = ZoomMath.clampDt(dt);
        boolean inDown = zoomInKey != null && zoomInKey.isKeyDown();
        if (inDown) {
            if (keyInHoldSec == 0.0f) {
                activeScrollDivisor = ZoomMath.applyScroll(activeScrollDivisor, 1, cfg.zoomScrollStep);
            }
            keyInHoldSec += safeDt;
            while (keyInHoldSec >= KEY_REPEAT_DELAY_SEC + KEY_REPEAT_INTERVAL_SEC) {
                activeScrollDivisor = ZoomMath.applyScroll(activeScrollDivisor, 1, cfg.zoomScrollStep);
                keyInHoldSec -= KEY_REPEAT_INTERVAL_SEC;
            }
        } else {
            keyInHoldSec = 0.0f;
        }

        boolean outDown = zoomOutKey != null && zoomOutKey.isKeyDown();
        if (outDown) {
            if (keyOutHoldSec == 0.0f) {
                activeScrollDivisor = ZoomMath.applyScroll(activeScrollDivisor, -1, cfg.zoomScrollStep);
            }
            keyOutHoldSec += safeDt;
            while (keyOutHoldSec >= KEY_REPEAT_DELAY_SEC + KEY_REPEAT_INTERVAL_SEC) {
                activeScrollDivisor = ZoomMath.applyScroll(activeScrollDivisor, -1, cfg.zoomScrollStep);
                keyOutHoldSec -= KEY_REPEAT_INTERVAL_SEC;
            }
        } else {
            keyOutHoldSec = 0.0f;
        }
    }

    private void applyCameraSettings(Minecraft mc, EngineConfig cfg) {
        if (!settingsCaptured) {
            return;
        }
        EngineConfig.ZoomCinematicMode cinematic = cfg.zoomCinematicMode != null
                ? cfg.zoomCinematicMode
                : EngineConfig.ZoomCinematicMode.OFF;
        if (cinematic != EngineConfig.ZoomCinematicMode.OFF) {
            mc.gameSettings.smoothCamera = true;
        } else {
            mc.gameSettings.smoothCamera = savedSmoothCamera;
        }
        if (savedMouseSensitivity >= 0.0f) {
            mc.gameSettings.mouseSensitivity = ZoomMath.computeMouseSensitivity(
                    savedMouseSensitivity,
                    currentDivisor,
                    cfg.zoomRelativeSensitivity,
                    cinematic
            );
        }
    }

    @SubscribeEvent
    public void onMouseInput(MouseEvent event) {
        EngineConfig cfg = AureumMod.getConfig();
        if (!cfg.enableZoom || !cfg.zoomScroll || !wasZoomActive) {
            return;
        }
        int wheel = event.getDwheel();
        if (wheel != 0) {
            activeScrollDivisor = ZoomMath.applyScroll(activeScrollDivisor, wheel, cfg.zoomScrollStep);
            event.setCanceled(true);
            return;
        }
        if (event.getButton() == 2 && event.isButtonstate()) {
            Minecraft mc = Minecraft.getMinecraft();
            if (mc != null && mc.player != null && mc.player.capabilities.isCreativeMode) {
                return;
            }
            activeScrollDivisor = ZoomMath.clampDivisor(cfg.zoomDivisor);
            event.setCanceled(true);
        }
    }

    public void restoreOnShutdown(Minecraft mc) {
        wasZoomActive = false;
        toggledActive = false;
        persistentSuspended = false;
        progress = 0.0f;
        easedProgress = 0.0f;
        currentDivisor = 1.0f;
        restoreCameraSettings(mc);
    }

    private void restoreCameraSettings(Minecraft mc) {
        if (!settingsCaptured || mc == null || mc.gameSettings == null) {
            return;
        }
        mc.gameSettings.smoothCamera = savedSmoothCamera;
        if (savedMouseSensitivity >= 0.0f) {
            mc.gameSettings.mouseSensitivity = savedMouseSensitivity;
        }
        settingsCaptured = false;
        savedMouseSensitivity = -1.0f;
    }
}
