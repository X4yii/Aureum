package com.aureum.features.dynamiclights;

import com.aureum.engine.EngineConstants;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.culling.FrustumCuller;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ClassInheritanceMultiMap;
import net.minecraft.world.chunk.Chunk;

public final class DynamicLightManager {
    public static final int MAX_LIGHTS = EngineConstants.MAX_DYNAMIC_LIGHTS;
    public static final double ENTITY_FEET_Y_OFFSET = 0.5;
    public static final float CORE_PLATEAU_RADIUS = 0.85f;
    private static final float MAX_LIGHT_RADIUS = 15.5f;
    private static final double MAX_COLLECT_DIST = 96.0;
    private static final double MAX_COLLECT_DIST_SQ = MAX_COLLECT_DIST * MAX_COLLECT_DIST;
    private static final int COLLECT_CHUNK_RADIUS = (int) Math.ceil(MAX_COLLECT_DIST / EngineConstants.SECTION_SIZE);

    private final double[] posX = new double[MAX_LIGHTS];
    private final double[] posY = new double[MAX_LIGHTS];
    private final double[] posZ = new double[MAX_LIGHTS];
    private final float[] radius = new float[MAX_LIGHTS];
    private final float[] intensity = new float[MAX_LIGHTS];
    private final float[] lightLevel = new float[MAX_LIGHTS];
    private final double[] distSq = new double[MAX_LIGHTS];
    private int activeCount = 0;
    private int selfLightLevel = 0;

    public void update(WorldClient world, CameraState camera, int maxLights) {
        update(world, camera, null, maxLights, 1.0);
    }

    public void update(WorldClient world, CameraState camera, int maxLights, double partialTicks) {
        update(world, camera, null, maxLights, partialTicks);
    }

    public void update(WorldClient world, CameraState camera, FrustumCuller frustum, int maxLights, double partialTicks) {
        activeCount = 0;
        selfLightLevel = 0;
        if (world == null || camera == null || maxLights <= 0) {
            return;
        }
        int limit = Math.min(MAX_LIGHTS, maxLights);
        double camX = camera.x();
        double camY = camera.y();
        double camZ = camera.z();

        Minecraft mc = Minecraft.getMinecraft();
        Entity viewEntity = mc != null ? mc.getRenderViewEntity() : null;
        if (viewEntity != null && !viewEntity.isDead) {
            int selfLevel = getEntityLightLevel(viewEntity);
            if (selfLevel > 0) {
                selfLightLevel = Math.max(1, Math.min(15, selfLevel));
                double sx = viewEntity.lastTickPosX + (viewEntity.posX - viewEntity.lastTickPosX) * partialTicks;
                double sy = viewEntity.lastTickPosY + (viewEntity.posY - viewEntity.lastTickPosY) * partialTicks;
                double sz = viewEntity.lastTickPosZ + (viewEntity.posZ - viewEntity.lastTickPosZ) * partialTicks;
                double anchorY = DynamicLightSampler.computeSelfLightAnchorY(sy, viewEntity.getEyeHeight(), viewEntity.height);
                addLight(sx, anchorY, sz, selfLevel, 0.0, limit);
            }
        }

        int camCx = camera.chunkX();
        int camCz = camera.chunkZ();
        int minSy = Math.max(0, ((int) Math.floor(camY - MAX_COLLECT_DIST)) >> EngineConstants.SECTION_SHIFT);
        int maxSy = Math.min(EngineConstants.WORLD_SECTIONS_Y - 1, ((int) Math.floor(camY + MAX_COLLECT_DIST)) >> EngineConstants.SECTION_SHIFT);

        var provider = world.getChunkProvider();
        for (int cz = camCz - COLLECT_CHUNK_RADIUS; cz <= camCz + COLLECT_CHUNK_RADIUS; cz++) {
            for (int cx = camCx - COLLECT_CHUNK_RADIUS; cx <= camCx + COLLECT_CHUNK_RADIUS; cx++) {
                Chunk chunk = provider.getLoadedChunk(cx, cz);
                if (chunk == null || chunk.isEmpty()) {
                    continue;
                }
                ClassInheritanceMultiMap<Entity>[] lists = chunk.getEntityLists();
                for (int sy = minSy; sy <= maxSy; sy++) {
                    if (sy >= lists.length || lists[sy].isEmpty()) {
                        continue;
                    }
                    for (Entity e : lists[sy]) {
                        if (e == null || e.isDead || e == viewEntity) {
                            continue;
                        }
                        tryCollectEntityLight(e, camX, camY, camZ, frustum, partialTicks, limit);
                    }
                }
            }
        }
    }

