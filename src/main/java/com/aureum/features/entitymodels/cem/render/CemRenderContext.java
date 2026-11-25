package com.aureum.features.entitymodels.cem.render;

import com.aureum.core.FrameTimeTracker;
import com.aureum.features.entitymodels.cem.expr.CemParamSource;
import com.aureum.features.entitymodels.cem.expr.CemRenderParam;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.ResourceLocation;

public final class CemRenderContext implements CemParamSource {
    private static final int MAX_DEPTH = 16;
    private static final CemRenderContext INSTANCE = new CemRenderContext();

    private static final class Frame {
        EntityLivingBase entity;
        float limbSwing;
        float limbSwingAmount;
        float ageInTicks;
        float headYaw;
        float headPitch;
        float scaleFactor = 0.0625f;
        float partialTicks;
        boolean adHoc;
        ResourceLocation lastBoundTexture;

        void reset() {
            entity = null;
            limbSwing = 0.0f;
            limbSwingAmount = 0.0f;
            ageInTicks = 0.0f;
            headYaw = 0.0f;
            headPitch = 0.0f;
            scaleFactor = 0.0625f;
            partialTicks = 0.0f;
            adHoc = false;
            lastBoundTexture = null;
        }
    }

    private final Frame[] stack = new Frame[MAX_DEPTH];
    private int depth = -1;
    private int overflowDepth = 0;
    private long passToken = 0L;

    private CemRenderContext() {
        for (int i = 0; i < MAX_DEPTH; i++) {
            stack[i] = new Frame();
        }
    }

    public static CemRenderContext getCurrent() {
        return INSTANCE;
    }

    public static void pushRender(EntityLivingBase entity, float partialTicks) {
        if (INSTANCE.depth + 1 < MAX_DEPTH) {
            INSTANCE.depth++;
            Frame f = INSTANCE.stack[INSTANCE.depth];
            f.reset();
            f.entity = entity;
            f.partialTicks = partialTicks;
        } else {
            INSTANCE.overflowDepth++;
        }
    }

    public static void updateRenderParams(
            EntityLivingBase entity,
            float limbSwing,
            float limbSwingAmount,
            float ageInTicks,
            float headYaw,
            float headPitch,
            float scaleFactor,
            float partialTicks
    ) {
        if (INSTANCE.overflowDepth > 0) {
            return;
        }
        if (INSTANCE.depth < 0) {
            INSTANCE.depth = 0;
            INSTANCE.stack[0].reset();
            INSTANCE.stack[0].adHoc = true;
        }
        Frame f = INSTANCE.stack[INSTANCE.depth];
        f.entity = entity;
        f.limbSwing = limbSwing;
        f.limbSwingAmount = limbSwingAmount;
        f.ageInTicks = ageInTicks;
        f.headYaw = headYaw;
        f.headPitch = headPitch;
        f.scaleFactor = scaleFactor;
        if (partialTicks >= 0.0f) {
            f.partialTicks = partialTicks;
        }
        INSTANCE.passToken++;
        if (INSTANCE.passToken == 0L) {
            INSTANCE.passToken = 1L;
        }
    }

    public static long getCurrentPassToken() {
        return INSTANCE.passToken;
    }

    public static void popAdHoc() {
        if (INSTANCE.depth >= 0 && INSTANCE.stack[INSTANCE.depth].adHoc) {
            INSTANCE.stack[INSTANCE.depth].reset();
            INSTANCE.depth--;
        }
    }

    public static void popRender() {
        if (INSTANCE.overflowDepth > 0) {
            INSTANCE.overflowDepth--;
            return;
        }
        if (INSTANCE.depth >= 0) {
            INSTANCE.stack[INSTANCE.depth].reset();
            INSTANCE.depth--;
        }
    }

    public static void setLastBoundTexture(ResourceLocation location) {
        if (INSTANCE.depth >= 0 && INSTANCE.overflowDepth == 0) {
            INSTANCE.stack[INSTANCE.depth].lastBoundTexture = location;
        }
    }

    public ResourceLocation getLastBoundTexture() {
        return depth >= 0 ? stack[depth].lastBoundTexture : null;
    }

    public EntityLivingBase getActiveEntity() {
        return depth >= 0 ? stack[depth].entity : null;
    }

    @Override
    public int getEntityId() {
        Frame f = activeFrame();
        return (f != null && f.entity != null) ? f.entity.getEntityId() : 0;
    }

