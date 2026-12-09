package com.aureum.engine;

import com.aureum.AureumMod;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

public final class SubsystemLifecycleManager {
    private static final CopyOnWriteArrayList<RenderSubsystem> SUBSYSTEMS = new CopyOnWriteArrayList<>();

    private SubsystemLifecycleManager() {
    }

    public static void register(RenderSubsystem subsystem) {
        if (subsystem != null) {
            SUBSYSTEMS.addIfAbsent(subsystem);
        }
    }

    public static void unregister(RenderSubsystem subsystem) {
        if (subsystem != null) {
            SUBSYSTEMS.remove(subsystem);
        }
    }

    public static void notifyWorldShutdown() {
        for (RenderSubsystem subsystem : SUBSYSTEMS) {
            try {
                subsystem.onWorldShutdown();
            } catch (Throwable t) {
                AureumMod.LOGGER.warn("RenderSubsystem shutdown hook failed", t);
            }
        }
    }
}