    private void tryCollectEntityLight(
            Entity e,
            double camX, double camY, double camZ,
            FrustumCuller frustum,
            double partialTicks,
            int limit
    ) {
        int level = getEntityLightLevel(e);
        if (level <= 0) {
            return;
        }
        double ex = e.lastTickPosX + (e.posX - e.lastTickPosX) * partialTicks;
        double ey = e.lastTickPosY + (e.posY - e.lastTickPosY) * partialTicks + ENTITY_FEET_Y_OFFSET;
        double ez = e.lastTickPosZ + (e.posZ - e.lastTickPosZ) * partialTicks;
        double dx = ex - camX;
        double dy = ey - camY;
        double dz = ez - camZ;
        if (Math.abs(dx) > MAX_COLLECT_DIST || Math.abs(dy) > MAX_COLLECT_DIST || Math.abs(dz) > MAX_COLLECT_DIST) {
            return;
        }
        double d2 = dx * dx + dy * dy + dz * dz;
        if (d2 > MAX_COLLECT_DIST_SQ) {
            return;
        }
        if (!isLightInFrustum(frustum, dx, dy, dz, d2)) {
            return;
        }
        addLight(ex, ey, ez, level, d2, limit);
    }

    public static boolean isLightInFrustum(FrustumCuller frustum, double relX, double relY, double relZ, double distSq) {
        if (frustum == null || distSq <= (double) MAX_LIGHT_RADIUS * (double) MAX_LIGHT_RADIUS) {
            return true;
        }
        return frustum.isBoxVisible(
                (float) (relX - MAX_LIGHT_RADIUS), (float) (relY - MAX_LIGHT_RADIUS), (float) (relZ - MAX_LIGHT_RADIUS),
                (float) (relX + MAX_LIGHT_RADIUS), (float) (relY + MAX_LIGHT_RADIUS), (float) (relZ + MAX_LIGHT_RADIUS));
    }

    public void addLight(double x, double y, double z, int level, double distanceSq, int limit) {
        int clampedLevel = Math.max(1, Math.min(15, level));
        float rad = clampedLevel + 0.5f;
        float inten = clampedLevel / 15.0f;

        if (activeCount < limit) {
            int idx = activeCount++;
            setLightSlot(idx, x, y, z, rad, inten, clampedLevel, distanceSq);
            return;
        }

        int farthestIdx = 0;
        double farthestDist = distSq[0];
        for (int i = 1; i < activeCount; i++) {
            if (distSq[i] > farthestDist) {
                farthestDist = distSq[i];
                farthestIdx = i;
            }
        }
        if (distanceSq < farthestDist) {
            setLightSlot(farthestIdx, x, y, z, rad, inten, clampedLevel, distanceSq);
        }
    }

    private void setLightSlot(int idx, double x, double y, double z, float rad, float inten, float level, double distanceSq) {
        posX[idx] = x;
        posY[idx] = y;
        posZ[idx] = z;
        radius[idx] = rad;
        intensity[idx] = inten;
        lightLevel[idx] = level;
        distSq[idx] = distanceSq;
    }

