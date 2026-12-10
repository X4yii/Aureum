package com.aureum.features.dynamiclights;

import com.aureum.engine.EngineConstants;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.culling.FrustumCuller;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.item.ItemStack;

import java.util.Arrays;

public final class DynamicLightManager {
    public static final int MAX_LIGHTS = EngineConstants.MAX_DYNAMIC_LIGHTS;
    public static final double ENTITY_FEET_Y_OFFSET = 0.5;
    private static final int MAX_TRACKED_ENTITIES = 256;
    private static final float MAX_LIGHT_RADIUS = 15.5f;
    private static final double DIRECT_PROXIMITY_RADIUS_SQ = 6.25;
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
    private final Entity[] trackedEntities = new Entity[MAX_TRACKED_ENTITIES];
    private final int[] trackedLightLevels = new int[MAX_TRACKED_ENTITIES];
    private final int[] trackedLiquidProofLevels = new int[MAX_TRACKED_ENTITIES];
    private final LiquidLightFade liquidFade = new LiquidLightFade();
    private int trackedCount = 0;
    private WorldClient trackedWorld = null;
    private int scanTickCounter = 0;
    private boolean forceRescan = true;
    private int activeCount = 0;
    private int selfLightLevel = 0;
    private boolean lightBoundsDirty = true;
    private double allLightsMinX;
    private double allLightsMinY;
    private double allLightsMinZ;
    private double allLightsMaxX;
    private double allLightsMaxY;
    private double allLightsMaxZ;

    public void reset() {
        Arrays.fill(trackedEntities, 0, trackedCount, null);
        trackedCount = 0;
        trackedWorld = null;
        scanTickCounter = 0;
        forceRescan = true;
        activeCount = 0;
        selfLightLevel = 0;
        lightBoundsDirty = true;
        liquidFade.reset();
    }

    public void clearActiveLights() {
        activeCount = 0;
        selfLightLevel = 0;
        lightBoundsDirty = true;
        liquidFade.reset();
    }

    public void onClientTick(WorldClient world, double camX, double camY, double camZ, int scanIntervalTicks) {
        if (world == null || !Double.isFinite(camX) || !Double.isFinite(camY) || !Double.isFinite(camZ)) {
            reset();
            return;
        }
        if (world != trackedWorld) {
            Arrays.fill(trackedEntities, 0, trackedCount, null);
            trackedCount = 0;
            trackedWorld = world;
            scanTickCounter = 0;
            forceRescan = true;
        }
        int interval = Math.max(1, scanIntervalTicks);
        if (!forceRescan) {
            scanTickCounter++;
            if (scanTickCounter < interval) {
                return;
            }
        }
        scanTickCounter = 0;
        forceRescan = false;
        scanNearbyLightEntities(world, camX, camY, camZ);
    }

    public int getTrackedEntityCount() {
        return trackedCount;
    }

    public void update(WorldClient world, CameraState camera, int maxLights) {
        update(world, camera, null, maxLights, 1.0);
    }

    public void update(WorldClient world, CameraState camera, int maxLights, double partialTicks) {
        update(world, camera, null, maxLights, partialTicks);
    }

    public static int clampEntitySectionY(double worldY) {
        if (!Double.isFinite(worldY)) {
            return 0;
        }
        double floored = Math.floor(worldY / EngineConstants.SECTION_SIZE);
        if (floored <= 0.0) {
            return 0;
        }
        if (floored >= EngineConstants.WORLD_SECTIONS_Y - 1) {
            return EngineConstants.WORLD_SECTIONS_Y - 1;
        }
        return (int) floored;
    }

    public void update(WorldClient world, CameraState camera, FrustumCuller frustum, int maxLights, double partialTicks) {
        update(world, camera, frustum, maxLights, partialTicks, false);
    }

