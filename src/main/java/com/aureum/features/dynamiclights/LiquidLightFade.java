package com.aureum.features.dynamiclights;

import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.math.BlockPos;

public final class LiquidLightFade {
    public static final float GRACE_SEC = 0.25f;
    public static final float FADE_OUT_SEC = 0.45f;
    public static final float FADE_IN_SEC = 0.30f;
    private static final float MAX_DT_SEC = 0.1f;
    private static final int PRUNE_INTERVAL_FRAMES = 64;
    private static final int MAX_TRACKED_ENTRIES = 512;

    private final BlockPos.MutableBlockPos samplePos = new BlockPos.MutableBlockPos();
    private final Int2FloatOpenHashMap entityGrace = new Int2FloatOpenHashMap(32);
    private final Int2FloatOpenHashMap entityFactor = new Int2FloatOpenHashMap(32);
    private final Int2IntOpenHashMap entitySeenFrame = new Int2IntOpenHashMap(32);

    private float selfGrace = 0.0f;
    private float selfFactor = 1.0f;
    private long lastUpdateNs = 0L;
    private float frameDtSec = 0.016f;
    private int frameCounter = 0;

    public LiquidLightFade() {
        entityGrace.defaultReturnValue(0.0f);
        entityFactor.defaultReturnValue(1.0f);
        entitySeenFrame.defaultReturnValue(-1);
    }

    public void reset() {
        selfGrace = 0.0f;
        selfFactor = 1.0f;
        lastUpdateNs = 0L;
        frameDtSec = 0.016f;
        frameCounter = 0;
        entityGrace.clear();
        entityFactor.clear();
        entitySeenFrame.clear();
    }

    public void beginFrame(long nowNs) {
        if (lastUpdateNs == 0L) {
            frameDtSec = 0.016f;
        } else {
            long delta = nowNs - lastUpdateNs;
            frameDtSec = delta <= 0L ? 0.0f : Math.min(MAX_DT_SEC, delta * 1e-9f);
        }
        lastUpdateNs = nowNs;
        frameCounter++;
        if ((frameCounter & (PRUNE_INTERVAL_FRAMES - 1)) == 0 && entitySeenFrame.size() > 0) {
            pruneStaleEntries();
        }
    }

    public float updateSelf(boolean submerged) {
        return updateSelf(submerged, frameDtSec);
    }

    public float updateSelf(boolean submerged, float dtSec) {
        float dt = sanitizeDt(dtSec);
        if (submerged) {
            float nextGrace = selfGrace + dt;
            if (nextGrace <= GRACE_SEC) {
                selfGrace = nextGrace;
            } else {
                float fadeDt = nextGrace - GRACE_SEC;
                selfGrace = GRACE_SEC;
                selfFactor = Math.max(0.0f, selfFactor - fadeDt / FADE_OUT_SEC);
            }
        } else {
            selfGrace = Math.max(0.0f, selfGrace - dt * 2.0f);
            selfFactor = Math.min(1.0f, selfFactor + dt / FADE_IN_SEC);
        }
        return selfFactor;
    }

    public float updateEntity(int entityId, boolean submerged) {
        return updateEntity(entityId, submerged, frameDtSec);
    }

    public float updateEntity(int entityId, boolean submerged, float dtSec) {
        if (entitySeenFrame.size() >= MAX_TRACKED_ENTRIES && !entitySeenFrame.containsKey(entityId)) {
            pruneStaleEntries();
            if (entitySeenFrame.size() >= MAX_TRACKED_ENTRIES) {
                return submerged ? 0.0f : 1.0f;
            }
        }
        float dt = sanitizeDt(dtSec);
        float grace = entityGrace.get(entityId);
        float factor = entityFactor.get(entityId);
        if (submerged) {
            float nextGrace = grace + dt;
            if (nextGrace <= GRACE_SEC) {
                grace = nextGrace;
            } else {
                float fadeDt = nextGrace - GRACE_SEC;
                grace = GRACE_SEC;
                factor = Math.max(0.0f, factor - fadeDt / FADE_OUT_SEC);
            }
        } else {
            grace = Math.max(0.0f, grace - dt * 2.0f);
            factor = Math.min(1.0f, factor + dt / FADE_IN_SEC);
        }
        entityGrace.put(entityId, grace);
        entityFactor.put(entityId, factor);
        entitySeenFrame.put(entityId, frameCounter);
        return factor;
    }

    public boolean isEntitySubmergedInLiquid(WorldClient world, Entity entity, double posX, double posY, double posZ) {
        if (world == null || entity == null || !Double.isFinite(posX) || !Double.isFinite(posY) || !Double.isFinite(posZ)) {
            return false;
        }
        double sampleY;
        if (entity instanceof EntityLivingBase) {
            float eye = entity.getEyeHeight();
            double safeEye = Float.isFinite(eye) && eye > 0.0f ? eye : 1.0;
            sampleY = posY + safeEye * 0.78;
        } else {
            sampleY = posY + 0.25;
        }
        int bx = (int) Math.floor(posX);
        int by = (int) Math.floor(sampleY);
        int bz = (int) Math.floor(posZ);
        if (by < 0 || by > 255) {
            return false;
        }
        samplePos.setPos(bx, by, bz);
        if (!world.isBlockLoaded(samplePos, false)) {
            return false;
        }
        IBlockState state = world.getBlockState(samplePos);
        return state != null && state.getMaterial().isLiquid();
    }

    public static float blendLevel(int fullLevel, int liquidProofLevel, float brightnessFactor) {
        int clampedFull = Math.max(0, Math.min(15, fullLevel));
        int clampedProof = Math.max(0, Math.min(clampedFull, liquidProofLevel));
        float f = Float.isFinite(brightnessFactor) ? Math.max(0.0f, Math.min(1.0f, brightnessFactor)) : 1.0f;
        return clampedProof + (clampedFull - clampedProof) * f;
    }

    public int getTrackedEntityStateCount() {
        return entitySeenFrame.size();
    }

    public float getSelfFactor() {
        return selfFactor;
    }

    private void pruneStaleEntries() {
        var it = entitySeenFrame.int2IntEntrySet().fastIterator();
        while (it.hasNext()) {
            var entry = it.next();
            int age = frameCounter - entry.getIntValue();
            if (age > PRUNE_INTERVAL_FRAMES || age < 0) {
                int id = entry.getIntKey();
                it.remove();
                entityGrace.remove(id);
                entityFactor.remove(id);
            }
        }
    }

    private static float sanitizeDt(float dtSec) {
        if (!Float.isFinite(dtSec) || dtSec <= 0.0f) {
            return 0.0f;
        }
        return Math.min(MAX_DT_SEC, dtSec);
    }
}
