package com.aureum.features.entitymodels.cem.adapter;

import java.util.Collection;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class CemModelAdapterRegistry {
    private static final Map<String, CemModelAdapter> ADAPTERS = buildRegistry();

    private CemModelAdapterRegistry() {
    }

    public static void registerAdapter(CemModelAdapter adapter) {
        if (adapter != null && adapter.primaryName() != null && !adapter.primaryName().isEmpty()) {
            ADAPTERS.put(adapter.primaryName().toLowerCase(Locale.ROOT), adapter);
        }
    }

    public static CemModelAdapter getAdapter(String jemName) {
        if (jemName == null) {
            return null;
        }
        return ADAPTERS.get(jemName.toLowerCase(Locale.ROOT));
    }

    public static Collection<CemModelAdapter> getAllAdapters() {
        return Collections.unmodifiableCollection(ADAPTERS.values());
    }

    private static Map<String, CemModelAdapter> buildRegistry() {
        Map<String, CemModelAdapter> map = new ConcurrentHashMap<>();
        CemPassiveAdapters.registerAll(a -> map.put(a.primaryName().toLowerCase(Locale.ROOT), a));
        CemHostileAdapters.registerAll(a -> map.put(a.primaryName().toLowerCase(Locale.ROOT), a));
        return map;
    }
}
