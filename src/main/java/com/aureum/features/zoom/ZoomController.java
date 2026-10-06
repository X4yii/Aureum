package com.aureum.features.zoom;

import com.aureum.AureumMod;
import com.aureum.config.AureumConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraftforge.client.event.EntityViewRenderEvent;
import net.minecraftforge.client.event.GuiOpenEvent;
import net.minecraftforge.client.event.MouseEvent;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.lwjgl.input.Keyboard;

public final class ZoomController {
    public static final float MIN_SCROLL_DIVISOR = AureumConfig.MIN_ZOOM_DIVISOR;
    public static final float MAX_SCROLL_DIVISOR = AureumConfig.MAX_ZOOM_DIVISOR;

    private static final ZoomController INSTANCE = new ZoomController();
    private static KeyBinding zoomKey;

    private float currentDivisor = 1.0f;
    private float activeScrollDivisor = 4.0f;
    private boolean wasZoomHeld = false;
    private boolean savedSmoothCamera = false;
    private boolean hasSavedSmoothCamera = false;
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
    }

    public boolean isZoomActive() {
        return AureumMod.getConfig().enableZoom && currentDivisor > 1.02f;
    }

    public boolean shouldHideHand() {
        AureumConfig cfg = AureumMod.getConfig();
        return cfg.enableZoom && cfg.zoomHideHand && (wasZoomHeld || currentDivisor > 1.02f);
    }

    public static float clampScrollDivisor(float value) {
        if (Float.isNaN(value) || Float.isInfinite(value)) {
            return 4.0f;
        }
        return Math.max(MIN_SCROLL_DIVISOR, Math.min(MAX_SCROLL_DIVISOR, value));
    }

    public static float stepDivisor(float current, float target, boolean smooth, float dtSeconds) {
        if (!smooth) {
            return target;
        }
        float alpha = 1.0f - (float) Math.exp(-16.0 * Math.max(0.0f, Math.min(0.1f, dtSeconds)));
        float next = current + (target - current) * alpha;
        return Math.abs(target - next) < 0.005f ? target : next;
    }

    @SubscribeEvent
    public void onGuiOpen(GuiOpenEvent event) {
        if (event.getGui() != null && wasZoomHeld) {
            wasZoomHeld = false;
            restoreCameraSettings(Minecraft.getMinecraft());
        }
    }

    @SubscribeEvent
    public void onFovModifier(EntityViewRenderEvent.FOVModifier event) {
        if (com.aureum.engine.AureumWorldRenderer.getInstance().isRenderingHand()) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        AureumConfig cfg = AureumMod.getConfig();
        if (mc == null || mc.gameSettings == null) {
            return;
        }

        long now = System.nanoTime();
        float dt = lastFrameNs == 0L ? 0.016f : (now - lastFrameNs) / 1_000_000_000.0f;
        lastFrameNs = now;

        boolean held = cfg.enableZoom && zoomKey != null && zoomKey.isKeyDown() && mc.currentScreen == null;
        if (held && !wasZoomHeld) {
            activeScrollDivisor = clampScrollDivisor(cfg.zoomDivisor);
            savedSmoothCamera = mc.gameSettings.smoothCamera;
            hasSavedSmoothCamera = true;
            savedMouseSensitivity = mc.gameSettings.mouseSensitivity;
        } else if (!held && wasZoomHeld) {
            restoreCameraSettings(mc);
        }
        wasZoomHeld = held;

        if (held) {
            if (cfg.zoomCinematic) {
                mc.gameSettings.smoothCamera = true;
                if (savedMouseSensitivity >= 0.0f) {
                    mc.gameSettings.mouseSensitivity = savedMouseSensitivity;
                }
            } else {
                if (hasSavedSmoothCamera) {
                    mc.gameSettings.smoothCamera = savedSmoothCamera;
                }
                if (savedMouseSensitivity >= 0.0f) {
                    float scale = 1.0f / Math.max(1.0f, currentDivisor * 0.65f);
                    mc.gameSettings.mouseSensitivity = Math.min(savedMouseSensitivity, Math.max(0.01f, savedMouseSensitivity * scale));
                }
            }
        }

        float target = held ? activeScrollDivisor : 1.0f;
        currentDivisor = stepDivisor(currentDivisor, target, cfg.zoomSmooth, dt);
        if (currentDivisor > 1.001f && !com.aureum.engine.AureumWorldRenderer.getInstance().isRenderingHand()) {
            event.setFOV(Math.max(1.0f, event.getFOV() / currentDivisor));
        }
    }

    @SubscribeEvent
    public void onMouseInput(MouseEvent event) {
        AureumConfig cfg = AureumMod.getConfig();
        if (!cfg.enableZoom || !cfg.zoomScroll || !wasZoomHeld) {
            return;
        }
        int wheel = event.getDwheel();
        if (wheel != 0) {
            float factor = wheel > 0 ? 1.18f : (1.0f / 1.18f);
            activeScrollDivisor = clampScrollDivisor(activeScrollDivisor * factor);
            event.setCanceled(true);
        }
    }

    public void restoreOnShutdown(Minecraft mc) {
        wasZoomHeld = false;
        restoreCameraSettings(mc);
    }

    private void restoreCameraSettings(Minecraft mc) {
        if (mc == null || mc.gameSettings == null) {
            return;
        }
        if (hasSavedSmoothCamera) {
            mc.gameSettings.smoothCamera = savedSmoothCamera;
            hasSavedSmoothCamera = false;
        }
        if (savedMouseSensitivity >= 0.0f) {
            mc.gameSettings.mouseSensitivity = savedMouseSensitivity;
            savedMouseSensitivity = -1.0f;
        }
    }
}
