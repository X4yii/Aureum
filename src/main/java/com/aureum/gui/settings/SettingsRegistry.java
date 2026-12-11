package com.aureum.gui.settings;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public final class SettingsRegistry {
    private static final List<SettingsSectionProvider> PROVIDERS = new ArrayList<>();

    static {
        PROVIDERS.add(new VanillaSections());
        PROVIDERS.add(new QualitySections());
        PROVIDERS.add(new PerformanceSections());
        PROVIDERS.add(new ExtrasSections());
        PROVIDERS.add(new InternalsSections());
    }

    private SettingsRegistry() {
    }

    public static synchronized void registerProvider(SettingsSectionProvider provider) {
        Objects.requireNonNull(provider, "provider");
        if (!PROVIDERS.contains(provider)) {
            PROVIDERS.add(provider);
        }
    }

    public static synchronized List<OptionDescriptor> collectAll(SettingsContext ctx) {
        Objects.requireNonNull(ctx, "ctx");
        List<SettingsSectionProvider> ordered = new ArrayList<>(PROVIDERS);
        ordered.sort(Comparator
                .comparingInt((SettingsSectionProvider p) -> p.category().ordinal())
                .thenComparingInt(SettingsSectionProvider::order));
        OptionRegistrar registrar = new OptionRegistrar();
        for (SettingsSectionProvider provider : ordered) {
            provider.register(registrar, ctx);
        }
        return registrar.snapshot();
    }
}
