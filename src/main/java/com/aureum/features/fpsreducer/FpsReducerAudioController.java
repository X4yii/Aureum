package com.aureum.features.fpsreducer;

import net.minecraft.client.Minecraft;
import net.minecraft.util.SoundCategory;

public final class FpsReducerAudioController {
    private static final float EPSILON = 0.0005f;

    public interface VolumeBackend {
        float readUserMasterVolume();

        void applyMasterVolume(float volume);
    }

    private float appliedMultiplier = 1.0f;
    private float lastUserVolume = -1.0f;
    private float lastAppliedEffective = -1.0f;
    private boolean attenuationActive = false;

    public void update(float multiplier, VolumeBackend backend) {
        if (backend == null) {
            return;
        }
        float safeMult = FpsReducerPolicy.sanitizeVolume(multiplier);
        float userVol = readSafe(backend);
        boolean wantAttenuate = safeMult < 1.0f - EPSILON;

        if (!wantAttenuate) {
            if (attenuationActive) {
                attenuationActive = false;
                appliedMultiplier = 1.0f;
                lastUserVolume = userVol;
                lastAppliedEffective = userVol;
                applySafe(backend, userVol);
            } else {
                appliedMultiplier = 1.0f;
                lastUserVolume = userVol;
            }
            return;
        }

        float effective = Math.max(0.0f, Math.min(1.0f, userVol * safeMult));
        if (!attenuationActive
                || Math.abs(safeMult - appliedMultiplier) > EPSILON
                || Math.abs(userVol - lastUserVolume) > EPSILON
                || Math.abs(effective - lastAppliedEffective) > EPSILON) {
            attenuationActive = true;
            appliedMultiplier = safeMult;
            lastUserVolume = userVol;
            lastAppliedEffective = effective;
            applySafe(backend, effective);
        }
    }

    public void invalidateCache() {
        if (attenuationActive) {
            lastAppliedEffective = -1.0f;
        }
    }

    public void restore(VolumeBackend backend) {
        if (backend != null && attenuationActive) {
            float userVol = readSafe(backend);
            attenuationActive = false;
            appliedMultiplier = 1.0f;
            lastUserVolume = userVol;
            lastAppliedEffective = userVol;
            applySafe(backend, userVol);
            return;
        }
        attenuationActive = false;
        appliedMultiplier = 1.0f;
        lastAppliedEffective = -1.0f;
    }

    public boolean isAttenuationActive() {
        return attenuationActive;
    }

    public float getAppliedMultiplier() {
        return appliedMultiplier;
    }

    private float readSafe(VolumeBackend backend) {
        try {
            return FpsReducerPolicy.sanitizeVolume(backend.readUserMasterVolume());
        } catch (Throwable ignored) {
            return lastUserVolume >= 0.0f ? lastUserVolume : 1.0f;
        }
    }

    private static void applySafe(VolumeBackend backend, float volume) {
        try {
            backend.applyMasterVolume(volume);
        } catch (Throwable ignored) {
        }
    }

    public static VolumeBackend minecraftBackend(Minecraft mc) {
        if (mc == null || mc.gameSettings == null) {
            return null;
        }
        return new VolumeBackend() {
            @Override
            public float readUserMasterVolume() {
                try {
                    return mc.gameSettings.getSoundLevel(SoundCategory.MASTER);
                } catch (Throwable ignored) {
                    return 1.0f;
                }
            }

            @Override
            public void applyMasterVolume(float volume) {
                if (mc.getSoundHandler() != null) {
                    mc.getSoundHandler().setSoundLevel(SoundCategory.MASTER, volume);
                }
            }
        };
    }
}
