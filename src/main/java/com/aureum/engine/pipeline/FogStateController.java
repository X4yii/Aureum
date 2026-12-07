package com.aureum.engine.pipeline;

import com.aureum.AureumMod;
import com.aureum.config.EngineConfig;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.backend.ChunkRenderBackend;
import com.aureum.features.colormaps.CustomColormapManager;
import net.minecraft.block.material.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.entity.Entity;
import net.minecraft.init.MobEffects;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.EnumSkyBlock;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

public final class FogStateController {
    public static final float SKY_FOG_BLEND_END = 0.35f;
    public static final int SUN_TEX_UNIT = 4;
    public static final int MOON_TEX_UNIT = 5;
    private static final ResourceLocation SUN_TEXTURES = new ResourceLocation("textures/environment/sun.png");
    private static final ResourceLocation MOON_PHASES_TEXTURES = new ResourceLocation("textures/environment/moon_phases.png");

    private final FloatBuffer fogColorBuf = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final BlockPos.MutableBlockPos fogSamplePos = new BlockPos.MutableBlockPos();
    private final float[] sunDirScratch = new float[3];
    private final float[] moonUvScratch = new float[4];

    public static void computeSunDirection(float celestialAngle, float[] out3) {
        double rad = celestialAngle * (Math.PI * 2.0);
        out3[0] = (float) -Math.sin(rad);
        out3[1] = (float) Math.cos(rad);
        out3[2] = 0.0f;
    }

    public static float computeSkyMixWeight(int renderDistanceChunks) {
        float ratio = 0.25f + 0.75f * Math.max(1, renderDistanceChunks) / 32.0f;
        return 1.0f - (float) Math.pow(Math.min(1.0f, ratio), 0.25);
    }

    public static float computeSkyPlaneInvDist(int renderDistanceChunks) {
        float farPlane = Math.max(16.0f, renderDistanceChunks * 16.0f);
        return 16.0f / farPlane;
    }

    public static float evaluateSkyPlaneMix(float dirY, float skyPlaneInvDist) {
        if (!Float.isFinite(dirY) || !Float.isFinite(skyPlaneInvDist) || dirY <= 1e-4f) {
            return 0.0f;
        }
        float mix = 1.0f - Math.max(0.0f, skyPlaneInvDist) / dirY;
        return Math.max(0.0f, Math.min(1.0f, mix));
    }

    public static float evaluateFarSkyBlendWeight(float fogFactor) {
        if (!Float.isFinite(fogFactor) || fogFactor >= SKY_FOG_BLEND_END) {
            return 0.0f;
        }
        if (fogFactor <= 0.0f) {
            return 1.0f;
        }
        float t = fogFactor / SKY_FOG_BLEND_END;
        float smooth = t * t * (3.0f - 2.0f * t);
        return 1.0f - smooth;
    }

    public static float evaluateAnalyticalSunriseAlpha(
            float dirX,
            float dirY,
            float dirZ,
            float sunDirX,
            float sunriseAlpha
    ) {
        if (!Float.isFinite(dirX) || !Float.isFinite(dirY) || !Float.isFinite(dirZ)
                || !Float.isFinite(sunDirX) || !Float.isFinite(sunriseAlpha) || sunriseAlpha <= 0.001f) {
            return 0.0f;
        }
        double a = sunriseAlpha;
        double sunX = sunDirX < 0.0f ? -1.0 : 1.0;
        double num = a * (sunX * dirX) - 3.0 * dirY;
        if (num <= 0.0) {
            return 0.0f;
        }
        double k = Math.hypot(3.0 * dirY, a * (double) dirZ);
        double denom = num + (5.0 / 6.0) * k;
        if (denom <= 0.0) {
            return 0.0f;
        }
        double alpha = (num / denom) * a;
        return (float) Math.max(0.0, Math.min(1.0, alpha));
    }

    public static void computeMoonPhaseUvRect(int moonPhase, float[] out4) {
        if (out4 == null || out4.length < 4) {
            return;
        }
        int phase = Math.floorMod(moonPhase, 8);
        int col = phase & 3;
        int row = (phase >>> 2) & 1;
        out4[0] = col / 4.0f;
        out4[1] = row / 2.0f;
        out4[2] = (col + 1) / 4.0f;
        out4[3] = (row + 1) / 2.0f;
    }

