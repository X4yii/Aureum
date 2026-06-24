package com.aureum.engine.pipeline;

import com.aureum.AureumMod;
import com.aureum.config.AureumConfig;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.backend.ChunkRenderBackend;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumSkyBlock;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * Captures vanilla GL fog state, applies Aureum Custom/Atmospheric fog modulation,
 * and keeps both the chunk backend and fixed-function GL fog state synchronized.
 */
public final class FogStateController {
    private final FloatBuffer fogColorBuf = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final BlockPos.MutableBlockPos fogSamplePos = new BlockPos.MutableBlockPos();

    private float smoothCaveFogFactor = 0.0f;
    private int lastFogBlockX = Integer.MIN_VALUE;
    private int lastFogBlockY = Integer.MIN_VALUE;
    private int lastFogBlockZ = Integer.MIN_VALUE;
    private float cachedRainStrength = -1.0f;
    private boolean cachedSnowBiome = false;
    private float cachedTargetCave = 0.0f;

    private int activeMode = 0;
    private float activeR, activeG, activeB;
    private float activeStart, activeEnd, activeDensity;

    public void reset() {
        smoothCaveFogFactor = 0.0f;
        lastFogBlockX = Integer.MIN_VALUE;
        cachedRainStrength = -1.0f;
        cachedSnowBiome = false;
        cachedTargetCave = 0.0f;
        activeMode = 0;
    }

