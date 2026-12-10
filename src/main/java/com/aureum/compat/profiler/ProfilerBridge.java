package com.aureum.compat.profiler;

import com.google.gson.JsonElement;

import java.util.Map;

public interface ProfilerBridge {
    String name();

    boolean isAvailable();

    boolean isSamplingActive();

    Object wrapMetadataProvider(Object originalProvider);

    default Map<String, JsonElement> collectMetadata() {
        return RendererMetadataCollector.collect();
    }

    default String activeSamplerSummary() {
        return "";
    }

    default String clientRenderTimingSummary() {
        return "";
    }

    default void onClientTick() {
    }
}
