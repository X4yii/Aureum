package com.aureum.engine.backend;

public record CameraState(
        double x,
        double y,
        double z,
        float yaw,
        float pitch,
        int chunkX,
        int sectionY,
        int chunkZ
) {
}
