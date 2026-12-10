package com.aureum.engine.lighting;

public interface MeshLightContext extends AutoCloseable {
    MeshLightContext NO_OP = new MeshLightContext() {
        @Override
        public boolean hasPerVertexShading() {
            return false;
        }

        @Override
        public boolean hasDynamicSurfaceLight() {
            return false;
        }

        @Override
        public boolean hasRgbTint() {
            return false;
        }

        @Override
        public int baseX() {
            return 0;
        }

        @Override
        public int baseY() {
            return 0;
        }

        @Override
        public int baseZ() {
            return 0;
        }

        @Override
        public float sampleSurfaceLight(double wx, double wy, double wz, int nx, int ny, int nz, float[] scratch4) {
            return 0.0f;
        }

        @Override
        public int tintVertexAbgr(int materialAbgr, double wx, double wy, double wz, float[] surfaceLight4, int blockLight255, int skyLight255) {
            return materialAbgr;
        }

        @Override
        public void close() {
        }
    };

    boolean hasPerVertexShading();

    boolean hasDynamicSurfaceLight();

    boolean hasRgbTint();

    int baseX();

    int baseY();

    int baseZ();

    float sampleSurfaceLight(double wx, double wy, double wz, int nx, int ny, int nz, float[] scratch4);

    int tintVertexAbgr(int materialAbgr, double wx, double wy, double wz, float[] surfaceLight4, int blockLight255, int skyLight255);

    @Override
    void close();
}
