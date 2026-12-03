package com.aureum.core.particle;

import com.aureum.engine.WorldRenderer;
import com.aureum.engine.culling.FrustumCuller;
import com.aureum.engine.pipeline.particle.ParticleAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.Particle;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.AxisAlignedBB;

public final class ParticleCullingManager {
    private static final float PARTICLE_HALF_EXTENT = 0.75f;
    private static final double MIN_PARTICLE_DIST = 96.0;
    private static final int EMITTER_FX_LAYER = 3;

    private static int renderedCount = 0;
    private static int culledCount = 0;
    private static int lastFrameRendered = 0;
    private static int lastFrameCulled = 0;
    private static boolean cachedActive = false;
    private static FrustumCuller cachedFrustum = null;
    private static double cachedMaxDistSq = MIN_PARTICLE_DIST * MIN_PARTICLE_DIST;

    private ParticleCullingManager() {
    }

    public static void beginFrame() {
        lastFrameRendered = renderedCount;
        lastFrameCulled = culledCount;
        renderedCount = 0;
        culledCount = 0;
        WorldRenderer renderer = WorldRenderer.getInstance();
        cachedActive = renderer.isActive();
        cachedFrustum = cachedActive ? renderer.getFrustumCuller() : null;
        Minecraft mc = Minecraft.getMinecraft();
        double maxDist = computeMaxParticleDistance(mc != null && mc.gameSettings != null
                ? mc.gameSettings.renderDistanceChunks
                : 0);
        cachedMaxDistSq = maxDist * maxDist;
    }

    public static double computeMaxParticleDistance(int renderDistanceChunks) {
        return Math.max(MIN_PARTICLE_DIST, renderDistanceChunks * 12.0);
    }

    public static boolean shouldSpawn(Particle effect, Entity viewEntity) {
        if (effect == null || viewEntity == null || !cachedActive) {
            return true;
        }
        int fxLayer = effect.getFXLayer();
        if (fxLayer == EMITTER_FX_LAYER) {
            return true;
        }
        if (!(effect instanceof ParticleAccessor acc)) {
            return true;
        }
        return isWithinSpawnDistance(
                acc.aureum$getPosX(), acc.aureum$getPosY(), acc.aureum$getPosZ(),
                viewEntity.posX, viewEntity.posY, viewEntity.posZ,
                fxLayer,
                cachedMaxDistSq
        );
    }

    public static boolean isWithinSpawnDistance(
            double px, double py, double pz,
            double vx, double vy, double vz,
            int fxLayer,
            double maxDistSq
    ) {
        if (fxLayer == EMITTER_FX_LAYER) {
            return true;
        }
        double dx = px - vx;
        double dy = py - vy;
        double dz = pz - vz;
        return dx * dx + dy * dy + dz * dz <= maxDistSq;
    }

    public static boolean shouldRender(Particle particle, Entity viewEntity) {
        if (particle == null || viewEntity == null || !cachedActive || cachedFrustum == null) {
            return true;
        }
        AxisAlignedBB box = particle.getBoundingBox();
        double minX = box.minX;
        double minY = box.minY;
        double minZ = box.minZ;
        double maxX = box.maxX;
        double maxY = box.maxY;
        double maxZ = box.maxZ;
        if (particle instanceof ParticleAccessor acc) {
            double px = acc.aureum$getPosX();
            double py = acc.aureum$getPosY();
            double pz = acc.aureum$getPosZ();
            double half = Math.max(0.5, Math.abs(acc.aureum$getScale()) * 0.25);
            minX = Math.min(minX, px - half);
            minY = Math.min(minY, py - half);
            minZ = Math.min(minZ, pz - half);
            maxX = Math.max(maxX, px + half);
            maxY = Math.max(maxY, py + half);
            maxZ = Math.max(maxZ, pz + half);
        }
        boolean visible = isParticleBoxVisible(
                minX, minY, minZ,
                maxX, maxY, maxZ,
                Particle.interpPosX, Particle.interpPosY, Particle.interpPosZ,
                cachedMaxDistSq,
                cachedFrustum
        );
        if (visible) {
            renderedCount++;
        } else {
            culledCount++;
        }
        return visible;
    }

    public static boolean isParticleVisible(
            double px, double py, double pz,
            double camX, double camY, double camZ,
            FrustumCuller frustum
    ) {
        return isParticleBoxVisible(
                px - PARTICLE_HALF_EXTENT, py - PARTICLE_HALF_EXTENT, pz - PARTICLE_HALF_EXTENT,
                px + PARTICLE_HALF_EXTENT, py + PARTICLE_HALF_EXTENT, pz + PARTICLE_HALF_EXTENT,
                camX, camY, camZ,
                MIN_PARTICLE_DIST * MIN_PARTICLE_DIST,
                frustum
        );
    }

    public static boolean isParticleBoxVisible(
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ,
            double camX, double camY, double camZ,
            double maxDistSq,
            FrustumCuller frustum
    ) {
        if (frustum == null
                || !Double.isFinite(minX) || !Double.isFinite(minY) || !Double.isFinite(minZ)
                || !Double.isFinite(maxX) || !Double.isFinite(maxY) || !Double.isFinite(maxZ)
                || !Double.isFinite(camX) || !Double.isFinite(camY) || !Double.isFinite(camZ)) {
            return false;
        }
        double cx = (minX + maxX) * 0.5 - camX;
        double cy = (minY + maxY) * 0.5 - camY;
        double cz = (minZ + maxZ) * 0.5 - camZ;
        if (!(cx * cx + cy * cy + cz * cz <= maxDistSq)) {
            return false;
        }
        float margin = 0.25f;
        return frustum.isBoxVisible(
                (float) (minX - camX) - margin, (float) (minY - camY) - margin, (float) (minZ - camZ) - margin,
                (float) (maxX - camX) + margin, (float) (maxY - camY) + margin, (float) (maxZ - camZ) + margin
        );
    }

    public static int getLastFrameRendered() {
        return lastFrameRendered;
    }

    public static int getLastFrameCulled() {
        return lastFrameCulled;
    }
}
