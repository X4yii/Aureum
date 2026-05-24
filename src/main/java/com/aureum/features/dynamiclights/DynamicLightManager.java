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

/**
 * Zero-overhead GPU dynamic light manager.
 * Evaluates a vertical capsule with a level-14 core plateau and linear 1-level-per-block decay
 * so both ground blocks and tall grass/cross vegetation match real placed torches 1:1.
 */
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

        // Anchor the viewEntity light directly to the exact frame camera origin (0 latency).
        Minecraft mc = Minecraft.getMinecraft();
        Entity viewEntity = mc != null ? mc.getRenderViewEntity() : null;
        if (viewEntity != null && !viewEntity.isDead) {
            int selfLevel = getEntityLightLevel(viewEntity);
            if (selfLevel > 0) {
                selfLightLevel = Math.max(1, Math.min(15, selfLevel));
                addLight(camX, camY + ENTITY_FEET_Y_OFFSET, camZ, selfLevel, 0.0, limit);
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

    /**
     * Evaluates the continuous torch light level [0.0 .. 15.0] at world position (sampleX, sampleY, sampleZ).
     * Uses a +-0.5 vertical capsule around (lx, ly, lz) and a 0.85 core plateau so both ground (y=64.0)
     * and tall grass tips (y=65.0) in the torch block receive the full level-14 core brightness.
     */
    public static float evalTorchSmoothLight(float sampleX, float sampleY, float sampleZ, float lx, float ly, float lz, float level) {
        return evalTorchSmoothLight(sampleX, sampleY, sampleZ, 0.0f, 1.0f, 0.0f, 0.0f, lx, ly, lz, level);
    }

    /**
     * Evaluates the continuous torch light level [0.0 .. 15.0] with surface normal and diffuse flag awareness:
     * - When diffuseFlag is below 0.5 (cross vegetation, tall grass, flowers, particles, entities): samples directly at
     *   (sampleX, sampleY, sampleZ) with no normal offset and no backface penalty.
     * - When diffuseFlag is at least 0.5 (full blocks, incomplete blocks like slabs/stairs/fences, translucent blocks, modded models):
     *   offsets 0.32 blocks along the surface normal into the adjacent air voxel and attenuates faces pointing away from the light.
     */
    public static float evalTorchSmoothLight(
            float sampleX, float sampleY, float sampleZ,
            float nx, float ny, float nz, float diffuseFlag,
            float lx, float ly, float lz, float level
    ) {
        float sx = sampleX;
        float sy = sampleY;
        float sz = sampleZ;
        float backfacePenalty = 0.0f;
        if (diffuseFlag >= 0.5f) {
            sx += nx * 0.32f;
            sy += ny * 0.32f;
            sz += nz * 0.32f;
            float toLx = lx - sampleX;
            float toLy = ly - sampleY;
            float toLz = lz - sampleZ;
            float toLenSq = toLx * toLx + toLy * toLy + toLz * toLz;
            if (toLenSq > 1e-4f) {
                float invLen = (float) (1.0 / Math.sqrt(toLenSq));
                float ndotl = (nx * toLx + ny * toLy + nz * toLz) * invLen;
                if (ndotl < 0.0f) {
                    backfacePenalty = -ndotl * 1.65f;
                }
            }
        }
        float dx = Math.abs(lx - sx);
        float dy = Math.max(0.0f, Math.abs(ly - sy) - 0.5f);
        float dz = Math.abs(lz - sz);
        float horizEuclid = (float) Math.sqrt(dx * dx + dz * dz);
        float horizManhattan = dx + dz;
        float rawDist = horizEuclid * 0.45f + horizManhattan * 0.55f + dy + backfacePenalty;
        float effectiveDist = Math.max(0.0f, rawDist - CORE_PLATEAU_RADIUS);
        return Math.max(0.0f, level - effectiveDist);
    }

    public float getContinuousLightLevelAt(double x, double y, double z) {
        return getContinuousLightLevelAt(x, y, z, null);
    }

    public float getContinuousLightLevelAt(double x, double y, double z, OpacityVolumeGrid opacityGrid) {
        if (activeCount <= 0) {
            return 0.0f;
        }
        float maxLight = 0.0f;
        for (int i = 0; i < activeCount; i++) {
            double adx = Math.abs(posX[i] - x);
            double ady = Math.abs(posY[i] - y);
            double adz = Math.abs(posZ[i] - z);
            float effectiveDist = Math.max(0.0f, (float) (adx + ady + adz) - 0.5f);
            float contrib = Math.max(0.0f, lightLevel[i] - effectiveDist);
            if (contrib <= maxLight) {
                continue;
            }
            if (opacityGrid != null) {
                int atten = opacityGrid.computeRayOpacityAttenuation(posX[i], posY[i], posZ[i], x, y, z);
                if (atten >= OpacityVolumeGrid.SOLID_OPACITY) {
                    continue;
                }
                contrib = Math.max(0.0f, contrib - atten);
                if (contrib <= maxLight) {
                    continue;
                }
            }
            maxLight = contrib;
        }
        return Math.max(0.0f, Math.min(15.0f, maxLight));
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
