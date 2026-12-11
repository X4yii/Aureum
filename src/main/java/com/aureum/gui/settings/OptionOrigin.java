package com.aureum.gui.settings;

public enum OptionOrigin {
    VANILLA("Vanilla"),
    QUALITY("Visuals"),
    RESOURCE_PACKS("Resource Packs"),
    PERFORMANCE("Engine"),
    POWER("Power"),
    HUD("HUD"),
    ZOOM("Zoom"),
    INTERNALS("Internals");

    private final String label;

    OptionOrigin(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
