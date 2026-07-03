package com.aureum.gui.components;

import com.x4yi.x4ui.client.gui.component.slider.GuiSliderInt;
import com.x4yi.x4ui.common.State;

import java.util.Objects;
import java.util.function.IntConsumer;

public final class AureumCommitSliderInt extends GuiSliderInt {
    private final IntConsumer onPreview;
    private final IntConsumer onCommit;
    private Integer committedValue;

    public AureumCommitSliderInt(
            int width,
            int height,
            State<Integer> state,
            int min,
            int max,
            int step,
            IntConsumer onPreview,
            IntConsumer onCommit
    ) {
        super(0, 0, width, height, state, min, max, step);
        this.committedValue = state.get();
        this.onPreview = onPreview;
        this.onCommit = onCommit;
    }

    @Override
    protected void updateValueFromMouse(int mouseX, int mouseY) {
        super.updateValueFromMouse(mouseX, mouseY);
        if (onPreview != null && state.get() != null) {
            onPreview.accept(state.get());
        }
    }

    @Override
    public boolean onMouseRelease(int mouseX, int mouseY, int stateId) {
        boolean handled = super.onMouseRelease(mouseX, mouseY, stateId);
        if (handled) {
            commitIfChanged();
        }
        return handled;
    }

    public void commitIfChanged() {
        Integer current = state.get();
        if (!Objects.equals(current, committedValue)) {
            committedValue = current;
            if (onCommit != null && current != null) {
                onCommit.accept(current);
            }
        }
    }
}
