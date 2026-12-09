package com.aureum.engine;

import com.aureum.config.EngineConfig;

public final class ChunkPriorityContext {
    public static final int MAX_LUT_RADIUS = EngineConstants.MAX_RENDER_DISTANCE;
    public static final int MAX_LUT_DIST_SQ = 2 * MAX_LUT_RADIUS * MAX_LUT_RADIUS;
    private static final float[] CHUNK_SQRT_LUT = buildSqrtLut();
    private static final double INV_SECTION_SIZE = 1.0 / 16.0;

    private double camChunkPosX;
    private double camChunkPosY;
    private double camChunkPosZ;
    private int camChunkX;
    private int camSectionY;
    private int camChunkZ;
    private float lookX;
    private float lookY;
    private float lookZ;
    private float fovBias;
    private float halfFovBias;
    private float verticalWeight;
    private boolean validCamera;
    private boolean hasValidLook;

    private static float[] buildSqrtLut() {
        float[] lut = new float[MAX_LUT_DIST_SQ + 1];
        for (int i = 0; i <= MAX_LUT_DIST_SQ; i++) {
            lut[i] = (float) Math.sqrt(i);
        }
        return lut;
    }

    public static float chunkDistFromDistSq(int distSq) {
        if (distSq <= 0) {
            return 0.0f;
        }
        if (distSq <= MAX_LUT_DIST_SQ) {
            return CHUNK_SQRT_LUT[distSq];
        }
        return (float) Math.sqrt(distSq);
    }

    public void configure(
            double camX, double camY, double camZ,
            double lookX, double lookY, double lookZ,
            double fovBiasStrength,
            double verticalWeight
    ) {
        if (!Double.isFinite(camX) || !Double.isFinite(camY) || !Double.isFinite(camZ)) {
            this.validCamera = false;
            this.hasValidLook = false;
            return;
        }
        this.validCamera = true;
        this.camChunkPosX = camX * INV_SECTION_SIZE;
        this.camChunkPosY = camY * INV_SECTION_SIZE;
        this.camChunkPosZ = camZ * INV_SECTION_SIZE;
        this.camChunkX = (int) Math.floor(this.camChunkPosX);
        this.camSectionY = (int) Math.floor(this.camChunkPosY);
        this.camChunkZ = (int) Math.floor(this.camChunkPosZ);

        double vw = Double.isFinite(verticalWeight) ? verticalWeight : EngineConfig.DEFAULT_CHUNK_VERTICAL_WEIGHT;
        if (vw < EngineConfig.MIN_CHUNK_VERTICAL_WEIGHT) {
            vw = EngineConfig.MIN_CHUNK_VERTICAL_WEIGHT;
        } else if (vw > EngineConfig.MAX_CHUNK_VERTICAL_WEIGHT) {
            vw = EngineConfig.MAX_CHUNK_VERTICAL_WEIGHT;
        }
        this.verticalWeight = (float) vw;

        double bias = Double.isFinite(fovBiasStrength) ? fovBiasStrength : EngineConfig.DEFAULT_CHUNK_FOV_BIAS;
        if (bias < 0.0) {
            bias = 0.0;
        } else if (bias > EngineConfig.MAX_CHUNK_FOV_BIAS) {
            bias = EngineConfig.MAX_CHUNK_FOV_BIAS;
        }
        this.fovBias = (float) bias;
        this.halfFovBias = this.fovBias * 0.5f;

        if (this.fovBias <= 0.0f
                || !Double.isFinite(lookX) || !Double.isFinite(lookY) || !Double.isFinite(lookZ)) {
            this.hasValidLook = false;
            this.lookX = 0.0f;
            this.lookY = 0.0f;
            this.lookZ = 0.0f;
            return;
        }
        double lenSq = lookX * lookX + lookY * lookY + lookZ * lookZ;
        double len = (Double.isFinite(lenSq) && lenSq > 1e-12)
                ? Math.sqrt(lenSq)
                : Math.hypot(Math.hypot(lookX, lookZ), lookY);
        if (!Double.isFinite(len) || len < 1e-4) {
            this.hasValidLook = false;
            this.lookX = 0.0f;
            this.lookY = 0.0f;
            this.lookZ = 0.0f;
            return;
        }
        this.lookX = (float) (lookX / len);
        this.lookY = (float) (lookY / len);
        this.lookZ = (float) (lookZ / len);
        this.hasValidLook = true;
    }

    public void configureFromAngles(
            double camX, double camY, double camZ,
            float yawDeg, float pitchDeg,
            double fovBiasStrength,
            double verticalWeight
    ) {
        double yawRad = Math.toRadians(yawDeg);
        double pitchRad = Math.toRadians(pitchDeg);
        double cosPitch = Math.cos(pitchRad);
        configure(
                camX, camY, camZ,
                -Math.sin(yawRad) * cosPitch,
                -Math.sin(pitchRad),
                Math.cos(yawRad) * cosPitch,
                fovBiasStrength,
                verticalWeight
        );
    }

    public boolean isValid() {
        return validCamera;
    }

    public boolean hasValidLook() {
        return hasValidLook;
    }

    public float getLookX() {
        return lookX;
    }

    public float getLookY() {
        return lookY;
    }

    public float getLookZ() {
        return lookZ;
    }

    public float getFovBias() {
        return fovBias;
    }

    public float getVerticalWeight() {
        return verticalWeight;
    }

    public int getCamChunkX() {
        return camChunkX;
    }

    public int getCamSectionY() {
        return camSectionY;
    }

    public int getCamChunkZ() {
        return camChunkZ;
    }

