package com.aureum.features.entitymodels.cem.expr;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public enum CemRenderParam {
    LIMB_SWING("limb_swing"),
    LIMB_SPEED("limb_speed"),
    AGE("age"),
    HEAD_YAW("head_yaw"),
    HEAD_PITCH("head_pitch"),
    SCALE("scale"),
    PARTIAL_TICKS("partial_ticks"),
    TIME("time"),
    DAY_TIME("day_time"),
    DAY_COUNT("day_count"),
    FRAME_TIME("frame_time"),
    ID("id"),
    HEALTH("health"),
    MAX_HEALTH("max_health"),
    HURT_TIME("hurt_time"),
    DEATH_TIME("death_time"),
    IDLE_TIME("idle_time"),
    MOVE_FORWARD("move_forward"),
    MOVE_STRAFING("move_strafing"),
    REVENGE_TIME("revenge_time"),
    SWING_PROGRESS("swing_progress"),
    POS_X("pos_x"),
    POS_Y("pos_y"),
    POS_Z("pos_z"),
    ROT_X("rot_x"),
    ROT_Y("rot_y"),
    IS_ALIVE("is_alive"),
    IS_BURNING("is_burning"),
    IS_CHILD("is_child"),
    IS_GLOWING("is_glowing"),
    IS_HURT("is_hurt"),
    IS_IN_LAVA("is_in_lava"),
    IS_IN_WATER("is_in_water"),
    IS_INVISIBLE("is_invisible"),
    IS_ON_GROUND("is_on_ground"),
    IS_RIDDEN("is_ridden"),
    IS_RIDING("is_riding"),
    IS_SNEAKING("is_sneaking"),
    IS_SPRINTING("is_sprinting"),
    IS_WET("is_wet");

    private static final Map<String, CemRenderParam> BY_NAME = buildLookup();

    private final String key;

    CemRenderParam(String key) {
        this.key = key;
    }

    public String getKey() {
        return key;
    }

    public static CemRenderParam fromName(String name) {
        if (name == null) {
            return null;
        }
        return BY_NAME.get(name.toLowerCase(Locale.ROOT));
    }

    private static Map<String, CemRenderParam> buildLookup() {
        CemRenderParam[] values = values();
        Map<String, CemRenderParam> map = new HashMap<>(values.length * 2);
        for (CemRenderParam param : values) {
            map.put(param.key, param);
        }
        return map;
    }
}
