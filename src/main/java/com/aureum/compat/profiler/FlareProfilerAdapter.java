package com.aureum.compat.profiler;

import com.aureum.AureumMod;
import com.aureum.config.EngineConfig;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.launchwrapper.Launch;
import net.minecraftforge.fml.relauncher.Side;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;

public final class FlareProfilerAdapter implements ProfilerBridge {
    private static final String FLARE_API_CLASS = "com.cleanroommc.flare.api.FlareAPI";
    private static final String FLARE_CLASS = "com.cleanroommc.flare.core.Flare";
    private static final String METADATA_PROVIDER_CLASS = "com.cleanroommc.flare.api.metadata.MetadataProvider";
    private static final String TICK_TYPE_CLASS = "com.cleanroommc.flare.api.tick.TickType";
    private static final String BLACKBOARD_KEY = "MainFlareInstance";
    private static final int TICK_POLL_INTERVAL = 10;
    private static final long TIMING_CACHE_TTL_NS = 250_000_000L;
    private static final DateTimeFormatter SNAPSHOT_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd-HH_mm_ss");

    private final Class<?> metadataProviderClass;
    private final MethodHandle getInstanceHandle;
    private final MethodHandle samplerContainerHandle;
    private final MethodHandle isSamplerActiveHandle;
    private final MethodHandle activeSamplerHandle;
    private final MethodHandle getExportPropsHandle;
    private final MethodHandle samplerModeHandle;
    private final MethodHandle samplerStartTimeHandle;
    private final MethodHandle samplerWhenCompleteHandle;
    private final MethodHandle exportPropsGetCommentHandle;
    private final MethodHandle exportPropsSetCommentHandle;
    private final MethodHandle saveDirectoryHandle;
    private final MethodHandle tickStatisticsHandle;
    private final MethodHandle tickDurationSupportedHandle;
    private final MethodHandle tickDuration10SecHandle;
    private final MethodHandle avgMeanHandle;
    private final MethodHandle avgP95Handle;
    private final MethodHandle avgMaxHandle;
    private final Object tickTypeRender;
    private final Object tickTypeAll;
    private final MethodHandle getMetadataHandle;

    private volatile Object cachedFlareInstance;
    private volatile boolean samplingQueryFailed;
    private volatile boolean tickStatsQueryFailed;
    private volatile Object observedSampler;
    private int tickCounter = 0;
    private long lastTimingRefreshNs = 0L;
    private String cachedRenderTimingSummary = "";

    private FlareProfilerAdapter(
            Class<?> metadataProviderClass,
            MethodHandle getInstanceHandle,
            MethodHandle samplerContainerHandle,
            MethodHandle isSamplerActiveHandle,
            MethodHandle activeSamplerHandle,
            MethodHandle getExportPropsHandle,
            MethodHandle samplerModeHandle,
            MethodHandle samplerStartTimeHandle,
            MethodHandle samplerWhenCompleteHandle,
            MethodHandle exportPropsGetCommentHandle,
            MethodHandle exportPropsSetCommentHandle,
            MethodHandle saveDirectoryHandle,
            MethodHandle tickStatisticsHandle,
            MethodHandle tickDurationSupportedHandle,
            MethodHandle tickDuration10SecHandle,
            MethodHandle avgMeanHandle,
            MethodHandle avgP95Handle,
            MethodHandle avgMaxHandle,
            Object tickTypeRender,
            Object tickTypeAll,
            MethodHandle getMetadataHandle
    ) {
        this.metadataProviderClass = metadataProviderClass;
        this.getInstanceHandle = getInstanceHandle;
        this.samplerContainerHandle = samplerContainerHandle;
        this.isSamplerActiveHandle = isSamplerActiveHandle;
        this.activeSamplerHandle = activeSamplerHandle;
        this.getExportPropsHandle = getExportPropsHandle;
        this.samplerModeHandle = samplerModeHandle;
        this.samplerStartTimeHandle = samplerStartTimeHandle;
        this.samplerWhenCompleteHandle = samplerWhenCompleteHandle;
        this.exportPropsGetCommentHandle = exportPropsGetCommentHandle;
        this.exportPropsSetCommentHandle = exportPropsSetCommentHandle;
        this.saveDirectoryHandle = saveDirectoryHandle;
        this.tickStatisticsHandle = tickStatisticsHandle;
        this.tickDurationSupportedHandle = tickDurationSupportedHandle;
        this.tickDuration10SecHandle = tickDuration10SecHandle;
        this.avgMeanHandle = avgMeanHandle;
        this.avgP95Handle = avgP95Handle;
        this.avgMaxHandle = avgMaxHandle;
        this.tickTypeRender = tickTypeRender;
        this.tickTypeAll = tickTypeAll;
        this.getMetadataHandle = getMetadataHandle;
    }

