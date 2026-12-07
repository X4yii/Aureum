package com.aureum.engine.pipeline.particle;

import com.aureum.AureumMod;
import com.aureum.engine.WorldRenderer;
import com.aureum.engine.EngineConstants;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.backend.GLStateTracker;
import com.aureum.engine.backend.gl45.FrameSyncManager;
import com.aureum.engine.backend.gl45.GlMatrixCapture;
import com.aureum.engine.backend.gl45.GlShaderUtils;
import com.aureum.engine.backend.gl45.PersistentGlBuffer;
import com.aureum.engine.pipeline.FogStateController;
import com.aureum.features.dynamiclights.GpuLightVolume;
import com.aureum.features.dynamiclights.OpacityVolumeGrid;
import com.aureum.features.dynamiclights.UniformLightBuffer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.entity.Entity;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL42;
import org.lwjgl.system.MemoryUtil;

import java.nio.IntBuffer;
import java.util.Arrays;

public final class FastParticleRenderer {
    public static final int INSTANCE_STRIDE_BYTES = 32;
    public static final int MAX_INSTANCES_PER_FRAME = 16384;
    private static final int MAX_PER_CELL = 24;
    private static final int CELL_TABLE_SIZE = 4096;
    private static final int CELL_TABLE_MASK = CELL_TABLE_SIZE - 1;
    private static final float TWO_PI = (float) (Math.PI * 2.0);

    private static final FastParticleRenderer INSTANCE = new FastParticleRenderer();