    public static float computeCelestialAlpha(
            float rainStrength,
            float caveFogFactor,
            boolean customFogEnabled,
            boolean skyFogEnabled,
            boolean customColormapApplied,
            boolean hasCustomSkyRenderer
    ) {
        if (!customFogEnabled || !skyFogEnabled || customColormapApplied || hasCustomSkyRenderer) {
            return 0.0f;
        }
        if (!Float.isFinite(caveFogFactor) || caveFogFactor >= 0.85f) {
            return 0.0f;
        }
        float safeRain = Float.isFinite(rainStrength) ? Math.max(0.0f, Math.min(1.0f, rainStrength)) : 0.0f;
        float safeCave = Math.max(0.0f, Math.min(1.0f, caveFogFactor));
        return (1.0f - safeRain) * (1.0f - safeCave);
    }

    public static void bindCelestialTextures() {
        Minecraft mc = Minecraft.getMinecraft();
        TextureManager tm = mc != null ? mc.getTextureManager() : null;
        if (tm == null) {
            return;
        }
        try {
            int sunTexId = resolveTextureId(tm, SUN_TEXTURES, SUN_TEX_UNIT);
            int moonTexId = resolveTextureId(tm, MOON_PHASES_TEXTURES, MOON_TEX_UNIT);
            bindTexture2D(GL13.GL_TEXTURE0 + SUN_TEX_UNIT, sunTexId);
            bindTexture2D(GL13.GL_TEXTURE0 + MOON_TEX_UNIT, moonTexId);
            setActiveTextureUnit(GL13.GL_TEXTURE0);
        } catch (Throwable t) {
            unbindCelestialTextures();
            throw t;
        }
    }

    public static void unbindCelestialTextures() {
        bindTexture2D(GL13.GL_TEXTURE0 + SUN_TEX_UNIT, 0);
        bindTexture2D(GL13.GL_TEXTURE0 + MOON_TEX_UNIT, 0);
        setActiveTextureUnit(GL13.GL_TEXTURE0);
    }

    private static int resolveTextureId(TextureManager tm, ResourceLocation loc, int unitIndex) {
        ITextureObject tex = tm.getTexture(loc);
        if (tex == null) {
            setActiveTextureUnit(GL13.GL_TEXTURE0 + unitIndex);
            tm.bindTexture(loc);
            tex = tm.getTexture(loc);
        }
        return tex != null ? tex.getGlTextureId() : 0;
    }

