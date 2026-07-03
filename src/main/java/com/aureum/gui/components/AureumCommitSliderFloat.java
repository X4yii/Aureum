package com.aureum.gui.components;

import com.x4yi.x4ui.client.gui.component.slider.GuiSliderFloat;
import com.x4yi.x4ui.common.State;

import java.util.function.Consumer;

public final class AureumCommitSliderFloat extends GuiSliderFloat {
    private final Consumer<Float> onPreview;
    private final Consumer<Float> onCommit;
    private float committedValue;

    public AureumCommitSliderFloat(
            int width,
            int height,
            State<Float> state,
            float min,
            float max,
            float step,
            Consumer<Float> onPreview,
            Consumer<Float> onCommit
    ) {
        super(0, 0, width, height, state, min, max, step);
        this.committedValue = state.get() != null ? state.get() : min;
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
        Float current = state.get();
        if (current != null && Math.abs(current - committedValue) > 1e-4f) {
            committedValue = current;
            if (onCommit != null) {
                onCommit.accept(current);
            }
        }
    }
}
