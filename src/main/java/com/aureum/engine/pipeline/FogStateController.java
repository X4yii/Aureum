package com.aureum.engine.pipeline;

import com.aureum.AureumMod;
import com.aureum.compat.ecosystem.UniversalTweaksCompatBridge;
import com.aureum.config.EngineConfig;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.features.colormaps.CustomColormapManager;
import com.aureum.features.water.UnderwaterFogEvaluator;
import com.aureum.features.water.WaterClarityController;
import net.minecraft.block.material.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.ActiveRenderInfo;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.init.MobEffects;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.EnumSkyBlock;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

public final class FogStateController {
    static final class MutableFogParams {
        float r;
        float g;
        float b;
        float start;
        float end;
        float density;
    }

    private final FloatBuffer fogColorBuf = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final BlockPos.MutableBlockPos fogSamplePos = new BlockPos.MutableBlockPos();
    private final float[] sunDirScratch = new float[3];
    private final float[] moonUvScratch = new float[4];
    private final float[] waterColorScratch = new float[3];
    private final AtmosphericFogEvaluator atmosphericEvaluator = new AtmosphericFogEvaluator();
    private final UnderwaterFogEvaluator underwaterEvaluator = new UnderwaterFogEvaluator();
    private final MutableFogParams fogParams = new MutableFogParams();

    private long lastUpdateNs = 0L;
    private int activeMode = 0;
    private float activeR, activeG, activeB;
    private float activeStart, activeEnd, activeDensity;
    private boolean activeCustomFogEnabled = false;
    private boolean activeSkyFogEnabled = false;
    private float activeSkyR, activeSkyG, activeSkyB;
    private float activeSkyPlaneInvDist = 0.0f;
    private float activeSunriseR, activeSunriseG, activeSunriseB, activeSunriseA;
    private float activeSunDirX, activeSunDirY = 1.0f, activeSunDirZ;
    private float activeCelestialAlpha = 0.0f;
    private float activeMoonUMin = 0.0f, activeMoonVMin = 0.0f, activeMoonUMax = 0.0f, activeMoonVMax = 0.0f;

    public void reset() {
        lastUpdateNs = 0L;
        atmosphericEvaluator.reset();
        underwaterEvaluator.reset();
        clearActiveFields();
    }

    private void clearActiveFields() {
        activeMode = 0;
        activeR = 0.0f;
        activeG = 0.0f;
        activeB = 0.0f;
        activeStart = 0.0f;
        activeEnd = 0.0f;
        activeDensity = 0.0f;
        activeCustomFogEnabled = false;
        activeSkyFogEnabled = false;
        activeSkyR = 0.0f;
        activeSkyG = 0.0f;
        activeSkyB = 0.0f;
        activeSkyPlaneInvDist = 0.0f;
        activeSunriseR = 0.0f;
        activeSunriseG = 0.0f;
        activeSunriseB = 0.0f;
        activeSunriseA = 0.0f;
        activeSunDirX = 0.0f;
        activeSunDirY = 1.0f;
        activeSunDirZ = 0.0f;
        activeCelestialAlpha = 0.0f;
        activeMoonUMin = 0.0f;
        activeMoonVMin = 0.0f;
        activeMoonUMax = 0.0f;
        activeMoonVMax = 0.0f;
    }

    private Material sampleViewpointMaterial(WorldClient world, Entity viewEntity, float partialTicks) {
        if (viewEntity != null) {
            try {
                var state = ActiveRenderInfo.getBlockStateAtEntityViewpoint(world, viewEntity, partialTicks);
                if (state != null) {
                    return state.getMaterial();
                }
            } catch (Throwable ignored) {
            }
        }
        return world.getBlockState(fogSamplePos).getMaterial();
    }

    public static boolean shouldPreserveVanillaFog(boolean blinded, boolean bossFog) {
        return blinded || bossFog;
    }