    private static final ClassValue<Boolean> IS_STANDARD_PARTICLE = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            try {
                var m = type.getMethod("renderParticle",
                        BufferBuilder.class, Entity.class, float.class,
                        float.class, float.class, float.class, float.class, float.class);
                return m.getDeclaringClass() == Particle.class;
            } catch (NoSuchMethodException e) {
                try {
                    var mSrg = type.getMethod("func_180434_a",
                            BufferBuilder.class, Entity.class, float.class,
                            float.class, float.class, float.class, float.class, float.class);
                    return mSrg.getDeclaringClass() == Particle.class;
                } catch (NoSuchMethodException ex) {
                    return false;
                }
            }
        }
    };

    private final FrameSyncManager syncManager = new FrameSyncManager();
    private final PersistentGlBuffer instanceVbo = new PersistentGlBuffer();
    private final ParticleLightCoords lightCoords = new ParticleLightCoords();
    private final long[] cellKeys = new long[CELL_TABLE_SIZE];
    private final int[] cellStamps = new int[CELL_TABLE_SIZE];
    private final byte[] cellCounts = new byte[CELL_TABLE_SIZE];
    private int currentStamp = 1;

    private boolean initialized = false;
    private boolean initFailed = false;
    private int vaoId = 0;
    private int iboId = 0;
    private int instanceCursor = 0;

    private int programId = 0;
    private int uModelViewProj = -1;
    private int uCamRight = -1;
    private int uCamUp = -1;
    private int uCameraFrac = -1;
    private int uHasDynLights = -1;
    private int uOpacityGrid = -1;
    private int uDynLightGrid = -1;
    private int uLightGridRelOrigin = -1;
    private int uParticleToCamBlock = -1;
    private int uSmoothLight = -1;
    private int uFogMode = -1;
    private int uFogStart = -1;
    private int uFogEnd = -1;
    private int uFogDensity = -1;
    private int uCustomFogEnabled = -1;
    private int uFogColor = -1;
    private int uSkyFogEnabled = -1;
    private int uSkyColor = -1;
    private int uSkyPlaneInvDist = -1;
    private int uSunriseColor = -1;
    private int uSunDir = -1;
    private int uCelestialAlpha = -1;
    private int uMoonUvRect = -1;
    private int uAtlas = -1;
    private int uLightmap = -1;
    private int uSunTex = -1;
    private int uMoonTex = -1;

    private final float[] mvp = new float[16];
    private float layerRotX, layerRotZ, layerRotYZ, layerRotXY, layerRotXZ;
    private int queuedCount = 0;
    private boolean wroteParticlesThisFrame = false;
    private boolean frameUniformsUploaded = false;
    private int cachedFogMode = -1;
    private float cachedFogR = Float.NaN, cachedFogG = Float.NaN, cachedFogB = Float.NaN;
    private float cachedFogStart = Float.NaN, cachedFogEnd = Float.NaN, cachedFogDensity = Float.NaN;
    private int cachedCustomFogEnabled = -1;
    private int cachedSkyFogEnabled = -1;
    private float cachedSkyR = Float.NaN, cachedSkyG = Float.NaN, cachedSkyB = Float.NaN;
    private float cachedSkyPlaneInvDist = Float.NaN;
    private float cachedSunriseR = Float.NaN, cachedSunriseG = Float.NaN, cachedSunriseB = Float.NaN, cachedSunriseA = Float.NaN;
    private float cachedSunDirX = Float.NaN, cachedSunDirY = Float.NaN, cachedSunDirZ = Float.NaN;
    private float cachedCelestialAlpha = Float.NaN;
    private float cachedMoonUMin = Float.NaN, cachedMoonVMin = Float.NaN, cachedMoonUMax = Float.NaN, cachedMoonVMax = Float.NaN;
    private int cachedHasDynLights = -1;
    private int cachedSmoothLight = -1;

    private FastParticleRenderer() {
    }

    public static FastParticleRenderer getInstance() {
        return INSTANCE;
    }

    public static boolean isStandardParticleClass(Class<?> cls) {
        return IS_STANDARD_PARTICLE.get(cls);
    }

    public void beginFrame() {
        instanceCursor = 0;
        queuedCount = 0;
        wroteParticlesThisFrame = false;
        frameUniformsUploaded = false;
    }

    public void finishFrame() {
        if (initialized && wroteParticlesThisFrame && syncManager.isFrameOpen()) {
            syncManager.finishFrame();
            wroteParticlesThisFrame = false;
        }
    }

    public void beginRenderParticles() {
        advanceCellStamp();
        queuedCount = 0;
    }

    private void advanceCellStamp() {
        currentStamp++;
        if (currentStamp == 0) {
            Arrays.fill(cellStamps, 0);
            currentStamp = 1;
        }
    }

    public boolean tryEnqueue(
            Particle particle,
            Entity entityIn,
            float partialTicks,
            float rotX, float rotZ, float rotYZ, float rotXY, float rotXZ
    ) {
        if (!AureumMod.getConfig().enableFastParticles || !WorldRenderer.getInstance().isActive()) {
            return false;
        }
        if (!(particle instanceof ParticleAccessor acc) || !isStandardParticleClass(particle.getClass())) {
            return false;
        }
        if (initFailed) {
            return false;
        }
        if (!initialized) {
            initializeGl();
            if (initFailed) {
                return false;
            }
        }
        if (!wroteParticlesThisFrame) {
            if (syncManager.isFrameOpen()) {
                syncManager.finishFrame();
            }
            if (!syncManager.waitForCurrentSlot()) {
                return false;
            }
            syncManager.beginFrame();
            wroteParticlesThisFrame = true;
        }
        if (!syncManager.isFrameOpen() || instanceCursor >= MAX_INSTANCES_PER_FRAME) {
            return false;
        }

        double px = acc.aureum$getPrevPosX() + (acc.aureum$getPosX() - acc.aureum$getPrevPosX()) * partialTicks;
        double py = acc.aureum$getPrevPosY() + (acc.aureum$getPosY() - acc.aureum$getPrevPosY()) * partialTicks;
        double pz = acc.aureum$getPrevPosZ() + (acc.aureum$getPosZ() - acc.aureum$getPrevPosZ()) * partialTicks;

        if (!tryAcquireCellSlot((int) Math.floor(px) >> 1, (int) Math.floor(py) >> 1, (int) Math.floor(pz) >> 1)) {
            return true;
        }

        this.layerRotX = rotX;
        this.layerRotZ = rotZ;
        this.layerRotYZ = rotYZ;
        this.layerRotXY = rotXY;
        this.layerRotXZ = rotXZ;

        float rx = (float) (px - Particle.interpPosX);
        float ry = (float) (py - Particle.interpPosY);
        float rz = (float) (pz - Particle.interpPosZ);

        TextureAtlasSprite sprite = acc.aureum$getParticleTexture();
        float minU, minV, maxU, maxV;
        if (sprite != null) {
            minU = sprite.getMinU();
            maxU = sprite.getMaxU();
            minV = sprite.getMinV();
            maxV = sprite.getMaxV();
        } else {
            int tx = acc.aureum$getTexIndexX();
            int ty = acc.aureum$getTexIndexY();
            minU = tx / 16.0f;
            maxU = minU + 0.0624375f;
            minV = ty / 16.0f;
            maxV = minV + 0.0624375f;
        }

        int light = particle.getBrightnessForRender(partialTicks);
        int sky = Math.max(0, Math.min(15, (light >> 20) & 0xFFFF));
        int block = Math.max(0, Math.min(15, (light >> 4) & 0xFF));

        float angle = 0.0f;
        float curAngle = acc.aureum$getAngle();
        if (curAngle != 0.0f || acc.aureum$getPrevAngle() != 0.0f) {
            angle = acc.aureum$getPrevAngle() + (curAngle - acc.aureum$getPrevAngle()) * partialTicks;
        }

        int slotIndex = syncManager.getCurrentFrameSlot();
        long dstAddr = instanceVbo.getMappedAddress() + ((long) slotIndex * MAX_INSTANCES_PER_FRAME + instanceCursor) * INSTANCE_STRIDE_BYTES;
        writeInstance(
                dstAddr,
                rx, ry, rz,
                acc.aureum$getScale(),
                minU, minV, maxU, maxV,
                acc.aureum$getRed(), acc.aureum$getGreen(), acc.aureum$getBlue(), acc.aureum$getAlpha(),
                block * 17, sky * 17,
                angle
        );

        instanceCursor++;
        queuedCount++;
        return true;
    }

    public static void writeInstance(
            long dstAddr,
            float rx, float ry, float rz, float scale,
            float minU, float minV, float maxU, float maxV,
            float r, float g, float b, float a,
            int block255, int sky255, float angleRad
    ) {
        MemoryUtil.memPutFloat(dstAddr, rx);
        MemoryUtil.memPutFloat(dstAddr + 4, ry);
        MemoryUtil.memPutFloat(dstAddr + 8, rz);
        MemoryUtil.memPutFloat(dstAddr + 12, scale);

        MemoryUtil.memPutShort(dstAddr + 16, (short) (Math.max(0.0f, Math.min(1.0f, minU)) * 65535.0f));
        MemoryUtil.memPutShort(dstAddr + 18, (short) (Math.max(0.0f, Math.min(1.0f, minV)) * 65535.0f));
        MemoryUtil.memPutShort(dstAddr + 20, (short) (Math.max(0.0f, Math.min(1.0f, maxU)) * 65535.0f));
        MemoryUtil.memPutShort(dstAddr + 22, (short) (Math.max(0.0f, Math.min(1.0f, maxV)) * 65535.0f));

        int cr = Math.max(0, Math.min(255, Math.round(r * 255.0f)));
        int cg = Math.max(0, Math.min(255, Math.round(g * 255.0f)));
        int cb = Math.max(0, Math.min(255, Math.round(b * 255.0f)));
        int ca = Math.max(0, Math.min(255, Math.round(a * 255.0f)));
        MemoryUtil.memPutInt(dstAddr + 24, cr | (cg << 8) | (cb << 16) | (ca << 24));

        MemoryUtil.memPutByte(dstAddr + 28, (byte) Math.max(0, Math.min(255, block255)));
        MemoryUtil.memPutByte(dstAddr + 29, (byte) Math.max(0, Math.min(255, sky255)));
        float wrapped = angleRad % TWO_PI;
        if (wrapped > Math.PI) {
            wrapped -= TWO_PI;
        } else if (wrapped < -Math.PI) {
            wrapped += TWO_PI;
        }
        float normAngle = Math.max(-1.0f, Math.min(1.0f, wrapped / (float) Math.PI));
        MemoryUtil.memPutShort(dstAddr + 30, (short) Math.round(normAngle * 32767.0f));
    }

    public boolean tryAcquireCellSlot(int cx, int cy, int cz) {
        long packedKey = (((long) cx & 0x1FFFFFL) << 42) | (((long) cz & 0x1FFFFFL) << 21) | ((long) cy & 0x1FFFFFL);
        int hash = (int) (packedKey ^ (packedKey >>> 32));
        hash ^= (hash >>> 16);
        int idx = hash & CELL_TABLE_MASK;
        for (int probe = 0; probe < 8; probe++) {
            int i = (idx + probe) & CELL_TABLE_MASK;
            if (cellStamps[i] != currentStamp) {
                cellStamps[i] = currentStamp;
                cellKeys[i] = packedKey;
                cellCounts[i] = 1;
                return true;
            }
            if (cellKeys[i] == packedKey) {
                int count = cellCounts[i] & 0xFF;
                if (count >= MAX_PER_CELL) {
                    return false;
                }
                cellCounts[i] = (byte) (count + 1);
                return true;
            }
        }
        return true;
    }

    public void flushLayer() {
        advanceCellStamp();
        if (queuedCount <= 0 || !initialized || initFailed || !syncManager.isFrameOpen()) {
            queuedCount = 0;
            return;
        }
        int count = queuedCount;
        int startInstance = instanceCursor - count;
        queuedCount = 0;

        GlMatrixCapture.copyLastMvp(mvp);
        WorldRenderer renderer = WorldRenderer.getInstance();
        renderer.ensureFogCapturedForFrame();
        Minecraft mc = Minecraft.getMinecraft();
        try (GLStateTracker.Scope ignored = GLStateTracker.pushMdiState()) {
            boolean dynLightsBound = false;
            boolean celestialBound = false;
            try {
                boolean hasActiveLights = renderer.getActiveDynamicLightCount() > 0
                        && AureumMod.getConfig().dynamicLightMode != com.aureum.config.EngineConfig.DynamicLightMode.OFF;
                dynLightsBound = hasActiveLights && renderer.bindDynamicLightsUbo();
                if (dynLightsBound) {
                    renderer.bindDynamicLightVolume();
                }

                FogStateController fog = renderer.getFogController();
                boolean bindCelestial = fog.isActiveSkyFogEnabled() && fog.getActiveCelestialAlpha() > 0.001f;
                if (bindCelestial) {
                    FogStateController.bindCelestialTextures();
                    celestialBound = true;
                }

                GL20.glUseProgram(programId);
                if (!frameUniformsUploaded) {
                    GL20.glUniformMatrix4fv(uModelViewProj, false, mvp);
                    GL20.glUniform3f(uCamRight, layerRotX, 0.0f, layerRotYZ);
                    GL20.glUniform3f(uCamUp, layerRotXY, layerRotZ, layerRotXZ);
                    CameraState cam = renderer.getLastCamera();
                    OpacityVolumeGrid opGrid = renderer.getOpacityVolumeGrid();
                    int gridOx = opGrid != null ? opGrid.getOriginX() : 0;
                    int gridOy = opGrid != null ? opGrid.getOriginY() : 0;
                    int gridOz = opGrid != null ? opGrid.getOriginZ() : 0;
                    double camX = cam != null ? cam.x() : Particle.interpPosX;
                    double camY = cam != null ? cam.y() : Particle.interpPosY;
                    double camZ = cam != null ? cam.z() : Particle.interpPosZ;
                    lightCoords.update(Particle.interpPosX, Particle.interpPosY, Particle.interpPosZ, camX, camY, camZ, gridOx, gridOy, gridOz);

                    if (uCameraFrac >= 0) {
                        GL20.glUniform3f(uCameraFrac, lightCoords.getOriginFracX(), lightCoords.getOriginFracY(), lightCoords.getOriginFracZ());
                    }
                    int wantDyn = dynLightsBound ? 1 : 0;
                    if (uHasDynLights >= 0 && wantDyn != cachedHasDynLights) {
                        GL20.glUniform1i(uHasDynLights, wantDyn);
                        cachedHasDynLights = wantDyn;
                    }
                    if (dynLightsBound) {
                        if (uLightGridRelOrigin >= 0 && opGrid != null) {
                            GL20.glUniform3i(
                                    uLightGridRelOrigin,
                                    lightCoords.getGridRelOriginX(),
                                    lightCoords.getGridRelOriginY(),
                                    lightCoords.getGridRelOriginZ()
                            );
                        }
                        if (uParticleToCamBlock >= 0) {
                            GL20.glUniform3f(
                                    uParticleToCamBlock,
                                    lightCoords.getCamRelOffsetX(),
                                    lightCoords.getCamRelOffsetY(),
                                    lightCoords.getCamRelOffsetZ()
                            );
                        }
                        int wantSmooth = mc.gameSettings.ambientOcclusion != 0 ? 1 : 0;
                        if (uSmoothLight >= 0 && wantSmooth != cachedSmoothLight) {
                            GL20.glUniform1i(uSmoothLight, wantSmooth);
                            cachedSmoothLight = wantSmooth;
                        }
                    }

                    int fogMode = fog.getActiveMode();
                    float fR = fog.getActiveR();
                    float fG = fog.getActiveG();
                    float fB = fog.getActiveB();
                    float fS = fog.getActiveStart();
                    float fE = fog.getActiveEnd();
                    float fD = fog.getActiveDensity();
                    if (fogMode != cachedFogMode || fR != cachedFogR || fG != cachedFogG || fB != cachedFogB
                            || fS != cachedFogStart || fE != cachedFogEnd || fD != cachedFogDensity) {
                        GL20.glUniform1i(uFogMode, fogMode);
                        if (fogMode != 0) {
                            GL20.glUniform4f(uFogColor, fR, fG, fB, 1.0f);
                            GL20.glUniform1f(uFogStart, fS);
                            GL20.glUniform1f(uFogEnd, fE);
                            GL20.glUniform1f(uFogDensity, fD);
                        }
                        cachedFogMode = fogMode;
                        cachedFogR = fR;
                        cachedFogG = fG;
                        cachedFogB = fB;
                        cachedFogStart = fS;
                        cachedFogEnd = fE;
                        cachedFogDensity = fD;
                    }
                    int customFogInt = fog.isActiveCustomFogEnabled() ? 1 : 0;
                    if (uCustomFogEnabled >= 0 && customFogInt != cachedCustomFogEnabled) {
                        GL20.glUniform1i(uCustomFogEnabled, customFogInt);
                        cachedCustomFogEnabled = customFogInt;
                    }
                    int skyEnabled = fog.isActiveSkyFogEnabled() ? 1 : 0;
                    float skyR = fog.getActiveSkyR();
                    float skyG = fog.getActiveSkyG();
                    float skyB = fog.getActiveSkyB();
                    float skyPlaneInvDist = fog.getActiveSkyPlaneInvDist();
                    float sunR = fog.getActiveSunriseR();
                    float sunG = fog.getActiveSunriseG();
                    float sunB = fog.getActiveSunriseB();
                    float sunA = fog.getActiveSunriseA();
                    float sunX = fog.getActiveSunDirX();
                    float sunY = fog.getActiveSunDirY();
                    float sunZ = fog.getActiveSunDirZ();
                    float celAlpha = fog.getActiveCelestialAlpha();
                    float moonUMin = fog.getActiveMoonUMin();
                    float moonVMin = fog.getActiveMoonVMin();
                    float moonUMax = fog.getActiveMoonUMax();
                    float moonVMax = fog.getActiveMoonVMax();
                    if (uSkyFogEnabled >= 0 && (skyEnabled != cachedSkyFogEnabled
                            || (skyEnabled != 0 && (skyR != cachedSkyR || skyG != cachedSkyG || skyB != cachedSkyB
                            || skyPlaneInvDist != cachedSkyPlaneInvDist
                            || sunR != cachedSunriseR || sunG != cachedSunriseG || sunB != cachedSunriseB || sunA != cachedSunriseA
                            || sunX != cachedSunDirX || sunY != cachedSunDirY || sunZ != cachedSunDirZ
                            || celAlpha != cachedCelestialAlpha
                            || moonUMin != cachedMoonUMin || moonVMin != cachedMoonVMin
                            || moonUMax != cachedMoonUMax || moonVMax != cachedMoonVMax)))) {
                        GL20.glUniform1i(uSkyFogEnabled, skyEnabled);
                        if (skyEnabled != 0) {
                            if (uSkyColor >= 0) {
                                GL20.glUniform3f(uSkyColor, skyR, skyG, skyB);
                            }
                            if (uSkyPlaneInvDist >= 0) {
                                GL20.glUniform1f(uSkyPlaneInvDist, skyPlaneInvDist);
                            }
                            if (uSunriseColor >= 0) {
                                GL20.glUniform4f(uSunriseColor, sunR, sunG, sunB, sunA);
                            }
                            if (uSunDir >= 0) {
                                GL20.glUniform3f(uSunDir, sunX, sunY, sunZ);
                            }
                            if (uCelestialAlpha >= 0) {
                                GL20.glUniform1f(uCelestialAlpha, celAlpha);
                            }
                            if (uMoonUvRect >= 0) {
                                GL20.glUniform4f(uMoonUvRect, moonUMin, moonVMin, moonUMax, moonVMax);
                            }
                            cachedSkyR = skyR;
                            cachedSkyG = skyG;
                            cachedSkyB = skyB;
                            cachedSkyPlaneInvDist = skyPlaneInvDist;
                            cachedSunriseR = sunR;
                            cachedSunriseG = sunG;
                            cachedSunriseB = sunB;
                            cachedSunriseA = sunA;
                            cachedSunDirX = sunX;
                            cachedSunDirY = sunY;
                            cachedSunDirZ = sunZ;
                            cachedCelestialAlpha = celAlpha;
                            cachedMoonUMin = moonUMin;
                            cachedMoonVMin = moonVMin;
                            cachedMoonUMax = moonUMax;
                            cachedMoonVMax = moonVMax;
                        } else if (uCelestialAlpha >= 0 && cachedCelestialAlpha != 0.0f) {
                            GL20.glUniform1f(uCelestialAlpha, 0.0f);
                            cachedCelestialAlpha = 0.0f;
                        }
                        cachedSkyFogEnabled = skyEnabled;
                    }
                    frameUniformsUploaded = true;
                }

                int slotIndex = syncManager.getCurrentFrameSlot();
                int baseInstance = slotIndex * MAX_INSTANCES_PER_FRAME + startInstance;
                instanceVbo.flushRange((long) baseInstance * INSTANCE_STRIDE_BYTES, (long) count * INSTANCE_STRIDE_BYTES);
                GL30.glBindVertexArray(vaoId);
                GL42.glDrawElementsInstancedBaseInstance(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_INT, 0L, count, baseInstance);
            } finally {
                if (celestialBound) {
                    FogStateController.unbindCelestialTextures();
                }
                if (dynLightsBound) {
                    renderer.unbindDynamicLightVolume();
                    renderer.unbindDynamicLightsUbo();
                }
            }
        }
    }

    private void bindInstanceAttributes() {
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, INSTANCE_STRIDE_BYTES, 0L);
        GL20.glVertexAttribPointer(1, 1, GL11.GL_FLOAT, false, INSTANCE_STRIDE_BYTES, 12L);
        GL20.glVertexAttribPointer(2, 4, GL11.GL_UNSIGNED_SHORT, true, INSTANCE_STRIDE_BYTES, 16L);
        GL20.glVertexAttribPointer(3, 4, GL11.GL_UNSIGNED_BYTE, true, INSTANCE_STRIDE_BYTES, 24L);
        GL20.glVertexAttribPointer(4, 2, GL11.GL_UNSIGNED_BYTE, true, INSTANCE_STRIDE_BYTES, 28L);
        GL20.glVertexAttribPointer(5, 1, GL11.GL_SHORT, true, INSTANCE_STRIDE_BYTES, 30L);
    }

    private void initializeGl() {
        try {
            String vert = GlShaderUtils.loadResource("/assets/aureum/shaders/particle.vert");
            String frag = GlShaderUtils.injectSkyFogDefines(
                    GlShaderUtils.loadResource("/assets/aureum/shaders/particle.frag"),
                    FogStateController.SKY_FOG_BLEND_END,
                    null
            );
            programId = GlShaderUtils.linkProgram(vert, frag);

            uModelViewProj = GL20.glGetUniformLocation(programId, "uModelViewProj");
            uCamRight = GL20.glGetUniformLocation(programId, "uCamRight");
            uCamUp = GL20.glGetUniformLocation(programId, "uCamUp");
            uCameraFrac = GL20.glGetUniformLocation(programId, "uCameraFrac");
            uHasDynLights = GL20.glGetUniformLocation(programId, "uHasDynLights");
            uDynLightGrid = GL20.glGetUniformLocation(programId, "uDynLightGrid");
            uOpacityGrid = GL20.glGetUniformLocation(programId, "uOpacityGrid");
            uLightGridRelOrigin = GL20.glGetUniformLocation(programId, "uLightGridRelOrigin");
            uParticleToCamBlock = GL20.glGetUniformLocation(programId, "uParticleToCamBlock");
            uSmoothLight = GL20.glGetUniformLocation(programId, "uSmoothLight");
            int uboIdx = GL31.glGetUniformBlockIndex(programId, "DynamicLightsUBO");
            if (uboIdx != GL31.GL_INVALID_INDEX) {
                GL31.glUniformBlockBinding(programId, uboIdx, UniformLightBuffer.UBO_BINDING);
            }
            uFogMode = GL20.glGetUniformLocation(programId, "uFogMode");
            uFogStart = GL20.glGetUniformLocation(programId, "uFogStart");
            uFogEnd = GL20.glGetUniformLocation(programId, "uFogEnd");
            uFogDensity = GL20.glGetUniformLocation(programId, "uFogDensity");
            uCustomFogEnabled = GL20.glGetUniformLocation(programId, "uCustomFogEnabled");
            uFogColor = GL20.glGetUniformLocation(programId, "uFogColor");
            uSkyFogEnabled = GL20.glGetUniformLocation(programId, "uSkyFogEnabled");
            uSkyColor = GL20.glGetUniformLocation(programId, "uSkyColor");
            uSkyPlaneInvDist = GL20.glGetUniformLocation(programId, "uSkyPlaneInvDist");
            uSunriseColor = GL20.glGetUniformLocation(programId, "uSunriseColor");
            uSunDir = GL20.glGetUniformLocation(programId, "uSunDir");
            uCelestialAlpha = GL20.glGetUniformLocation(programId, "uCelestialAlpha");
            uMoonUvRect = GL20.glGetUniformLocation(programId, "uMoonUvRect");
            uAtlas = GL20.glGetUniformLocation(programId, "uAtlas");
            uLightmap = GL20.glGetUniformLocation(programId, "uLightmap");
            uSunTex = GL20.glGetUniformLocation(programId, "uSunTex");
            uMoonTex = GL20.glGetUniformLocation(programId, "uMoonTex");

            GL20.glUseProgram(programId);
            if (uAtlas >= 0) {
                GL20.glUniform1i(uAtlas, 0);
            }
            if (uLightmap >= 0) {
                GL20.glUniform1i(uLightmap, 1);
            }
            if (uDynLightGrid >= 0) {
                GL20.glUniform1i(uDynLightGrid, GpuLightVolume.DYN_LIGHT_TEX_UNIT);
            }
            if (uOpacityGrid >= 0) {
                GL20.glUniform1i(uOpacityGrid, GpuLightVolume.OPACITY_TEX_UNIT);
            }
            if (uSunTex >= 0) {
                GL20.glUniform1i(uSunTex, FogStateController.SUN_TEX_UNIT);
            }
            if (uMoonTex >= 0) {
                GL20.glUniform1i(uMoonTex, FogStateController.MOON_TEX_UNIT);
            }
            GL20.glUseProgram(0);

            long totalBytes = (long) MAX_INSTANCES_PER_FRAME * INSTANCE_STRIDE_BYTES * EngineConstants.FRAMES_IN_FLIGHT;
            instanceVbo.allocate(totalBytes);

            int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
            int prevArray = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
            vaoId = GL30.glGenVertexArrays();
            iboId = GL15.glGenBuffers();

            try {
                GL30.glBindVertexArray(vaoId);
                GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, instanceVbo.getBufferId());
                GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, iboId);
                IntBuffer ib = MemoryUtil.memAllocInt(6);
                try {
                    ib.put(new int[]{0, 1, 2, 2, 3, 0}).flip();
                    GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, ib, GL15.GL_STATIC_DRAW);
                } finally {
                    MemoryUtil.memFree(ib);
                }

                for (int attr = 0; attr <= 5; attr++) {
                    GL20.glEnableVertexAttribArray(attr);
                    GL33.glVertexAttribDivisor(attr, 1);
                }
                bindInstanceAttributes();
            } finally {
                GL30.glBindVertexArray(prevVao);
                GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevArray);
            }
            initialized = true;
        } catch (Throwable t) {
            AureumMod.LOGGER.error("Failed initializing FastParticleRenderer; falling back to vanilla particles.", t);
            destroy();
            initFailed = true;
        }
    }

    public boolean isAcceptingParticles() {
        return !initFailed && instanceCursor < MAX_INSTANCES_PER_FRAME;
    }

    public void destroy() {
        syncManager.waitForAllSlots();
        syncManager.destroy();
        instanceVbo.destroy();
        if (iboId != 0) {
            GL15.glDeleteBuffers(iboId);
            iboId = 0;
        }
        if (vaoId != 0) {
            GL30.glDeleteVertexArrays(vaoId);
            vaoId = 0;
        }
        if (programId != 0) {
            GL20.glDeleteProgram(programId);
            programId = 0;
        }
        initialized = false;
        initFailed = false;
        instanceCursor = 0;
        queuedCount = 0;
        cachedFogMode = -1;
        cachedCustomFogEnabled = -1;
        cachedSkyFogEnabled = -1;
        cachedSkyPlaneInvDist = Float.NaN;
        cachedCelestialAlpha = Float.NaN;
        cachedHasDynLights = -1;
        cachedSmoothLight = -1;
    }
}