    private static void bindTexture2D(int unit, int texId) {
        setActiveTextureUnit(unit);
        GlStateManager.bindTexture(texId);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texId);
    }

    private static void setActiveTextureUnit(int unit) {
        GlStateManager.setActiveTexture(unit);
        GL13.glActiveTexture(unit);
    }

    private float smoothCaveFogFactor = 0.0f;
    private long lastUpdateNs = 0L;
    private int lastFogBlockX = Integer.MIN_VALUE;
    private int lastFogBlockY = Integer.MIN_VALUE;
    private int lastFogBlockZ = Integer.MIN_VALUE;
    private float cachedRainStrength = -1.0f;
    private boolean cachedSnowBiome = false;
    private boolean cachedCanPrecipitate = false;
    private float cachedTargetCave = 0.0f;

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
        smoothCaveFogFactor = 0.0f;
        lastUpdateNs = 0L;
        lastFogBlockX = Integer.MIN_VALUE;
        lastFogBlockY = Integer.MIN_VALUE;
        lastFogBlockZ = Integer.MIN_VALUE;
        cachedRainStrength = -1.0f;
        cachedSnowBiome = false;
        cachedCanPrecipitate = false;
        cachedTargetCave = 0.0f;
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

        float r = FogStateMirror.getColorR();
        float g = FogStateMirror.getColorG();
        float b = FogStateMirror.getColorB();
        float fogStart = FogStateMirror.getStart();
        float fogEnd = FogStateMirror.getEnd();
        float fogDensity = mode == 1 ? 1.0f : FogStateMirror.getDensity();

        float origR = r, origG = g, origB = b;
        float origStart = fogStart, origEnd = fogEnd, origDensity = fogDensity;

        long now = System.nanoTime();
        float dtSec = lastUpdateNs == 0L ? 0.016f : Math.min(0.1f, Math.max(0.0f, (now - lastUpdateNs) * 1e-9f));
        lastUpdateNs = now;

        EngineConfig cfg = AureumMod.getConfig();
        boolean customFogEnabled = cfg != null && cfg.enableCustomFog;
        boolean customColormapApplied = false;
        boolean inWater = false;
        boolean inLava = false;
        if (world != null && realCamera != null) {
            int cx = (int) Math.floor(realCamera.x());
            int cy = Math.max(0, Math.min(255, (int) Math.floor(realCamera.y())));
            int cz = (int) Math.floor(realCamera.z());
            fogSamplePos.setPos(cx, cy, cz);
            Material camMat = world.getBlockState(fogSamplePos).getMaterial();
            inWater = camMat == Material.WATER;
            inLava = camMat == Material.LAVA;
            if (cfg != null && cfg.enableCustomColormaps && CustomColormapManager.getInstance().hasFogColormaps()) {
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
                    r = cr;
                    g = cg;
                    b = cb;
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

        if (customFogEnabled) {
            if (mode == 1) {
                if (cfg.fogStartChunks > 0) {
                    float customStart = cfg.fogStartChunks * 16.0f;
                    fogStart = Math.min(Math.max(0.0f, fogEnd - 8.0f), customStart);
                }
                fogDensity = cfg.fogDensity;
            } else if (mode == 2 || mode == 3) {
                fogDensity *= cfg.fogDensity;
            }

            float rain = world != null ? Math.max(0.0f, Math.min(1.0f, world.getRainStrength(partialTicks))) : 0.0f;
            if (cfg.enableAtmosphericFog && world != null && realCamera != null) {
                int camX = (int) Math.floor(realCamera.x());
                int camY = Math.max(0, Math.min(255, (int) Math.floor(realCamera.y())));
                int camZ = (int) Math.floor(realCamera.z());
                fogSamplePos.setPos(camX, camY, camZ);

                if (!world.provider.hasSkyLight()) {
                    fogDensity *= 1.15f;
                }

                if (rain > 0.01f && world.provider.hasSkyLight()) {
                    if (camX != lastFogBlockX || camY != lastFogBlockY || camZ != lastFogBlockZ || cachedRainStrength <= 0.01f) {
                        var biome = world.getBiome(fogSamplePos);
                        boolean canPrecipitate = biome != null && (biome.getEnableSnow() || biome.canRain());
                        if (canPrecipitate) {
                            var biomeProvider = world.getBiomeProvider();
                            float baseTemp = biome.getTemperature(fogSamplePos);
                            float adjustedTemp = biomeProvider != null
                                    ? biomeProvider.getTemperatureAtHeight(baseTemp, camY)
                                    : baseTemp;
                            cachedSnowBiome = adjustedTemp < 0.15f;
                            cachedCanPrecipitate = true;
                        } else {
                            cachedSnowBiome = false;
                            cachedCanPrecipitate = false;
                        }
                    }
                    if (cachedCanPrecipitate) {
                        boolean snowBiome = cachedSnowBiome;
                        float endScale = snowBiome ? (1.0f - 0.30f * rain) : (1.0f - 0.22f * rain);
                        float startScale = snowBiome ? (1.0f - 0.38f * rain) : (1.0f - 0.30f * rain);
                        if (mode == 1) {
                            fogEnd = Math.max(8.0f, fogEnd * endScale);
                            fogStart = Math.max(0.0f, Math.min(fogEnd - 4.0f, fogStart * startScale));
                            fogDensity *= (1.0f + 0.12f * rain);
                        } else {
                            fogDensity *= (1.0f + 0.25f * rain);
                        }
                    }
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
                float alpha = 1.0f - (float) Math.exp(-3.0 * dtSec);
                smoothCaveFogFactor += (cachedTargetCave - smoothCaveFogFactor) * alpha;
                if (smoothCaveFogFactor > 0.01f && mode == 1) {
                    fogEnd = Math.max(16.0f, fogEnd * (1.0f - 0.55f * smoothCaveFogFactor));
                    fogStart = Math.max(0.0f, Math.min(fogEnd - 4.0f, fogStart * (1.0f - 0.65f * smoothCaveFogFactor)));
                    fogDensity *= (1.0f + 0.35f * smoothCaveFogFactor);
                    float dimTint = 1.0f - 0.22f * smoothCaveFogFactor;
                    r *= dimTint;
                    g *= dimTint;
                    b *= dimTint;
                }
            } else {
                smoothCaveFogFactor = 0.0f;
                cachedRainStrength = rain;
                cachedTargetCave = 0.0f;
            }

            Minecraft mc = Minecraft.getMinecraft();
            boolean blinded = mc != null && mc.player != null && mc.player.isPotionActive(MobEffects.BLINDNESS);
            boolean canSampleSky = mode == 1 && mc != null && world != null && realCamera != null
                    && world.provider.hasSkyLight() && !inWater && !inLava && !blinded
                    && !customColormapApplied && smoothCaveFogFactor < 0.85f;
            if (canSampleSky) {
                Entity viewEntity = mc.getRenderViewEntity();
                if (viewEntity == null) {
                    viewEntity = mc.player;
                }
                Vec3d skyVec = viewEntity != null ? world.getSkyColor(viewEntity, partialTicks) : world.getFogColor(partialTicks);
                float dimTint = 1.0f - 0.22f * smoothCaveFogFactor;
                skyR = (float) skyVec.x * dimTint;
                skyG = (float) skyVec.y * dimTint;
                skyB = (float) skyVec.z * dimTint;
                int renderDistChunks = mc.gameSettings != null ? mc.gameSettings.renderDistanceChunks : 8;
                skyPlaneInvDist = computeSkyPlaneInvDist(renderDistChunks);

                float celestialAngle = world.getCelestialAngle(partialTicks);
                computeSunDirection(celestialAngle, sunDirScratch);
                float[] sunrise = world.provider.calcSunriseSunsetColors(celestialAngle, partialTicks);
                if (sunrise != null && sunrise.length >= 4 && sunrise[3] > 0.001f) {
                    sunriseR = sunrise[0];
                    sunriseG = sunrise[1];
                    sunriseB = sunrise[2];
                    sunriseA = sunrise[3] * (1.0f - smoothCaveFogFactor);
                }
                boolean hasCustomSkyRenderer = world.provider.getSkyRenderer() != null;
                useAnalyticalSky = true;
                celestialAlpha = computeCelestialAlpha(
                        rain,
                        smoothCaveFogFactor,
                        true,
                        true,
                        false,
                        hasCustomSkyRenderer
                );
                if (celestialAlpha > 0.001f) {
                    computeMoonPhaseUvRect(world.getMoonPhase(), moonUvScratch);
                }
            }
        } else {
            smoothCaveFogFactor = 0.0f;
            cachedRainStrength = -1.0f;
            cachedTargetCave = 0.0f;
        }

        activeMode = mode;
        activeR = r;
        activeG = g;
        activeB = b;
        activeStart = fogStart;
        activeEnd = fogEnd;
        activeDensity = fogDensity;
        activeCustomFogEnabled = customFogEnabled;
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

        boolean modified = Math.abs(r - origR) > 1e-4f
                || Math.abs(g - origG) > 1e-4f
                || Math.abs(b - origB) > 1e-4f
                || Math.abs(fogStart - origStart) > 1e-3f
                || Math.abs(fogEnd - origEnd) > 1e-3f
                || Math.abs(fogDensity - origDensity) > 1e-4f;

        if (modified) {
            if (mode == 1) {
                GlStateManager.setFogStart(fogStart);
                GlStateManager.setFogEnd(fogEnd);
            } else {
                GlStateManager.setFogDensity(fogDensity);
            }
            fogColorBuf.clear();
            fogColorBuf.put(r).put(g).put(b).put(1.0f).flip();
            GlStateManager.glFog(GL11.GL_FOG_COLOR, fogColorBuf);
        }

        if (backend != null) {
            backend.setFogState(mode, r, g, b, fogStart, fogEnd, fogDensity);
            backend.setCustomFogEnabled(customFogEnabled);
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
