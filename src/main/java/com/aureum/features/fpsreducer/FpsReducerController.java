package com.aureum.features.fpsreducer;

import com.aureum.AureumMod;
import com.aureum.config.EngineConfig;
import com.aureum.core.FrameTimeTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.event.sound.SoundLoadEvent;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.InputEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.Display;

public final class FpsReducerController {
    public static final long MANUAL_GRACE_NS = 300_000_000L;

    private static final FpsReducerState.ReductionSnapshot DEFAULT_ACTIVE =
            new FpsReducerState.ReductionSnapshot(FpsReducerState.ACTIVE, 0, 0, 1.0f, false);

    private static final FpsReducerController INSTANCE = new FpsReducerController();
    private static KeyBinding manualReduceKey;

    private final FpsReducerAudioController audioController = new FpsReducerAudioController();
    private volatile FpsReducerState.ReductionSnapshot lastSnapshot = DEFAULT_ACTIVE;
    private boolean lastFocused = true;
    private boolean lastVisible = true;
    private long lastActivityNs = System.nanoTime();
    private boolean manualReduced = false;
    private long manualActivatedNs = 0L;
    private float lastPlayerYaw = Float.NaN;
    private float lastPlayerPitch = Float.NaN;

    private FpsReducerController() {
    }

    public static FpsReducerController getInstance() {
        return INSTANCE;
    }

    public static void registerKeybind() {
        if (manualReduceKey == null) {
            manualReduceKey = new KeyBinding("key.aureum.fps_reducer", Keyboard.KEY_NONE, "key.categories.aureum");
            ClientRegistry.registerKeyBinding(manualReduceKey);
        }
    }

    public int applyLimit(int vanillaLimit) {
        EngineConfig cfg = AureumMod.getConfig();
        if (cfg == null || !cfg.enableFpsReducer) {
            resetToActive(vanillaLimit);
            return vanillaLimit;
        }

        boolean focused;
        boolean visible;
        try {
            focused = Display.isActive();
            visible = Display.isVisible();
        } catch (Throwable ignored) {
            return vanillaLimit;
        }

        long nowNs = System.nanoTime();
        if ((!lastFocused && focused) || (!lastVisible && visible)) {
            markActivity(nowNs);
        }
        lastFocused = focused;
        lastVisible = visible;
        if (!focused || !visible) {
            lastActivityNs = nowNs;
        }

        long idleElapsedNs = (focused && visible) ? Math.max(0L, nowNs - lastActivityNs) : 0L;
        FpsReducerState.ReductionSnapshot snap = FpsReducerPolicy.evaluate(
                cfg, focused, visible, idleElapsedNs, manualReduced, vanillaLimit);
        applySnapshotTransition(snap);
        audioController.update(snap.volumeMultiplier(), currentAudioBackend());
        return snap.targetFps();
    }

    public int getActiveCap(int vanillaLimit) {
        EngineConfig cfg = AureumMod.getConfig();
        if (cfg == null || !cfg.enableFpsReducer) {
            return 0;
        }
        long idleElapsedNs = (lastFocused && lastVisible) ? Math.max(0L, System.nanoTime() - lastActivityNs) : 0L;
        FpsReducerState.ReductionSnapshot snap = FpsReducerPolicy.evaluate(
                cfg, lastFocused, lastVisible, idleElapsedNs, manualReduced, vanillaLimit);
        return snap.activeCap();
    }

    public boolean shouldPauseAnimations() {
        EngineConfig cfg = AureumMod.getConfig();
        if (cfg == null || !cfg.enableFpsReducer || !cfg.fpsReducerPauseAnimations) {
            return false;
        }
        return lastSnapshot.state().isReduced();
    }

    public FpsReducerState getCurrentState() {
        return lastSnapshot.state();
    }

    public boolean isWindowFocused() {
        return lastFocused && lastVisible;
    }

    public boolean isManualReduced() {
        return manualReduced;
    }

    public void markActivity(long nowNs) {
        lastActivityNs = nowNs;
        if (manualReduced) {
            long sinceManual = nowNs - manualActivatedNs;
            if (sinceManual >= MANUAL_GRACE_NS) {
                manualReduced = false;
            }
        }
    }

    public void toggleManualReduction(long nowNs) {
        if (manualReduced) {
            manualReduced = false;
            lastActivityNs = nowNs;
        } else {
            manualReduced = true;
            manualActivatedNs = nowNs;
        }
    }