    public void update(
            WorldClient world,
            CameraState camera,
            FrustumCuller frustum,
            int maxLights,
            double partialTicks,
            boolean disableInLiquids
    ) {
        activeCount = 0;
        selfLightLevel = 0;
        lightBoundsDirty = true;
        if (world == null || camera == null || maxLights <= 0) {
            return;
        }
        int limit = Math.min(MAX_LIGHTS, maxLights);
        double camX = camera.x();
        double camY = camera.y();
        double camZ = camera.z();
        if (!Double.isFinite(camX) || !Double.isFinite(camY) || !Double.isFinite(camZ)) {
            return;
        }
        double safePartial = Double.isFinite(partialTicks)
                ? Math.max(0.0, Math.min(1.0, partialTicks))
                : 0.0;
        if (disableInLiquids) {
            liquidFade.beginFrame(System.nanoTime());
        } else {
            liquidFade.reset();
        }

        Minecraft mc = Minecraft.getMinecraft();
        Entity viewEntity = mc != null ? mc.getRenderViewEntity() : null;
        if (viewEntity != null && !viewEntity.isDead) {
            int fullSelf = getEntityLightLevel(viewEntity);
            if (fullSelf > 0) {
                double sx = viewEntity.lastTickPosX + (viewEntity.posX - viewEntity.lastTickPosX) * safePartial;
                double sy = viewEntity.lastTickPosY + (viewEntity.posY - viewEntity.lastTickPosY) * safePartial;
                double sz = viewEntity.lastTickPosZ + (viewEntity.posZ - viewEntity.lastTickPosZ) * safePartial;
                float effectiveSelf = fullSelf;
                if (disableInLiquids) {
                    int proofSelf = DynamicLightRegistry.getEntityLightLevel(viewEntity, true);
                    if (proofSelf < fullSelf) {
                        boolean submerged = liquidFade.isEntitySubmergedInLiquid(world, viewEntity, sx, sy, sz);
                        float factor = liquidFade.updateSelf(submerged);
                        effectiveSelf = LiquidLightFade.blendLevel(fullSelf, proofSelf, factor);
                    } else {
                        liquidFade.updateSelf(false);
                    }
                }
                if (effectiveSelf >= 0.25f) {
                    selfLightLevel = Math.max(1, Math.min(15, Math.round(effectiveSelf)));
                    double anchorY = DynamicLightSampler.computeSelfLightAnchorY(sy, viewEntity.getEyeHeight(), viewEntity.height);
                    addLight(sx, anchorY, sz, effectiveSelf, 0.0, limit);
                }
            } else if (disableInLiquids) {
                liquidFade.updateSelf(false);
            }
        }

        if (world != trackedWorld || forceRescan) {
            trackedWorld = world;
            scanTickCounter = 0;
            forceRescan = false;
            scanNearbyLightEntities(world, camX, camY, camZ);
        }

        for (int i = 0; i < trackedCount; i++) {
            Entity e = trackedEntities[i];
            if (e == null || e.isDead || e == viewEntity) {
                continue;
            }
            tryCollectTrackedEntityLight(
                    world, e, trackedLightLevels[i], trackedLiquidProofLevels[i],
                    camX, camY, camZ, frustum, safePartial, limit, disableInLiquids
            );
        }
    }