    public void captureAndApply(WorldClient world, CameraState realCamera, ChunkRenderBackend backend) {
        if (!GL11.glIsEnabled(GL11.GL_FOG)) {
            activeMode = 0;
            if (backend != null) {
                backend.setFogState(0, 0f, 0f, 0f, 0f, 0f, 0f);
            }
            return;
        }
        fogColorBuf.clear();
        GL11.glGetFloatv(GL11.GL_FOG_COLOR, fogColorBuf);
        int glMode = GL11.glGetInteger(GL11.GL_FOG_MODE);
        int mode = switch (glMode) {
            case GL11.GL_LINEAR -> 1;
            case GL11.GL_EXP -> 2;
            case GL11.GL_EXP2 -> 3;
            default -> 0;
        };

        float r = fogColorBuf.get(0);
        float g = fogColorBuf.get(1);
        float b = fogColorBuf.get(2);
        float fogStart = GL11.glGetFloat(GL11.GL_FOG_START);
        float fogEnd = GL11.glGetFloat(GL11.GL_FOG_END);
        float fogDensity = GL11.glGetFloat(GL11.GL_FOG_DENSITY);

        AureumConfig cfg = AureumMod.getConfig();
        boolean modified = false;
        if (cfg.enableCustomFog) {
            modified = true;
            if (mode == 1) {
                if (cfg.fogStartChunks > 0) {
                    float customStart = cfg.fogStartChunks * 16.0f;
                    fogStart = Math.min(Math.max(0.0f, fogEnd - 8.0f), customStart);
                }
                fogDensity = cfg.fogDensity;
            } else if (mode == 2 || mode == 3) {
                fogDensity *= cfg.fogDensity;
            }

            if (cfg.enableAtmosphericFog && world != null && realCamera != null) {
                float rain = world.getRainStrength(1.0f);
                int camX = (int) Math.floor(realCamera.x());
                int camY = Math.max(0, Math.min(255, (int) Math.floor(realCamera.y())));
                int camZ = (int) Math.floor(realCamera.z());
                fogSamplePos.setPos(camX, camY, camZ);

                if (!world.provider.hasSkyLight()) {
                    fogDensity *= 1.15f;
                }

                if (rain > 0.01f && world.provider.hasSkyLight()) {
                    if (camX != lastFogBlockX || camY != lastFogBlockY || camZ != lastFogBlockZ || cachedRainStrength < 0.0f) {
                        var biome = world.getBiome(fogSamplePos);
                        float adjustedTemp = world.getBiomeProvider().getTemperatureAtHeight(
                                biome.getTemperature(fogSamplePos), camY);
                        cachedSnowBiome = biome.getEnableSnow() && adjustedTemp < 0.15f;
                    }
                    boolean snowBiome = cachedSnowBiome;
                    float endScale = snowBiome ? (1.0f - 0.38f * rain) : (1.0f - 0.28f * rain);
                    float startScale = snowBiome ? (1.0f - 0.50f * rain) : (1.0f - 0.40f * rain);
                    if (mode == 1) {
                        fogEnd *= endScale;
                        fogStart = Math.min(fogEnd - 4.0f, fogStart * startScale);
                        fogDensity *= (1.0f + 0.25f * rain);
                    } else {
                        fogDensity *= (1.0f + 0.45f * rain);
                    }
                    float tintMix = rain * (snowBiome ? 0.18f : 0.14f);
                    float targetR = snowBiome ? 0.78f : 0.52f;
                    float targetG = snowBiome ? 0.82f : 0.57f;
                    float targetB = snowBiome ? 0.88f : 0.65f;
                    r += (targetR - r) * tintMix;
                    g += (targetG - g) * tintMix;
                    b += (targetB - b) * tintMix;
                }
                cachedRainStrength = rain;

                if (camX != lastFogBlockX || camY != lastFogBlockY || camZ != lastFogBlockZ) {
                    lastFogBlockX = camX;
                    lastFogBlockY = camY;
                    lastFogBlockZ = camZ;
                    float targetCave = 0.0f;
                    if (world.provider.hasSkyLight()) {
                        int skyLight = world.getLightFor(EnumSkyBlock.SKY, fogSamplePos);
                        if (skyLight <= 2) {
                            int surfaceY = world.getHeight(camX, camZ);
                            int overheadDepth = surfaceY - camY;
                            int seaLevel = world.getSeaLevel();
                            if ((overheadDepth >= 12 && camY < surfaceY - 10) || (camY < seaLevel - 8 && overheadDepth >= 6)) {
                                targetCave = Math.min(1.0f, Math.max(0.0f, (overheadDepth - 8) / 16.0f));
                            }
                        }
                    }
                    cachedTargetCave = targetCave;
                }
                smoothCaveFogFactor += (cachedTargetCave - smoothCaveFogFactor) * 0.05f;
                if (smoothCaveFogFactor > 0.01f && mode == 1) {
                    fogEnd = Math.max(16.0f, fogEnd * (1.0f - 0.55f * smoothCaveFogFactor));
                    fogStart = Math.max(0.0f, Math.min(fogEnd - 4.0f, fogStart * (1.0f - 0.65f * smoothCaveFogFactor)));
                    fogDensity *= (1.0f + 0.35f * smoothCaveFogFactor);
                    float dimTint = 1.0f - 0.22f * smoothCaveFogFactor;
                    r *= dimTint;
                    g *= dimTint;
                    b *= dimTint;
                }
            }
        }

        activeMode = mode;
        activeR = r;
        activeG = g;
        activeB = b;
        activeStart = fogStart;
        activeEnd = fogEnd;
        activeDensity = fogDensity;

        if (modified) {
            if (mode == 1) {
                GL11.glFogf(GL11.GL_FOG_START, fogStart);
                GL11.glFogf(GL11.GL_FOG_END, fogEnd);
            } else {
                GL11.glFogf(GL11.GL_FOG_DENSITY, fogDensity);
            }
            fogColorBuf.clear();
            fogColorBuf.put(r).put(g).put(b).put(1.0f).flip();
            GL11.glFogfv(GL11.GL_FOG_COLOR, fogColorBuf);
        }

        if (backend != null) {
            backend.setFogState(mode, r, g, b, fogStart, fogEnd, fogDensity);
        }
    }

    public int getActiveMode() {
        return activeMode;
    }

    public float getActiveR() {
        return activeR;
    }

    public float getActiveG() {
        return activeG;
    }

    public float getActiveB() {
        return activeB;
    }

    public float getActiveStart() {
        return activeStart;
    }

    public float getActiveEnd() {
        return activeEnd;
    }

    public float getActiveDensity() {
        return activeDensity;
    }
}
