package com.aureum.engine;

import com.aureum.AureumMod;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.DisplayMode;

public final class RendererLifecycleController {
    private static final long MONITOR_HZ_REFRESH_INTERVAL_NS = 2_000_000_000L;
    private static final int FALLBACK_MONITOR_HZ = 60;

    public enum State {
        INACTIVE,
        ACTIVE,
        RELOADING_RESOURCES,
        CIRCUIT_BREAKER_TRIPPED
    }

    private State state = State.INACTIVE;
    private boolean reloadingInProgress = false;
    private boolean pendingVanillaFallbackReload = false;
    private long lastMonitorHzQueryNs = 0L;
    private int cachedMonitorHz = FALLBACK_MONITOR_HZ;

    public State getState() {
        return state;
    }

    public boolean isActive() {
        return state == State.ACTIVE;
    }

    public boolean isHandlingRenderers() {
        return state == State.ACTIVE || state == State.RELOADING_RESOURCES;
    }

    public boolean isReloadingResources() {
        return state == State.RELOADING_RESOURCES;
    }

    public boolean isCircuitBreakerTripped() {
        return state == State.CIRCUIT_BREAKER_TRIPPED;
    }

    public void markInactive() {
        state = State.INACTIVE;
    }

    public void markActive() {
        state = State.ACTIVE;
    }

    public boolean beginResourceReloadPause() {
        if (state == State.ACTIVE) {
            state = State.RELOADING_RESOURCES;
            return true;
        }
        return false;
    }

    public void clearCircuitBreakerForReload() {
        if (state == State.CIRCUIT_BREAKER_TRIPPED) {
            state = State.INACTIVE;
        }
    }

    public boolean canStartReload() {
        return state != State.CIRCUIT_BREAKER_TRIPPED && !reloadingInProgress;
    }

    public void setReloadingInProgress(boolean reloading) {
        this.reloadingInProgress = reloading;
    }

    public void tripCircuitBreaker(String stage, Throwable t, Runnable shutdownAction) {
        if (t instanceof OutOfMemoryError oom) {
            throw oom;
        }
        AureumMod.LOGGER.error("Render failure in {} — tripping circuit breaker and falling back to vanilla renderer.", stage, t);
        try {
            if (shutdownAction != null) {
                shutdownAction.run();
            }
        } finally {
            state = State.CIRCUIT_BREAKER_TRIPPED;
            pendingVanillaFallbackReload = true;
        }
    }

    public void processPendingFallbackReload() {
        if (!pendingVanillaFallbackReload) {
            return;
        }
        pendingVanillaFallbackReload = false;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && mc.renderGlobal != null && mc.world != null && state == State.CIRCUIT_BREAKER_TRIPPED) {
            mc.renderGlobal.loadRenderers();
        }
    }

    public int resolveEffectiveFpsCap(Minecraft mc, long nowNs) {
        if (mc == null || mc.gameSettings == null) {
            return 0;
        }
        int limit = mc.getLimitFramerate();
        boolean vsync = mc.gameSettings.enableVsync;
        int monitorHz = 0;
        if (vsync) {
            if (lastMonitorHzQueryNs == 0L || nowNs - lastMonitorHzQueryNs >= MONITOR_HZ_REFRESH_INTERVAL_NS) {
                lastMonitorHzQueryNs = nowNs;
                cachedMonitorHz = queryMonitorRefreshHz();
            }
            monitorHz = cachedMonitorHz;
        }
        return FrameBudgetController.resolveEffectiveFpsCap(limit, vsync, monitorHz);
    }

    private static int queryMonitorRefreshHz() {
        try {
            DisplayMode current = Display.getDisplayMode();
            if (current != null && current.getFrequency() > 0) {
                return current.getFrequency();
            }
            DisplayMode desktop = Display.getDesktopDisplayMode();
            if (desktop != null && desktop.getFrequency() > 0) {
                return desktop.getFrequency();
            }
        } catch (Throwable ignored) {
        }
        return FALLBACK_MONITOR_HZ;
    }
}