    public float scoreDistanceOnly(int chunkX, int sectionY, int chunkZ) {
        if (!validCamera) {
            return Float.MAX_VALUE;
        }
        float horizDist = computeHorizChunkDist(chunkX, chunkZ);
        if (!Float.isFinite(horizDist)) {
            return Float.MAX_VALUE;
        }
        double dsyD = (sectionY + 0.5) - camChunkPosY;
        float score = horizDist + (float) (Math.abs(dsyD) * verticalWeight);
        return Float.isFinite(score) ? score : Float.MAX_VALUE;
    }

    public float scoreSection(int chunkX, int sectionY, int chunkZ) {
        if (!validCamera) {
            return Float.MAX_VALUE;
        }
        float horizDist = computeHorizChunkDist(chunkX, chunkZ);
        if (!Float.isFinite(horizDist)) {
            return Float.MAX_VALUE;
        }
        double dcxD = (chunkX + 0.5) - camChunkPosX;
        double dsyD = (sectionY + 0.5) - camChunkPosY;
        double dczD = (chunkZ + 0.5) - camChunkPosZ;
        return scoreWithPrecomputed(horizDist, dcxD, dsyD, dczD);
    }

    public float scoreSectionForColumn(
            float horizDist,
            double dcxD,
            double dczD,
            double horizDistSqD,
            double horizProjD,
            int sectionY
    ) {
        if (!validCamera) {
            return Float.MAX_VALUE;
        }
        double dsyD = (sectionY + 0.5) - camChunkPosY;
        float baseScore = horizDist + (float) (Math.abs(dsyD) * verticalWeight);
        if (!hasValidLook || halfFovBias <= 0.0f) {
            return Float.isFinite(baseScore) ? baseScore : Float.MAX_VALUE;
        }
        double realDistSqD = horizDistSqD + dsyD * dsyD;
        if (!Double.isFinite(realDistSqD)) {
            return scoreWithNormalizedFallback(baseScore, dcxD, dsyD, dczD);
        }
        if (realDistSqD < 1e-4) {
            return 0.0f;
        }
        double projD = horizProjD + dsyD * lookY;
        double signedCosSq = (projD * Math.abs(projD)) / realDistSqD;
        if (signedCosSq > 1.0) {
            signedCosSq = 1.0;
        } else if (signedCosSq < -1.0) {
            signedCosSq = -1.0;
        }
        float result = baseScore + halfFovBias * (float) (1.0 - signedCosSq);
        return Float.isFinite(result) ? result : Float.MAX_VALUE;
    }

    public double columnDeltaX(int chunkX) {
        return (chunkX + 0.5) - camChunkPosX;
    }

    public double columnDeltaZ(int chunkZ) {
        return (chunkZ + 0.5) - camChunkPosZ;
    }

    public double columnHorizProj(double dcxD, double dczD) {
        return dcxD * lookX + dczD * lookZ;
    }

    private float computeHorizChunkDist(int chunkX, int chunkZ) {
        long ox = (long) chunkX - (long) camChunkX;
        long oz = (long) chunkZ - (long) camChunkZ;
        if (Math.abs(ox) <= MAX_LUT_RADIUS && Math.abs(oz) <= MAX_LUT_RADIUS) {
            return CHUNK_SQRT_LUT[(int) (ox * ox + oz * oz)];
        }
        double dist = Math.hypot((double) ox, (double) oz);
        return Double.isFinite(dist) ? (float) dist : Float.MAX_VALUE;
    }

    private float scoreWithPrecomputed(float horizDist, double dcxD, double dsyD, double dczD) {
        float baseScore = horizDist + (float) (Math.abs(dsyD) * verticalWeight);
        if (!hasValidLook || halfFovBias <= 0.0f) {
            return Float.isFinite(baseScore) ? baseScore : Float.MAX_VALUE;
        }
        double realDistSqD = dcxD * dcxD + dsyD * dsyD + dczD * dczD;
        if (!Double.isFinite(realDistSqD)) {
            return scoreWithNormalizedFallback(baseScore, dcxD, dsyD, dczD);
        }
        if (realDistSqD < 1e-4) {
            return 0.0f;
        }
        double projD = dcxD * lookX + dsyD * lookY + dczD * lookZ;
        double signedCosSq = (projD * Math.abs(projD)) / realDistSqD;
        if (signedCosSq > 1.0) {
            signedCosSq = 1.0;
        } else if (signedCosSq < -1.0) {
            signedCosSq = -1.0;
        }
        float result = baseScore + halfFovBias * (float) (1.0 - signedCosSq);
        return Float.isFinite(result) ? result : Float.MAX_VALUE;
    }

    private float scoreWithNormalizedFallback(float baseScore, double dcxD, double dsyD, double dczD) {
        double realDist = Math.hypot(Math.hypot(dcxD, dczD), dsyD);
        if (!Double.isFinite(realDist) || realDist <= 0.0) {
            return Float.MAX_VALUE;
        }
        double dot = (dcxD / realDist) * lookX + (dsyD / realDist) * lookY + (dczD / realDist) * lookZ;
        if (!Double.isFinite(dot)) {
            return Float.isFinite(baseScore) ? baseScore : Float.MAX_VALUE;
        }
        if (dot > 1.0) {
            dot = 1.0;
        } else if (dot < -1.0) {
            dot = -1.0;
        }
        float result = baseScore + halfFovBias * (float) (1.0 - dot * Math.abs(dot));
        return Float.isFinite(result) ? result : Float.MAX_VALUE;
    }
}