    public static int getEntityLightLevel(Entity entity) {
        return DynamicLightRegistry.getEntityLightLevel(entity);
    }

    public static int getItemLightLevel(ItemStack stack) {
        return DynamicLightRegistry.getItemLightLevel(stack);
    }

    public int computeRegionLightMask(int regionX, int regionY, int regionZ) {
        if (activeCount <= 0) {
            return 0;
        }
        double minX = (double) (regionX * EngineConstants.REGION_BLOCKS_X);
        double minY = (double) (regionY * EngineConstants.REGION_BLOCKS_Y);
        double minZ = (double) (regionZ * EngineConstants.REGION_BLOCKS_Z);
        return computeBoxLightMask(
                minX, minY, minZ,
                minX + EngineConstants.REGION_BLOCKS_X,
                minY + EngineConstants.REGION_BLOCKS_Y,
                minZ + EngineConstants.REGION_BLOCKS_Z
        );
    }

    public int computeSectionLightMask(int originX, int originY, int originZ) {
        if (activeCount <= 0) {
            return 0;
        }
        return computeBoxLightMask(
                originX, originY, originZ,
                originX + EngineConstants.SECTION_SIZE,
                originY + EngineConstants.SECTION_SIZE,
                originZ + EngineConstants.SECTION_SIZE
        );
    }

    private int computeBoxLightMask(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        int mask = 0;
        for (int i = 0; i < activeCount; i++) {
            double lx = posX[i];
            double ly = posY[i];
            double lz = posZ[i];
            double cx = lx < minX ? minX : (lx > maxX ? maxX : lx);
            double cy = ly < minY ? minY : (ly > maxY ? maxY : ly);
            double cz = lz < minZ ? minZ : (lz > maxZ ? maxZ : lz);
            double dx = lx - cx;
            double dy = ly - cy;
            double dz = lz - cz;
            double rad = radius[i];
            if (dx * dx + dy * dy + dz * dz <= rad * rad) {
                if (i < 31) {
                    mask |= (1 << i);
                } else {
                    mask |= 0x80000000;
                }
            }
        }
        return mask;
    }

    public float getContinuousLightLevelAt(double x, double y, double z) {
        return getContinuousLightLevelAt(x, y, z, null);
    }

    public float getContinuousLightLevelAt(double x, double y, double z, OpacityVolumeGrid opacityGrid) {
        return DynamicLightSampler.evalContinuousLight(posX, posY, posZ, lightLevel, activeCount, x, y, z, opacityGrid);
    }

    public int getDynamicLightLevelAt(double x, double y, double z) {
        return Math.max(0, Math.min(15, Math.round(getContinuousLightLevelAt(x, y, z))));
    }

    public int getDynamicLightLightmapCoordAt(double x, double y, double z) {
        return getDynamicLightLightmapCoordAt(x, y, z, null, true);
    }

    public int getDynamicLightLightmapCoordAt(double x, double y, double z, OpacityVolumeGrid opacityGrid, boolean smoothLight) {
        float level = getContinuousLightLevelAt(x, y, z, opacityGrid);
        if (level <= 0.0f) {
            return 0;
        }
        if (!smoothLight) {
            int quantized = Math.max(0, Math.min(15, (int) Math.floor(level + 0.001f)));
            return quantized << 4;
        }
        return Math.max(0, Math.min(240, Math.round(level * 16.0f)));
    }

    public int getActiveCount() {
        return activeCount;
    }

    public int getSelfLightLevel() {
        return selfLightLevel;
    }

    public double getPosX(int idx) {
        return posX[idx];
    }

    public double getPosY(int idx) {
        return posY[idx];
    }

    public double getPosZ(int idx) {
        return posZ[idx];
    }

    public float getRadius(int idx) {
        return radius[idx];
    }

    public float getIntensity(int idx) {
        return intensity[idx];
    }

    public float getLightLevel(int idx) {
        return lightLevel[idx];
    }
}