    public static boolean isExternalTightFogActive(boolean voidFogEnabled, int mode, float origEnd, int renderDistChunks) {
        if (!voidFogEnabled || mode != 1 || !Float.isFinite(origEnd) || origEnd <= 0.0f) {
            return false;
        }
        float farPlane = Math.max(1, renderDistChunks) * 16.0f;
        return origEnd < farPlane * 0.65f;
    }

    public static boolean shouldApplyAtmosphericOverrides(boolean inWater, boolean inLava, boolean blinded, boolean bossFog) {
        return !inWater && !inLava && !blinded && !bossFog;
    }

    public static boolean shouldEnableAnalyticalSky(
            int mode,
            boolean hasSkyLight,
            boolean hasCustomSkyRenderer,
            boolean inWater,
            boolean inLava,
            boolean blinded,
            boolean bossFog,
            boolean customColormapApplied,
            float smoothCaveFogFactor
    ) {
        return mode == 1
                && hasSkyLight
                && !hasCustomSkyRenderer
                && !inWater
                && !inLava
                && !blinded
                && !bossFog
                && !customColormapApplied
                && smoothCaveFogFactor < 0.85f;
    }

    public void captureAndApply(WorldClient world, CameraState realCamera, ChunkRenderBackend backend, float partialTicks) {
        if (!FogStateMirror.isEnabled()) {
            clearActiveFields();
            if (backend != null) {
                backend.setFogState(0, 0f, 0f, 0f, 0f, 0f, 0f);
                backend.setCustomFogEnabled(false);
                backend.setSkyFogState(false, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 1f, 0f);
                backend.setCelestialFogState(0f, 0f, 0f, 0f, 0f);
            }
            return;
        }
        int glMode = FogStateMirror.getGlMode();
        int mode = switch (glMode) {
            case GL11.GL_LINEAR -> 1;
            case GL11.GL_EXP -> 2;
            case GL11.GL_EXP2 -> 3;
            default -> 0;
        };

        fogParams.r = FogStateMirror.getColorR();
        fogParams.g = FogStateMirror.getColorG();
        fogParams.b = FogStateMirror.getColorB();
        fogParams.start = FogStateMirror.getStart();
        fogParams.end = FogStateMirror.getEnd();
        fogParams.density = mode == 1 ? 1.0f : FogStateMirror.getDensity();

        int origMode = mode;
        float origR = fogParams.r;
        float origG = fogParams.g;
        float origB = fogParams.b;
        float origStart = fogParams.start;
        float origEnd = fogParams.end;
        float origDensity = fogParams.density;

        long now = System.nanoTime();
        float dtSec = lastUpdateNs == 0L ? 0.016f : Math.min(0.1f, Math.max(0.0f, (now - lastUpdateNs) * 1e-9f));
        lastUpdateNs = now;

        Minecraft mc = Minecraft.getMinecraft();
        Entity viewEntity = mc != null ? mc.getRenderViewEntity() : null;
        if (viewEntity == null && mc != null) {
            viewEntity = mc.player;
        }
        boolean blinded = viewEntity instanceof EntityLivingBase living && living.isPotionActive(MobEffects.BLINDNESS);
        boolean bossFog = mc != null && mc.ingameGUI != null
                && mc.ingameGUI.getBossOverlay() != null
                && mc.ingameGUI.getBossOverlay().shouldCreateFog();
        int renderDistChunks = mc != null && mc.gameSettings != null ? mc.gameSettings.renderDistanceChunks : 8;
        boolean externalTightFog = isExternalTightFogActive(
                UniversalTweaksCompatBridge.isVoidFogEnabled(), mode, origEnd, renderDistChunks);
        boolean preserveVanillaFog = shouldPreserveVanillaFog(blinded, bossFog || externalTightFog);

        EngineConfig cfg = AureumMod.getConfig();
        boolean customFogEnabled = cfg != null && cfg.enableCustomFog && !preserveVanillaFog;
        boolean customColormapApplied = false;
        boolean inWater = false;
        boolean inLava = false;
        if (world != null && realCamera != null) {
            int cx = (int) Math.floor(realCamera.x());
            int cy = Math.max(0, Math.min(255, (int) Math.floor(realCamera.y())));
            int cz = (int) Math.floor(realCamera.z());
            fogSamplePos.setPos(cx, cy, cz);
            Material camMat = sampleViewpointMaterial(world, viewEntity, partialTicks);
            inWater = camMat == Material.WATER;
            inLava = camMat == Material.LAVA;
            if (!preserveVanillaFog
                    && cfg != null && cfg.enableCustomColormaps
                    && CustomColormapManager.getInstance().hasFogColormaps()) {
                int customFogRgb = CustomColormapManager.getInstance().resolveFogColor(
                        world.provider.getDimension(),
                        world.getBiome(fogSamplePos),
                        cy,
                        inWater,
                        inLava
                );
                if (customFogRgb >= 0) {
                    float cr = ((customFogRgb >> 16) & 0xFF) / 255.0f;
                    float cg = ((customFogRgb >> 8) & 0xFF) / 255.0f;
                    float cb = (customFogRgb & 0xFF) / 255.0f;
                    if (!inWater && !inLava && world.provider.hasSkyLight()) {
                        float celestial = world.getCelestialAngle(partialTicks);
                        float sunBrightness = Math.max(0.0f, Math.min(1.0f, (float) Math.cos(celestial * (Math.PI * 2.0)) * 2.0f + 0.5f));
                        float rainDim = 1.0f - world.getRainStrength(partialTicks) * 0.35f;
                        float thunderDim = 1.0f - world.getThunderStrength(partialTicks) * 0.35f;
                        float factor = (0.06f + 0.94f * sunBrightness) * rainDim * thunderDim;
                        cr *= factor;
                        cg *= factor;
                        cb *= (0.09f + 0.91f * sunBrightness) * rainDim * thunderDim;
                    }
                    fogParams.r = cr;
                    fogParams.g = cg;
                    fogParams.b = cb;
                    customColormapApplied = true;
                }
            }
        }

        boolean useAnalyticalSky = false;
        float skyR = 0.0f, skyG = 0.0f, skyB = 0.0f;
        float skyPlaneInvDist = 0.0f;
        float sunriseR = 0.0f, sunriseG = 0.0f, sunriseB = 0.0f, sunriseA = 0.0f;
        sunDirScratch[0] = 0.0f;
        sunDirScratch[1] = 1.0f;
        sunDirScratch[2] = 0.0f;
        moonUvScratch[0] = 0.0f;
        moonUvScratch[1] = 0.0f;
        moonUvScratch[2] = 0.0f;
        moonUvScratch[3] = 0.0f;
        float celestialAlpha = 0.0f;

        boolean applyClearWaterFog = inWater && !blinded && !bossFog && WaterClarityController.isEffectiveEnabled(cfg);
        if (applyClearWaterFog) {
            float adapt = underwaterEvaluator.advanceAdaptation(dtSec);
            float skyLightFactor = world != null
                    ? Math.max(0.0f, Math.min(1.0f, world.getLightFor(EnumSkyBlock.SKY, fogSamplePos) / 15.0f))
                    : 1.0f;
            int resp = 0;
            boolean waterBreathing = false;
            boolean nightVision = false;
            if (viewEntity instanceof EntityLivingBase living) {
                resp = EnchantmentHelper.getRespirationModifier(living);
                waterBreathing = living.isPotionActive(MobEffects.WATER_BREATHING);
                nightVision = living.isPotionActive(MobEffects.NIGHT_VISION);
            }
            mode = 1;
            fogParams.start = UnderwaterFogEvaluator.FOG_START_BLOCKS;
            fogParams.end = UnderwaterFogEvaluator.computeFogEnd(
                    renderDistChunks, adapt, skyLightFactor, resp, waterBreathing, nightVision);
            fogParams.density = 1.0f;
            if (!customColormapApplied) {
                UnderwaterFogEvaluator.resolveDeepWaterFogColor(
                        fogParams.r, fogParams.g, fogParams.b, skyLightFactor, waterColorScratch);
                fogParams.r = waterColorScratch[0];
                fogParams.g = waterColorScratch[1];
                fogParams.b = waterColorScratch[2];
            }
        } else if (!inWater) {
            underwaterEvaluator.resetOnSurface();
        }

        boolean applyAtmospheric = shouldApplyAtmosphericOverrides(inWater, inLava, blinded, bossFog || externalTightFog);
        if (customFogEnabled && applyAtmospheric) {
            if (mode == 1) {
                if (cfg.fogStartChunks > 0) {
                    float customStart = cfg.fogStartChunks * 16.0f;
                    fogParams.start = Math.min(Math.max(0.0f, fogParams.end - 8.0f), customStart);
                }
                fogParams.density = cfg.fogDensity;
            } else if (mode == 2 || mode == 3) {
                fogParams.density *= cfg.fogDensity;
            }

            float rain = world != null ? Math.max(0.0f, Math.min(1.0f, world.getRainStrength(partialTicks))) : 0.0f;
            if (cfg.enableAtmosphericFog && world != null && realCamera != null) {
                int camX = (int) Math.floor(realCamera.x());
                int camY = Math.max(0, Math.min(255, (int) Math.floor(realCamera.y())));
                int camZ = (int) Math.floor(realCamera.z());
                atmosphericEvaluator.evaluate(world, fogSamplePos, camX, camY, camZ, mode, rain, dtSec, fogParams);
            } else {
                atmosphericEvaluator.resetDynamic(rain);
            }

            float smoothCaveFog = atmosphericEvaluator.getSmoothCaveFogFactor();
            boolean hasCustomSkyRenderer = world != null && world.provider != null && world.provider.getSkyRenderer() != null;
            boolean canSampleSky = mc != null && world != null && realCamera != null
                    && shouldEnableAnalyticalSky(
                            mode,
                            world.provider.hasSkyLight(),
                            hasCustomSkyRenderer,
                            inWater,
                            inLava,
                            blinded,
                            bossFog || externalTightFog,
                            customColormapApplied,
                            smoothCaveFog
                    );
            if (canSampleSky) {
                Vec3d skyVec = viewEntity != null ? world.getSkyColor(viewEntity, partialTicks) : world.getFogColor(partialTicks);
                float dimTint = 1.0f - 0.22f * smoothCaveFog;
                skyR = (float) skyVec.x * dimTint;
                skyG = (float) skyVec.y * dimTint;
                skyB = (float) skyVec.z * dimTint;
                skyPlaneInvDist = SkyAtmosphereMath.computeSkyPlaneInvDist(renderDistChunks);

                float celestialAngle = world.getCelestialAngle(partialTicks);
                SkyAtmosphereMath.computeSunDirection(celestialAngle, sunDirScratch);
                float[] sunrise = world.provider.calcSunriseSunsetColors(celestialAngle, partialTicks);
                if (sunrise != null && sunrise.length >= 4 && sunrise[3] > 0.001f) {
                    sunriseR = sunrise[0];
                    sunriseG = sunrise[1];
                    sunriseB = sunrise[2];
                    sunriseA = sunrise[3] * (1.0f - smoothCaveFog);
                }
                useAnalyticalSky = true;
                celestialAlpha = SkyAtmosphereMath.computeCelestialAlpha(
                        rain,
                        smoothCaveFog,
                        true,
                        true,
                        false,
                        false
                );
                if (celestialAlpha > 0.001f) {
                    SkyAtmosphereMath.computeMoonPhaseUvRect(world.getMoonPhase(), moonUvScratch);
                }
            }
        } else {
            atmosphericEvaluator.resetDynamic(-1.0f);
        }

        activeMode = mode;
        activeR = fogParams.r;
        activeG = fogParams.g;
        activeB = fogParams.b;
        activeStart = fogParams.start;
        activeEnd = fogParams.end;
        activeDensity = fogParams.density;
        activeCustomFogEnabled = customFogEnabled && applyAtmospheric;
        activeSkyFogEnabled = useAnalyticalSky;
        activeSkyR = skyR;
        activeSkyG = skyG;
        activeSkyB = skyB;
        activeSkyPlaneInvDist = skyPlaneInvDist;
        activeSunriseR = sunriseR;
        activeSunriseG = sunriseG;
        activeSunriseB = sunriseB;
        activeSunriseA = sunriseA;
        activeSunDirX = sunDirScratch[0];
        activeSunDirY = sunDirScratch[1];
        activeSunDirZ = sunDirScratch[2];
        activeCelestialAlpha = celestialAlpha;
        activeMoonUMin = moonUvScratch[0];
        activeMoonVMin = moonUvScratch[1];
        activeMoonUMax = moonUvScratch[2];
        activeMoonVMax = moonUvScratch[3];

        boolean modified = mode != origMode
                || Math.abs(activeR - origR) > 1e-4f
                || Math.abs(activeG - origG) > 1e-4f
                || Math.abs(activeB - origB) > 1e-4f
                || Math.abs(activeStart - origStart) > 1e-3f
                || Math.abs(activeEnd - origEnd) > 1e-3f
                || Math.abs(activeDensity - origDensity) > 1e-4f;

        if (modified) {
            FogStateMirror.beginInternalApply();
            try {
                if (mode != origMode && mode == 1) {
                    GlStateManager.setFog(GlStateManager.FogMode.LINEAR);
                }
                if (mode == 1) {
                    GlStateManager.setFogStart(activeStart);
                    GlStateManager.setFogEnd(activeEnd);
                } else {
                    GlStateManager.setFogDensity(activeDensity);
                }
                fogColorBuf.clear();
                fogColorBuf.put(activeR).put(activeG).put(activeB).put(1.0f).flip();
                GlStateManager.glFog(GL11.GL_FOG_COLOR, fogColorBuf);
            } finally {
                FogStateMirror.endInternalApply();
            }
        }

        if (backend != null) {
            backend.setFogState(mode, activeR, activeG, activeB, activeStart, activeEnd, activeDensity);
            backend.setCustomFogEnabled(activeCustomFogEnabled);
            backend.setSkyFogState(
                    useAnalyticalSky,
                    skyR, skyG, skyB,
                    skyPlaneInvDist,
                    sunriseR, sunriseG, sunriseB, sunriseA,
                    sunDirScratch[0], sunDirScratch[1], sunDirScratch[2]
            );
            backend.setCelestialFogState(
                    celestialAlpha,
                    moonUvScratch[0], moonUvScratch[1], moonUvScratch[2], moonUvScratch[3]
            );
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

    public boolean isActiveCustomFogEnabled() {
        return activeCustomFogEnabled;
    }

    public boolean isActiveSkyFogEnabled() {
        return activeSkyFogEnabled;
    }

    public float getActiveSkyR() {
        return activeSkyR;
    }

    public float getActiveSkyG() {
        return activeSkyG;
    }

    public float getActiveSkyB() {
        return activeSkyB;
    }

    public float getActiveSkyPlaneInvDist() {
        return activeSkyPlaneInvDist;
    }

    public float getActiveSunriseR() {
        return activeSunriseR;
    }

    public float getActiveSunriseG() {
        return activeSunriseG;
    }

    public float getActiveSunriseB() {
        return activeSunriseB;
    }

    public float getActiveSunriseA() {
        return activeSunriseA;
    }

    public float getActiveSunDirX() {
        return activeSunDirX;
    }

    public float getActiveSunDirY() {
        return activeSunDirY;
    }

    public float getActiveSunDirZ() {
        return activeSunDirZ;
    }

    public float getActiveCelestialAlpha() {
        return activeCelestialAlpha;
    }

    public float getActiveMoonUMin() {
        return activeMoonUMin;
    }

    public float getActiveMoonVMin() {
        return activeMoonVMin;
    }

    public float getActiveMoonUMax() {
        return activeMoonUMax;
    }

    public float getActiveMoonVMax() {
        return activeMoonVMax;
    }
}
