package com.aureum.gui.settings;

import com.aureum.gui.recommendation.OptionRecommendation;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

public record OptionDescriptor(
        SettingsCategory category,
        OptionOrigin origin,
        String section,
        String title,
        String tooltip,
        String searchText,
        ControlSpec control,
        Supplier<OptionRecommendation> recommendationSupplier
) {
    public OptionDescriptor(
            SettingsCategory category,
            OptionOrigin origin,
            String section,
            String title,
            String tooltip,
            String searchText,
            ControlSpec control
    ) {
        this(category, origin, section, title, tooltip, searchText, control, null);
    }

    public sealed interface ControlSpec permits ToggleSpec, CycleSpec, IntSliderSpec, FloatSliderSpec {
    }

    public record ToggleSpec(BooleanSupplier getter, Runnable onToggle) implements ControlSpec {
    }

    public record CycleSpec(Supplier<String> labelGetter, Runnable onCycle) implements ControlSpec {
    }

    public record IntSliderSpec(
            int min,
            int max,
            int step,
            IntSupplier getter,
            IntFunction<String> formatter,
            IntConsumer onCommit
    ) implements ControlSpec {
    }

    public record FloatSliderSpec(
            float min,
            float max,
            float step,
            Supplier<Float> getter,
            Function<Float, String> formatter,
            Consumer<Float> onCommit
    ) implements ControlSpec {
    }
}
