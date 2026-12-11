package com.aureum.gui.settings;

import com.aureum.gui.recommendation.OptionRecommendation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

public final class OptionRegistrar {
    private final List<OptionDescriptor> entries = new ArrayList<>();

    public void addToggle(
            SettingsCategory category,
            OptionOrigin origin,
            String section,
            String title,
            String tooltip,
            BooleanSupplier getter,
            Runnable onToggle
    ) {
        addToggle(category, origin, section, title, tooltip, getter, onToggle, null);
    }

    public void addToggle(
            SettingsCategory category,
            OptionOrigin origin,
            String section,
            String title,
            String tooltip,
            BooleanSupplier getter,
            Runnable onToggle,
            Supplier<OptionRecommendation> recommendationSupplier
    ) {
        add(category, origin, section, title, tooltip, new OptionDescriptor.ToggleSpec(getter, onToggle), recommendationSupplier);
    }

    public void addCycle(
            SettingsCategory category,
            OptionOrigin origin,
            String section,
            String title,
            String tooltip,
            Supplier<String> labelGetter,
            Runnable onCycle
    ) {
        addCycle(category, origin, section, title, tooltip, labelGetter, onCycle, null);
    }

    public void addCycle(
            SettingsCategory category,
            OptionOrigin origin,
            String section,
            String title,
            String tooltip,
            Supplier<String> labelGetter,
            Runnable onCycle,
            Supplier<OptionRecommendation> recommendationSupplier
    ) {
        add(category, origin, section, title, tooltip, new OptionDescriptor.CycleSpec(labelGetter, onCycle), recommendationSupplier);
    }

    public <E extends Enum<E>> void addEnumCycle(
            SettingsCategory category,
            OptionOrigin origin,
            String section,
            String title,
            String tooltip,
            Class<E> enumType,
            E fallback,
            Supplier<E> getter,
            Consumer<E> setter,
            Function<E, String> labelFormatter
    ) {
        addEnumCycle(category, origin, section, title, tooltip, enumType, fallback, getter, setter, labelFormatter, null);
    }

    public <E extends Enum<E>> void addEnumCycle(
            SettingsCategory category,
            OptionOrigin origin,
            String section,
            String title,
            String tooltip,
            Class<E> enumType,
            E fallback,
            Supplier<E> getter,
            Consumer<E> setter,
            Function<E, String> labelFormatter,
            Supplier<OptionRecommendation> recommendationSupplier
    ) {
        E[] constants = Objects.requireNonNull(enumType, "enumType").getEnumConstants();
        E safeFallback = fallback != null ? fallback : constants[0];
        add(
                category, origin, section, title, tooltip,
                new OptionDescriptor.CycleSpec(
                        () -> {
                            E current = getter.get();
                            E resolved = current != null ? current : safeFallback;
                            return labelFormatter != null ? labelFormatter.apply(resolved) : resolved.name();
                        },
                        () -> {
                            E current = getter.get();
                            E resolved = current != null ? current : safeFallback;
                            E next = constants[(resolved.ordinal() + 1) % constants.length];
                            setter.accept(next);
                        }
                ),
                recommendationSupplier
        );
    }

    public void addIntSlider(
            SettingsCategory category,
            OptionOrigin origin,
            String section,
            String title,
            String tooltip,
            int min,
            int max,
            int step,
            IntSupplier getter,
            IntFunction<String> formatter,
            IntConsumer onCommit
    ) {
        addIntSlider(category, origin, section, title, tooltip, min, max, step, getter, formatter, onCommit, null);
    }

    public void addIntSlider(
            SettingsCategory category,
            OptionOrigin origin,
            String section,
            String title,
            String tooltip,
            int min,
            int max,
            int step,
            IntSupplier getter,
            IntFunction<String> formatter,
            IntConsumer onCommit,
            Supplier<OptionRecommendation> recommendationSupplier
    ) {
        add(category, origin, section, title, tooltip,
                new OptionDescriptor.IntSliderSpec(min, max, step, getter, formatter, onCommit),
                recommendationSupplier);
    }

    public void addFloatSlider(
            SettingsCategory category,
            OptionOrigin origin,
            String section,
            String title,
            String tooltip,
            float min,
            float max,
            float step,
            Supplier<Float> getter,
            Function<Float, String> formatter,
            Consumer<Float> onCommit
    ) {
        addFloatSlider(category, origin, section, title, tooltip, min, max, step, getter, formatter, onCommit, null);
    }

    public void addFloatSlider(
            SettingsCategory category,
            OptionOrigin origin,
            String section,
            String title,
            String tooltip,
            float min,
            float max,
            float step,
            Supplier<Float> getter,
            Function<Float, String> formatter,
            Consumer<Float> onCommit,
            Supplier<OptionRecommendation> recommendationSupplier
    ) {
        add(category, origin, section, title, tooltip,
                new OptionDescriptor.FloatSliderSpec(min, max, step, getter, formatter, onCommit),
                recommendationSupplier);
    }

    private void add(
            SettingsCategory category,
            OptionOrigin origin,
            String section,
            String title,
            String tooltip,
            OptionDescriptor.ControlSpec control,
            Supplier<OptionRecommendation> recommendationSupplier
    ) {
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(section, "section");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(tooltip, "tooltip");
        Objects.requireNonNull(control, "control");
        String searchText = (category.label() + " " + origin.label() + " " + section + " " + title + " " + tooltip)
                .toLowerCase(Locale.ROOT);
        entries.add(new OptionDescriptor(category, origin, section, title, tooltip, searchText, control, recommendationSupplier));
    }

    public List<OptionDescriptor> snapshot() {
        return Collections.unmodifiableList(new ArrayList<>(entries));
    }
}