    private void scanNearbyLightEntities(WorldClient world, double camX, double camY, double camZ) {
        Arrays.fill(trackedEntities, 0, trackedCount, null);
        trackedCount = 0;
        var provider = world.getChunkProvider();
        if (provider == null) {
            return;
        }
        int camCx = (int) Math.floor(camX) >> 4;
        int camCz = (int) Math.floor(camZ) >> 4;
        int minSy = clampEntitySectionY(camY - MAX_COLLECT_DIST);
        int maxSy = clampEntitySectionY(camY + MAX_COLLECT_DIST);
        for (int cz = camCz - COLLECT_CHUNK_RADIUS; cz <= camCz + COLLECT_CHUNK_RADIUS; cz++) {
            for (int cx = camCx - COLLECT_CHUNK_RADIUS; cx <= camCx + COLLECT_CHUNK_RADIUS; cx++) {
                net.minecraft.world.chunk.Chunk chunk = provider.getLoadedChunk(cx, cz);
                if (chunk == null || chunk.isEmpty()) {
                    continue;
                }
                net.minecraft.util.ClassInheritanceMultiMap<Entity>[] lists = chunk.getEntityLists();
                if (lists == null || lists.length == 0) {
                    continue;
                }
                int lo = Math.min(minSy, lists.length - 1);
                int hi = Math.min(maxSy, lists.length - 1);
                for (int sy = lo; sy <= hi; sy++) {
                    var list = lists[sy];
                    if (list == null || list.isEmpty()) {
                        continue;
                    }
                    for (Entity e : list) {
                        if (e == null || e.isDead) {
                            continue;
                        }
                        double dx = e.posX - camX;
                        double dy = (e.posY + ENTITY_FEET_Y_OFFSET) - camY;
                        double dz = e.posZ - camZ;
                        if (!Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz)) {
                            continue;
                        }
                        if (Math.abs(dx) > MAX_COLLECT_DIST || Math.abs(dy) > MAX_COLLECT_DIST || Math.abs(dz) > MAX_COLLECT_DIST) {
                            continue;
                        }
                        if (dx * dx + dy * dy + dz * dz > MAX_COLLECT_DIST_SQ) {
                            continue;
                        }
                        int level = getEntityLightLevel(e);
                        if (level <= 0) {
                            continue;
                        }
                        if (trackedCount < MAX_TRACKED_ENTITIES) {
                            trackedEntities[trackedCount] = e;
                            trackedLightLevels[trackedCount] = level;
                            trackedLiquidProofLevels[trackedCount] = DynamicLightRegistry.getEntityLightLevel(e, true);
                            trackedCount++;
                        }
                    }
                }
            }
        }
    }

    private void tryCollectTrackedEntityLight(
            WorldClient world,
            Entity e,
            int level,
            int liquidProofLevel,
            double camX, double camY, double camZ,
            FrustumCuller frustum,
            double partialTicks,
            int limit,
            boolean disableInLiquids
    ) {
        double safePartial = Double.isFinite(partialTicks)
                ? Math.max(0.0, Math.min(1.0, partialTicks))
                : 0.0;
        double ex = e.lastTickPosX + (e.posX - e.lastTickPosX) * safePartial;
        double rawEy = e.lastTickPosY + (e.posY - e.lastTickPosY) * safePartial;
        double ey = rawEy + ENTITY_FEET_Y_OFFSET;
        double ez = e.lastTickPosZ + (e.posZ - e.lastTickPosZ) * safePartial;
        if (!Double.isFinite(ex) || !Double.isFinite(ey) || !Double.isFinite(ez)) {
            return;
        }
        double dx = ex - camX;
        double dy = ey - camY;
        double dz = ez - camZ;
        if (!Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz)) {
            return;
        }
        if (Math.abs(dx) > MAX_COLLECT_DIST || Math.abs(dy) > MAX_COLLECT_DIST || Math.abs(dz) > MAX_COLLECT_DIST) {
            return;
        }
        double d2 = dx * dx + dy * dy + dz * dz;
        if (!Double.isFinite(d2) || d2 > MAX_COLLECT_DIST_SQ) {
            return;
        }
        if (!isLightInFrustum(frustum, dx, dy, dz, d2)) {
            return;
        }
        float effectiveLevel = level;
        if (disableInLiquids && liquidProofLevel < level) {
            boolean submerged = liquidFade.isEntitySubmergedInLiquid(world, e, ex, rawEy, ez);
            float factor = liquidFade.updateEntity(e.getEntityId(), submerged);
            effectiveLevel = LiquidLightFade.blendLevel(level, liquidProofLevel, factor);
            if (effectiveLevel < 0.25f) {
                return;
            }
        }
        addLight(ex, ey, ez, effectiveLevel, d2, limit);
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
        addLight(x, y, z, (float) Math.max(1, Math.min(15, level)), distanceSq, limit);
    }

    public void addLight(double x, double y, double z, float level, double distanceSq, int limit) {
        int safeLimit = Math.min(MAX_LIGHTS, limit);
        if (safeLimit <= 0
                || !Double.isFinite(x)
                || !Double.isFinite(y)
                || !Double.isFinite(z)
                || !Double.isFinite(distanceSq)
                || !Float.isFinite(level)
                || level <= 0.0f) {
            return;
        }
        float clampedLevel = Math.max(0.25f, Math.min(15.0f, level));
        float rad = clampedLevel + 0.5f;
        float inten = clampedLevel / 15.0f;

        if (activeCount < safeLimit) {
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
        lightBoundsDirty = true;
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

    private void ensureLightBounds() {
        if (!lightBoundsDirty) {
            return;
        }
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < activeCount; i++) {
            double r = radius[i];
            double lx = posX[i];
            double ly = posY[i];
            double lz = posZ[i];
            if (lx - r < minX) minX = lx - r;
            if (ly - r < minY) minY = ly - r;
            if (lz - r < minZ) minZ = lz - r;
            if (lx + r > maxX) maxX = lx + r;
            if (ly + r > maxY) maxY = ly + r;
            if (lz + r > maxZ) maxZ = lz + r;
        }
        allLightsMinX = minX;
        allLightsMinY = minY;
        allLightsMinZ = minZ;
        allLightsMaxX = maxX;
        allLightsMaxY = maxY;
        allLightsMaxZ = maxZ;
        lightBoundsDirty = false;
    }

    private int computeBoxLightMask(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        ensureLightBounds();
        if (maxX < allLightsMinX || minX > allLightsMaxX
                || maxY < allLightsMinY || minY > allLightsMaxY
                || maxZ < allLightsMinZ || minZ > allLightsMaxZ) {
            return 0;
        }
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

    public int sampleDirectLightmapCoord(double x, double y, double z, boolean isHandOrSelf) {
        float maxLevel = 0.0f;
        if (isHandOrSelf && selfLightLevel > 0) {
            maxLevel = selfLightLevel;
        }
        if (activeCount > 0 && Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)) {
            for (int i = 0; i < activeCount; i++) {
                double dx = posX[i] - x;
                double dy = posY[i] - y;
                double dz = posZ[i] - z;
                double d2 = dx * dx + dy * dy + dz * dz;
                if (d2 <= DIRECT_PROXIMITY_RADIUS_SQ) {
                    float effectiveDist = Math.max(0.0f, (float) (Math.abs(dx) + Math.abs(dy) + Math.abs(dz)) - 0.5f);
                    float contrib = Math.max(0.0f, lightLevel[i] - effectiveDist);
                    if (contrib > maxLevel) {
                        maxLevel = contrib;
                    }
                }
            }
        }
        if (maxLevel <= 0.0f) {
            return 0;
        }
        return Math.min(240, Math.round(maxLevel * 16.0f));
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
