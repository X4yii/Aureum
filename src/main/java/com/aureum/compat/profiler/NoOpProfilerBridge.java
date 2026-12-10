package com.aureum.compat.profiler;

import com.google.gson.JsonElement;

import java.util.Collections;
import java.util.Map;

public final class NoOpProfilerBridge implements ProfilerBridge {
    public static final NoOpProfilerBridge INSTANCE = new NoOpProfilerBridge();

    private NoOpProfilerBridge() {
    }

    @Override
    public String name() {
        return "None";
    }

    @Override
    public boolean isAvailable() {
        return false;
    }

    @Override
    public boolean isSamplingActive() {
        return false;
    }

    @Override
    public Object wrapMetadataProvider(Object originalProvider) {
        return originalProvider;
    }

    @Override
    public Map<String, JsonElement> collectMetadata() {
        return Collections.emptyMap();
    }
}
