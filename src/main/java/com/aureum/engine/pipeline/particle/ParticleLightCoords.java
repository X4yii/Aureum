package com.aureum.engine.pipeline.particle;

public final class ParticleLightCoords {
    private float originFracX;
    private float originFracY;
    private float originFracZ;
    private int gridRelOriginX;
    private int gridRelOriginY;
    private int gridRelOriginZ;
    private float camRelOffsetX;
    private float camRelOffsetY;
    private float camRelOffsetZ;

    public void update(
            double particleInterpX,
            double particleInterpY,
            double particleInterpZ,
            double cameraX,
            double cameraY,
            double cameraZ,
            int gridOriginX,
            int gridOriginY,
            int gridOriginZ
    ) {
        double floorX = Math.floor(particleInterpX);
        double floorY = Math.floor(particleInterpY);
        double floorZ = Math.floor(particleInterpZ);

        this.originFracX = (float) (particleInterpX - floorX);
        this.originFracY = (float) (particleInterpY - floorY);
        this.originFracZ = (float) (particleInterpZ - floorZ);

        int originBx = (int) floorX;
        int originBy = (int) floorY;
        int originBz = (int) floorZ;

        this.gridRelOriginX = gridOriginX - originBx;
        this.gridRelOriginY = gridOriginY - originBy;
        this.gridRelOriginZ = gridOriginZ - originBz;

        this.camRelOffsetX = (float) (Math.floor(cameraX) - particleInterpX);
        this.camRelOffsetY = (float) (Math.floor(cameraY) - particleInterpY);
        this.camRelOffsetZ = (float) (Math.floor(cameraZ) - particleInterpZ);
    }

    public float getOriginFracX() {
        return originFracX;
    }

    public float getOriginFracY() {
        return originFracY;
    }

    public float getOriginFracZ() {
        return originFracZ;
    }

    public int getGridRelOriginX() {
        return gridRelOriginX;
    }

    public int getGridRelOriginY() {
        return gridRelOriginY;
    }

    public int getGridRelOriginZ() {
        return gridRelOriginZ;
    }

    public float getCamRelOffsetX() {
        return camRelOffsetX;
    }

    public float getCamRelOffsetY() {
        return camRelOffsetY;
    }

    public float getCamRelOffsetZ() {
        return camRelOffsetZ;
    }
}