    public void onConfigChanged() {
        EngineConfig cfg = AureumMod.getConfig();
        if (cfg == null || !cfg.enableFpsReducer) {
            resetToActive(0);
            return;
        }
        long idleElapsedNs = (lastFocused && lastVisible) ? Math.max(0L, System.nanoTime() - lastActivityNs) : 0L;
        FpsReducerState.ReductionSnapshot snap = FpsReducerPolicy.evaluate(
                cfg, lastFocused, lastVisible, idleElapsedNs, manualReduced, 0);
        applySnapshotTransition(snap);
        audioController.update(snap.volumeMultiplier(), currentAudioBackend());
    }

    public void restoreOnShutdown(Minecraft mc) {
        manualReduced = false;
        lastFocused = true;
        lastVisible = true;
        lastSnapshot = DEFAULT_ACTIVE;
        audioController.restore(FpsReducerAudioController.minecraftBackend(mc));
    }

    public void resetRuntimeState(long nowNs) {
        lastFocused = true;
        lastVisible = true;
        lastActivityNs = nowNs;
        manualReduced = false;
        manualActivatedNs = 0L;
        lastPlayerYaw = Float.NaN;
        lastPlayerPitch = Float.NaN;
        lastSnapshot = DEFAULT_ACTIVE;
        audioController.restore(null);
    }

    @SubscribeEvent
    public void onKeyInput(InputEvent.KeyInputEvent event) {
        long nowNs = System.nanoTime();
        if (manualReduceKey != null && manualReduceKey.isPressed()) {
            EngineConfig cfg = AureumMod.getConfig();
            if (cfg != null && cfg.enableFpsReducer) {
                toggleManualReduction(nowNs);
            }
            return;
        }
        markActivity(nowNs);
    }

    @SubscribeEvent
    public void onMouseInput(InputEvent.MouseInputEvent event) {
        markActivity(System.nanoTime());
    }

    @SubscribeEvent
    public void onGuiKeyInput(GuiScreenEvent.KeyboardInputEvent.Pre event) {
        markActivity(System.nanoTime());
    }

    @SubscribeEvent
    public void onGuiMouseInput(GuiScreenEvent.MouseInputEvent.Pre event) {
        markActivity(System.nanoTime());
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = safeMinecraft();
        if (mc == null) {
            return;
        }
        long nowNs = System.nanoTime();
        if (mc.player != null) {
            if (mc.player.movementInput != null
                    && (mc.player.movementInput.moveForward != 0.0f
                    || mc.player.movementInput.moveStrafe != 0.0f
                    || mc.player.movementInput.jump
                    || mc.player.movementInput.sneak)) {
                markActivity(nowNs);
            }
            float yaw = mc.player.rotationYaw;
            float pitch = mc.player.rotationPitch;
            if (Float.isFinite(lastPlayerYaw)
                    && (Math.abs(yaw - lastPlayerYaw) > 0.01f || Math.abs(pitch - lastPlayerPitch) > 0.01f)) {
                markActivity(nowNs);
            }
            lastPlayerYaw = yaw;
            lastPlayerPitch = pitch;
        } else {
            lastPlayerYaw = Float.NaN;
            lastPlayerPitch = Float.NaN;
        }
        if (mc.gameSettings != null
                && (mc.gameSettings.keyBindAttack.isKeyDown() || mc.gameSettings.keyBindUseItem.isKeyDown())) {
            markActivity(nowNs);
        }
    }

    @SubscribeEvent
    public void onSoundLoad(SoundLoadEvent event) {
        audioController.invalidateCache();
    }

    private void resetToActive(int vanillaLimit) {
        lastFocused = true;
        lastVisible = true;
        manualReduced = false;
        applySnapshotTransition(new FpsReducerState.ReductionSnapshot(FpsReducerState.ACTIVE, vanillaLimit, 0, 1.0f, false));
        audioController.restore(currentAudioBackend());
    }

    private void applySnapshotTransition(FpsReducerState.ReductionSnapshot next) {
        FpsReducerState.ReductionSnapshot prev = lastSnapshot;
        lastSnapshot = next;
        if (prev.state() != next.state() || prev.activeCap() != next.activeCap()) {
            FrameTimeTracker.getInstance().resetSamples();
        }
    }

    private static Minecraft cachedAudioMc = null;
    private static FpsReducerAudioController.VolumeBackend cachedAudioBackend = null;

    private static FpsReducerAudioController.VolumeBackend currentAudioBackend() {
        Minecraft mc = safeMinecraft();
        if (cachedAudioBackend == null || cachedAudioMc != mc) {
            cachedAudioMc = mc;
            cachedAudioBackend = FpsReducerAudioController.minecraftBackend(mc);
        }
        return cachedAudioBackend;
    }

    private static Minecraft safeMinecraft() {
        try {
            return Minecraft.getMinecraft();
        } catch (Throwable ignored) {
            return null;
        }
    }
}
