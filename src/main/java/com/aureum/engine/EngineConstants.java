package com.aureum.engine;

/**
 * Single source of truth for world layout, region sizing, rendering limits, and frame buffering constants.
 */
public final class EngineConstants {
    public static final int SECTION_SHIFT = 4;
    public static final int SECTION_SIZE = 1 << SECTION_SHIFT;
    public static final int WORLD_SECTIONS_Y = 16;
    public static final int WORLD_HEIGHT = WORLD_SECTIONS_Y * SECTION_SIZE;

    public static final int REGION_SHIFT_X = 3;
    public static final int REGION_SHIFT_Y = 2;
    public static final int REGION_SHIFT_Z = 3;
    public static final int REGION_SIZE_X = 1 << REGION_SHIFT_X;
    public static final int REGION_SIZE_Y = 1 << REGION_SHIFT_Y;
    public static final int REGION_SIZE_Z = 1 << REGION_SHIFT_Z;
    public static final int REGION_BLOCKS_X = REGION_SIZE_X << SECTION_SHIFT;
    public static final int REGION_BLOCKS_Y = REGION_SIZE_Y << SECTION_SHIFT;
    public static final int REGION_BLOCKS_Z = REGION_SIZE_Z << SECTION_SHIFT;

    public static final int MAX_RENDER_DISTANCE = 32;
    public static final int MAX_DYNAMIC_LIGHTS = 64;
    public static final int FRAMES_IN_FLIGHT = 3;

    private EngineConstants() {
    }
}