    @Override
    public double getParam(CemRenderParam param) {
        Frame f = activeFrame();
        if (f == null) {
            return 0.0;
        }
        EntityLivingBase e = f.entity;
        return switch (param) {
            case LIMB_SWING -> f.limbSwing;
            case LIMB_SPEED -> f.limbSwingAmount;
            case AGE -> f.ageInTicks;
            case HEAD_YAW -> f.headYaw;
            case HEAD_PITCH -> f.headPitch;
            case SCALE -> f.scaleFactor;
            case PARTIAL_TICKS -> f.partialTicks;
            case TIME -> resolveTime(e, f.partialTicks, f.ageInTicks);
            case DAY_TIME -> (e != null && e.world != null) ? (e.world.getWorldTime() % 24000L) : 0.0;
            case DAY_COUNT -> (e != null && e.world != null) ? (e.world.getWorldTime() / 24000L) : 0.0;
            case FRAME_TIME -> resolveFrameTime();
            case ID -> e != null ? (double) (e.getUniqueID().getLeastSignificantBits() & 0x7FFFFFFFL) : 0.0;
            case HEALTH -> e != null ? e.getHealth() : 0.0;
            case MAX_HEALTH -> e != null ? e.getMaxHealth() : 0.0;
            case HURT_TIME -> e != null ? e.hurtTime : 0.0;
            case DEATH_TIME -> e != null ? e.deathTime : 0.0;
            case IDLE_TIME -> e != null ? e.getIdleTime() : 0.0;
            case MOVE_FORWARD -> e != null ? e.moveForward : 0.0;
            case MOVE_STRAFING -> e != null ? e.moveStrafing : 0.0;
            case REVENGE_TIME -> e != null ? e.getRevengeTimer() : 0.0;
            case SWING_PROGRESS -> e != null ? e.getSwingProgress(f.partialTicks) : 0.0;
            case POS_X -> e != null ? e.posX : 0.0;
            case POS_Y -> e != null ? e.posY : 0.0;
            case POS_Z -> e != null ? e.posZ : 0.0;
            case ROT_X -> e != null ? e.rotationPitch : 0.0;
            case ROT_Y -> e != null ? e.rotationYaw : 0.0;
            case IS_ALIVE -> (e != null && e.isEntityAlive()) ? 1.0 : 0.0;
            case IS_BURNING -> (e != null && e.isBurning()) ? 1.0 : 0.0;
            case IS_CHILD -> (e != null && e.isChild()) ? 1.0 : 0.0;
            case IS_GLOWING -> (e != null && e.isGlowing()) ? 1.0 : 0.0;
            case IS_HURT -> (e != null && e.hurtTime > 0) ? 1.0 : 0.0;
            case IS_IN_LAVA -> (e != null && e.isInLava()) ? 1.0 : 0.0;
            case IS_IN_WATER -> (e != null && e.isInWater()) ? 1.0 : 0.0;
            case IS_INVISIBLE -> (e != null && e.isInvisible()) ? 1.0 : 0.0;
            case IS_ON_GROUND -> (e != null && e.onGround) ? 1.0 : 0.0;
            case IS_RIDDEN -> (e != null && e.isBeingRidden()) ? 1.0 : 0.0;
            case IS_RIDING -> (e != null && e.isRiding()) ? 1.0 : 0.0;
            case IS_SNEAKING -> (e != null && e.isSneaking()) ? 1.0 : 0.0;
            case IS_SPRINTING -> (e != null && e.isSprinting()) ? 1.0 : 0.0;
            case IS_WET -> (e != null && e.isWet()) ? 1.0 : 0.0;
            case IS_AGGRESSIVE -> (e instanceof net.minecraft.entity.EntityLiving living && living.getAttackTarget() != null) ? 1.0 : 0.0;
            case IS_SITTING -> (e instanceof net.minecraft.entity.passive.EntityTameable tame && tame.isSitting()) ? 1.0 : 0.0;
            case IS_TAMED -> (e instanceof net.minecraft.entity.passive.EntityTameable tame && tame.isTamed()) ? 1.0 : 0.0;
            case IS_IN_HAND, IS_IN_GUI, IS_IN_GROUND, IS_IN_ITEM_FRAME, IS_ON_HEAD, IS_ON_SHOULDER,
                    RULE_INDEX, ANGER_TIME, ANGER_TIME_START -> 0.0;
            case FRAME_COUNTER -> (double) (passToken & 0x7FFFFFFFL);
            case DIMENSION -> (e != null && e.world != null && e.world.provider != null) ? e.world.provider.getDimension() : 0.0;
            case PLAYER_POS_X -> resolvePlayerCoord(0);
            case PLAYER_POS_Y -> resolvePlayerCoord(1);
            case PLAYER_POS_Z -> resolvePlayerCoord(2);
            case PLAYER_ROT_X -> resolvePlayerRot(true);
            case PLAYER_ROT_Y -> resolvePlayerRot(false);
        };
    }

    private static double resolvePlayerCoord(int axis) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || mc.player == null) {
            return 0.0;
        }
        return switch (axis) {
            case 0 -> mc.player.posX;
            case 1 -> mc.player.posY;
            default -> mc.player.posZ;
        };
    }

    private static double resolvePlayerRot(boolean pitch) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || mc.player == null) {
            return 0.0;
        }
        return pitch ? mc.player.rotationPitch : mc.player.rotationYaw;
    }

    private Frame activeFrame() {
        return depth >= 0 ? stack[depth] : null;
    }

    private static double resolveFrameTime() {
        double ms = FrameTimeTracker.getInstance().getLastFrameMs();
        if (ms > 0.0 && ms < 250.0) {
            return ms * 1.0e-3;
        }
        return 0.016666668;
    }

    private static double resolveTime(EntityLivingBase e, float partialTicks, float fallback) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && mc.world != null) {
            return (double) (mc.world.getTotalWorldTime() % 24000L) + mc.getRenderPartialTicks();
        }
        if (e != null && e.world != null) {
            return (double) (e.world.getTotalWorldTime() % 24000L) + partialTicks;
        }
        return fallback;
    }
}