    public static FlareProfilerAdapter tryCreate() {
        try {
            ClassLoader cl = FlareProfilerAdapter.class.getClassLoader();
            Class<?> flareApiCls = tryLoadClass(FLARE_API_CLASS, cl);
            Class<?> flareCls = flareApiCls != null ? flareApiCls : Class.forName(FLARE_CLASS, false, cl);
            Class<?> providerCls = Class.forName(METADATA_PROVIDER_CLASS, false, cl);
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();

            MethodHandle getInstance = flareApiCls != null ? findHandle(lookup, flareApiCls, "getInstance") : null;
            Method samplerContainerMethod = flareCls.getMethod("samplerContainer");
            Class<?> containerCls = samplerContainerMethod.getReturnType();
            Method isSamplerActiveMethod = containerCls.getMethod("isSamplerActive");
            Method getMethod = providerCls.getMethod("get");

            Method activeSamplerMethod = findMethod(containerCls, "activeSampler");
            MethodHandle activeSampler = activeSamplerMethod != null ? lookup.unreflect(activeSamplerMethod) : null;
            Class<?> samplerCls = activeSamplerMethod != null ? activeSamplerMethod.getReturnType() : null;
            MethodHandle samplerMode = samplerCls != null ? findHandle(lookup, samplerCls, "mode") : null;
            MethodHandle samplerStartTime = samplerCls != null ? findHandle(lookup, samplerCls, "startTime") : null;
            MethodHandle samplerWhenComplete = samplerCls != null
                    ? findHandle(lookup, samplerCls, "whenComplete", BiConsumer.class) : null;

            Method getExportPropsMethod = findMethod(containerCls, "getExportProps");
            MethodHandle getExportProps = getExportPropsMethod != null ? lookup.unreflect(getExportPropsMethod) : null;
            Class<?> exportPropsCls = getExportPropsMethod != null ? getExportPropsMethod.getReturnType() : null;
            MethodHandle getComment = exportPropsCls != null ? findHandle(lookup, exportPropsCls, "comment") : null;
            MethodHandle setComment = exportPropsCls != null ? findHandle(lookup, exportPropsCls, "comment", String.class) : null;

            MethodHandle saveDir = findHandle(lookup, flareCls, "saveDirectory");

            Class<?> tickTypeCls = tryLoadClass(TICK_TYPE_CLASS, cl);
            Object renderEnum = findEnumConstant(tickTypeCls, "RENDER");
            Object allEnum = findEnumConstant(tickTypeCls, "ALL");
            Method tickStatsMethod = tickTypeCls != null ? findMethod(flareCls, "tickStatistics", Side.class, tickTypeCls) : null;
            MethodHandle tickStats = tickStatsMethod != null ? lookup.unreflect(tickStatsMethod) : null;
            Class<?> tickStatsCls = tickStatsMethod != null ? tickStatsMethod.getReturnType() : null;
            MethodHandle durationSupported = tickStatsCls != null ? findHandle(lookup, tickStatsCls, "isDurationSupported") : null;
            Method duration10SecMethod = tickStatsCls != null ? findMethod(tickStatsCls, "duration10Sec") : null;
            MethodHandle duration10Sec = duration10SecMethod != null ? lookup.unreflect(duration10SecMethod) : null;
            Class<?> avgCls = duration10SecMethod != null ? duration10SecMethod.getReturnType() : null;
            MethodHandle avgMean = avgCls != null ? findHandle(lookup, avgCls, "mean") : null;
            MethodHandle avgP95 = avgCls != null ? findHandle(lookup, avgCls, "percentile95th") : null;
            MethodHandle avgMax = avgCls != null ? findHandle(lookup, avgCls, "max") : null;

            return new FlareProfilerAdapter(
                    providerCls,
                    getInstance,
                    lookup.unreflect(samplerContainerMethod),
                    lookup.unreflect(isSamplerActiveMethod),
                    activeSampler,
                    getExportProps,
                    samplerMode,
                    samplerStartTime,
                    samplerWhenComplete,
                    getComment,
                    setComment,
                    saveDir,
                    tickStats,
                    durationSupported,
                    duration10Sec,
                    avgMean,
                    avgP95,
                    avgMax,
                    renderEnum,
                    allEnum,
                    lookup.unreflect(getMethod)
            );
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    public String name() {
        return "Flare";
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public boolean isSamplingActive() {
        if (samplingQueryFailed) {
            return false;
        }
        Object container = resolveSamplerContainer();
        if (container == null) {
            return false;
        }
        try {
            return (boolean) isSamplerActiveHandle.invoke(container);
        } catch (Throwable t) {
            samplingQueryFailed = true;
            AureumMod.LOGGER.debug("Flare active sampler probe disabled after failure.", t);
            return false;
        }
    }

    @Override
    public String activeSamplerSummary() {
        if (samplingQueryFailed || activeSamplerHandle == null) {
            return "";
        }
        Object container = resolveSamplerContainer();
        if (container == null) {
            return "";
        }
        try {
            Object sampler = activeSamplerHandle.invoke(container);
            if (sampler == null) {
                return "";
            }
            String mode = samplerModeHandle != null ? String.valueOf(samplerModeHandle.invoke(sampler)) : "ACTIVE";
            if (samplerStartTimeHandle != null) {
                long startMs = (long) samplerStartTimeHandle.invoke(sampler);
                if (startMs > 0L) {
                    long elapsedSec = Math.max(0L, (System.currentTimeMillis() - startMs) / 1000L);
                    return mode + " " + elapsedSec + "s";
                }
            }
            return mode;
        } catch (Throwable ignored) {
            return "";
        }
    }

    @Override
    public String clientRenderTimingSummary() {
        if (tickStatsQueryFailed || tickStatisticsHandle == null || tickTypeRender == null) {
            return "";
        }
        long now = System.nanoTime();
        if (now - lastTimingRefreshNs < TIMING_CACHE_TTL_NS) {
            return cachedRenderTimingSummary;
        }
        lastTimingRefreshNs = now;
        cachedRenderTimingSummary = queryTickTimingSummary(tickTypeRender);
        return cachedRenderTimingSummary;
    }

    @Override
    public void onClientTick() {
        if (samplingQueryFailed || activeSamplerHandle == null) {
            return;
        }
        if (++tickCounter < TICK_POLL_INTERVAL) {
            return;
        }
        tickCounter = 0;
        Object container = resolveSamplerContainer();
        if (container == null) {
            return;
        }
        try {
            Object sampler = activeSamplerHandle.invoke(container);
            if (sampler == null) {
                observedSampler = null;
                return;
            }
            if (sampler == observedSampler) {
                return;
            }
            observedSampler = sampler;
            EngineConfig cfg = AureumMod.getConfig();
            if (cfg == null || !cfg.enableFlareMetadataExport) {
                return;
            }
            enrichExportComment(container);
            attachCompletionSnapshotHook(sampler);
        } catch (Throwable t) {
            AureumMod.LOGGER.debug("Flare sampler observation skipped.", t);
        }
    }

    @Override
    public Object wrapMetadataProvider(Object originalProvider) {
        if (originalProvider == null || metadataProviderClass == null || !metadataProviderClass.isInstance(originalProvider)) {
            return originalProvider;
        }
        if (Proxy.isProxyClass(originalProvider.getClass())
                && Proxy.getInvocationHandler(originalProvider) instanceof MetadataMergerHandler) {
            return originalProvider;
        }
        try {
            return Proxy.newProxyInstance(
                    metadataProviderClass.getClassLoader(),
                    new Class<?>[]{metadataProviderClass},
                    new MetadataMergerHandler(originalProvider, getMetadataHandle)
            );
        } catch (Throwable t) {
            AureumMod.LOGGER.debug("Failed to wrap Flare MetadataProvider.", t);
            return originalProvider;
        }
    }

    private void enrichExportComment(Object container) {
        if (getExportPropsHandle == null || exportPropsGetCommentHandle == null || exportPropsSetCommentHandle == null) {
            return;
        }
        try {
            Object props = getExportPropsHandle.invoke(container);
            if (props == null) {
                return;
            }
            String existing = (String) exportPropsGetCommentHandle.invoke(props);
            if (existing != null && !existing.isBlank()) {
                return;
            }
            String comment = RendererMetadataCollector.buildCompactComment();
            if (!comment.isEmpty()) {
                exportPropsSetCommentHandle.invoke(props, comment);
            }
        } catch (Throwable ignored) {
        }
    }

    private void attachCompletionSnapshotHook(Object sampler) {
        if (samplerWhenCompleteHandle == null) {
            return;
        }
        try {
            BiConsumer<Object, Throwable> hook = (completedSampler, error) -> {
                if (error != null) {
                    return;
                }
                EngineConfig cfg = AureumMod.getConfig();
                if (cfg == null || !cfg.enableFlareMetadataExport) {
                    return;
                }
                exportCompanionSnapshotAsync();
            };
            samplerWhenCompleteHandle.invoke(sampler, hook);
        } catch (Throwable ignored) {
        }
    }

    private void exportCompanionSnapshotAsync() {
        Map<String, JsonElement> snapshot = new LinkedHashMap<>(RendererMetadataCollector.collect());
        JsonObject flareStats = collectFlareTickStatsJson();
        if (!flareStats.isEmpty()) {
            snapshot.put("FlareTimings", flareStats);
        }
        if (snapshot.isEmpty()) {
            return;
        }
        String json = RendererMetadataCollector.toPrettyJson(snapshot);
        Path targetDir = resolveSnapshotDirectory();
        Thread writer = new Thread(() -> writeSnapshotFile(targetDir, json), "Aureum-FlareSnapshot");
        writer.setDaemon(true);
        writer.start();
    }

    private JsonObject collectFlareTickStatsJson() {
        JsonObject obj = new JsonObject();
        addTickStatsEntry(obj, "clientRender10s", tickTypeRender);
        addTickStatsEntry(obj, "clientTick10s", tickTypeAll);
        return obj;
    }

    private void addTickStatsEntry(JsonObject out, String key, Object tickType) {
        if (tickStatsQueryFailed || tickStatisticsHandle == null || tickType == null
                || tickDurationSupportedHandle == null || tickDuration10SecHandle == null
                || avgMeanHandle == null || avgP95Handle == null || avgMaxHandle == null) {
            return;
        }
        Object flare = resolveFlareInstance();
        if (flare == null) {
            return;
        }
        try {
            Object stats = tickStatisticsHandle.invoke(flare, Side.CLIENT, tickType);
            if (stats == null || !(boolean) tickDurationSupportedHandle.invoke(stats)) {
                return;
            }
            Object avg = tickDuration10SecHandle.invoke(stats);
            if (avg == null) {
                return;
            }
            double mean = (double) avgMeanHandle.invoke(avg);
            double p95 = (double) avgP95Handle.invoke(avg);
            double max = (double) avgMaxHandle.invoke(avg);
            if (!Double.isFinite(mean) || mean <= 0.0) {
                return;
            }
            JsonObject entry = new JsonObject();
            entry.addProperty("meanMs", Math.round(mean * 100.0) / 100.0);
            entry.addProperty("p95Ms", Math.round(p95 * 100.0) / 100.0);
            entry.addProperty("maxMs", Math.round(max * 100.0) / 100.0);
            out.add(key, entry);
        } catch (Throwable t) {
            tickStatsQueryFailed = true;
        }
    }

    private String queryTickTimingSummary(Object tickType) {
        if (tickDurationSupportedHandle == null || tickDuration10SecHandle == null
                || avgMeanHandle == null || avgP95Handle == null) {
            return "";
        }
        Object flare = resolveFlareInstance();
        if (flare == null) {
            return "";
        }
        try {
            Object stats = tickStatisticsHandle.invoke(flare, Side.CLIENT, tickType);
            if (stats == null || !(boolean) tickDurationSupportedHandle.invoke(stats)) {
                return "";
            }
            Object avg = tickDuration10SecHandle.invoke(stats);
            if (avg == null) {
                return "";
            }
            double mean = (double) avgMeanHandle.invoke(avg);
            double p95 = (double) avgP95Handle.invoke(avg);
            if (!Double.isFinite(mean) || mean <= 0.0) {
                return "";
            }
            return String.format(Locale.ROOT, "%.1fms (P95 %.1fms)", mean, Double.isFinite(p95) ? p95 : mean);
        } catch (Throwable t) {
            tickStatsQueryFailed = true;
            return "";
        }
    }

    private Path resolveSnapshotDirectory() {
        Object flare = resolveFlareInstance();
        if (flare != null && saveDirectoryHandle != null) {
            try {
                Object dir = saveDirectoryHandle.invoke(flare);
                if (dir instanceof Path path) {
                    return path;
                }
            } catch (Throwable ignored) {
            }
        }
        Path cfg = AureumMod.getConfigPath();
        if (cfg != null && cfg.getParent() != null) {
            return cfg.getParent().resolve("flare");
        }
        return Path.of("config", "flare");
    }

    private static void writeSnapshotFile(Path dir, String json) {
        try {
            Files.createDirectories(dir);
            String fileName = "aureum-snapshot-" + LocalDateTime.now().format(SNAPSHOT_TIME_FMT) + ".json";
            Path outFile = dir.resolve(fileName);
            Files.writeString(outFile, json, StandardCharsets.UTF_8);
            AureumMod.LOGGER.info("Exported Aureum Flare companion snapshot to {}", outFile);
        } catch (Throwable t) {
            AureumMod.LOGGER.debug("Failed writing Aureum Flare companion snapshot.", t);
        }
    }

    private Object resolveSamplerContainer() {
        Object flare = resolveFlareInstance();
        if (flare == null) {
            return null;
        }
        try {
            return samplerContainerHandle.invoke(flare);
        } catch (Throwable t) {
            samplingQueryFailed = true;
            return null;
        }
    }

    private Object resolveFlareInstance() {
        Object inst = cachedFlareInstance;
        if (inst != null) {
            return inst;
        }
        if (getInstanceHandle != null) {
            try {
                Object candidate = getInstanceHandle.invoke();
                if (candidate != null) {
                    cachedFlareInstance = candidate;
                    return candidate;
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            if (Launch.blackboard != null) {
                Object candidate = Launch.blackboard.get(BLACKBOARD_KEY);
                if (candidate != null) {
                    cachedFlareInstance = candidate;
                    return candidate;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Class<?> tryLoadClass(String name, ClassLoader cl) {
        try {
            return Class.forName(name, false, cl);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Method findMethod(Class<?> cls, String name, Class<?>... params) {
        try {
            return cls.getMethod(name, params);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static MethodHandle findHandle(MethodHandles.Lookup lookup, Class<?> cls, String name, Class<?>... params) {
        try {
            return lookup.unreflect(cls.getMethod(name, params));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object findEnumConstant(Class<?> enumCls, String constantName) {
        if (enumCls == null || !enumCls.isEnum()) {
            return null;
        }
        Object[] constants = enumCls.getEnumConstants();
        if (constants == null) {
            return null;
        }
        for (Object c : constants) {
            if (constantName.equals(String.valueOf(c))) {
                return c;
            }
        }
        return null;
    }

    private static final class MetadataMergerHandler implements InvocationHandler {
        private final Object delegate;
        private final MethodHandle getHandle;

        private MetadataMergerHandler(Object delegate, MethodHandle getHandle) {
            this.delegate = delegate;
            this.getHandle = getHandle;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if ("get".equals(method.getName()) && method.getParameterCount() == 0) {
                Map<String, JsonElement> merged = new LinkedHashMap<>();
                Object base = getHandle.invoke(delegate);
                if (base instanceof Map<?, ?> map) {
                    for (Map.Entry<?, ?> entry : map.entrySet()) {
                        if (entry.getKey() instanceof String key && entry.getValue() instanceof JsonElement val) {
                            merged.put(key, val);
                        }
                    }
                }
                Map<String, JsonElement> extra = RendererMetadataCollector.collect();
                if (!extra.isEmpty()) {
                    merged.putAll(extra);
                }
                return merged;
            }
            try {
                return method.invoke(delegate, args);
            } catch (InvocationTargetException e) {
                Throwable cause = e.getCause();
                throw cause != null ? cause : e;
            }
        }
    }
}
