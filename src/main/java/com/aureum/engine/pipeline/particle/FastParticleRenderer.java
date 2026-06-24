package com.aureum.engine.pipeline.particle;

import com.aureum.AureumMod;
import com.aureum.engine.AureumWorldRenderer;
import com.aureum.engine.EngineConstants;
import com.aureum.engine.backend.CameraState;
import com.aureum.engine.backend.gl45.FrameSyncManager;
import com.aureum.engine.backend.gl45.GlMatrixCapture;
import com.aureum.engine.backend.gl45.GlShaderUtils;
import com.aureum.engine.pipeline.FogStateController;
import com.aureum.features.dynamiclights.GpuLightVolume;
import com.aureum.features.dynamiclights.OpacityVolumeGrid;
import com.aureum.features.dynamiclights.UniformLightBuffer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.entity.Entity;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL44;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;

/**
 * GPU-instanced particle renderer (1 glDrawElementsInstanced per FX layer)
 * synchronized with triple-buffered glFenceSync via FrameSyncManager.
 */
public final class FastParticleRenderer {
    public static final int INSTANCE_STRIDE_BYTES = 32;
    public static final int MAX_INSTANCES_PER_FRAME = 16384;
    private static final int MAX_PER_CELL = 24;
    private static final int CELL_TABLE_SIZE = 4096;
    private static final int CELL_TABLE_MASK = CELL_TABLE_SIZE - 1;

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
    private final int[] cellKeys = new int[CELL_TABLE_SIZE];
    private final int[] cellStamps = new int[CELL_TABLE_SIZE];
    private final byte[] cellCounts = new byte[CELL_TABLE_SIZE];
    private int currentStamp = 1;

    private boolean initialized = false;
    private boolean initFailed = false;
    private int vaoId = 0;
    private int vboId = 0;
    private int iboId = 0;
    private ByteBuffer mapped;
    private long mappedAddress = 0L;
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
    private int uSmoothLight = -1;
    private int uFogMode = -1;
    private int uFogStart = -1;
    private int uFogEnd = -1;
    private int uFogDensity = -1;
    private int uFogColor = -1;
    private int uAtlas = -1;
    private int uLightmap = -1;

    private final float[] mvp = new float[16];
    private float layerRotX, layerRotZ, layerRotYZ, layerRotXY, layerRotXZ;
    private int queuedCount = 0;

    private FastParticleRenderer() {
    }

    public static FastParticleRenderer getInstance() {
        return INSTANCE;
    }

    public static boolean isStandardParticleClass(Class<?> cls) {
        return IS_STANDARD_PARTICLE.get(cls);
    }

    /**
     * Advances the triple-buffered particle ring slot once per frame and waits on its GPU fence.
     */
    public void beginFrame() {
        if (initialized) {
            if (syncManager.isFrameOpen()) {
                syncManager.finishFrame();
            }
            syncManager.waitForCurrentSlot();
            syncManager.beginFrame();
        }
        instanceCursor = 0;
        queuedCount = 0;
    }

    public void finishFrame() {
        if (initialized && syncManager.isFrameOpen()) {
            syncManager.finishFrame();
        }
    }

    /**
     * Resets the per-pass overdraw cell grid without rotating the GPU buffer slot,
     * allowing multiple particle render passes within the same frame safely.
     */
    public void beginRenderParticles() {
        currentStamp++;
        if (currentStamp == 0) {
            java.util.Arrays.fill(cellStamps, 0);
            currentStamp = 1;
        }
        queuedCount = 0;
    }

    public boolean tryEnqueue(
            Particle particle,
            Entity entityIn,
            float partialTicks,
            float rotX, float rotZ, float rotYZ, float rotXY, float rotXZ
    ) {
        if (!AureumMod.getConfig().enableFastParticles || !AureumWorldRenderer.getInstance().isActive()) {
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
            syncManager.beginFrame();
        }
        if (instanceCursor >= MAX_INSTANCES_PER_FRAME) {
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
        int sky = (light >> 20) & 0xF;
        int block = (light >> 4) & 0xF;

        float angle = 0.0f;
        float curAngle = acc.aureum$getAngle();
        if (curAngle != 0.0f || acc.aureum$getPrevAngle() != 0.0f) {
            angle = acc.aureum$getPrevAngle() + (curAngle - acc.aureum$getPrevAngle()) * partialTicks;
        }

        int slotIndex = syncManager.getCurrentFrameSlot();
        long dstAddr = mappedAddress + ((long) slotIndex * MAX_INSTANCES_PER_FRAME + instanceCursor) * INSTANCE_STRIDE_BYTES;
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

        MemoryUtil.memPutByte(dstAddr + 28, (byte) (block255 & 0xFF));
        MemoryUtil.memPutByte(dstAddr + 29, (byte) (sky255 & 0xFF));
        float normAngle = Math.max(-1.0f, Math.min(1.0f, angleRad / (float) Math.PI));
        MemoryUtil.memPutShort(dstAddr + 30, (short) Math.round(normAngle * 32767.0f));
    }

    public boolean tryAcquireCellSlot(int cx, int cy, int cz) {
        int key = (cx * 73856093) ^ (cy * 19349663) ^ (cz * 83492791);
        int idx = key & CELL_TABLE_MASK;
        for (int probe = 0; probe < 8; probe++) {
            int i = (idx + probe) & CELL_TABLE_MASK;
            if (cellStamps[i] != currentStamp) {
                cellStamps[i] = currentStamp;
                cellKeys[i] = key;
                cellCounts[i] = 1;
                return true;
            }
            if (cellKeys[i] == key) {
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
        if (queuedCount <= 0 || !initialized || initFailed) {
            queuedCount = 0;
            return;
        }
        int count = queuedCount;
        int startInstance = instanceCursor - count;
        queuedCount = 0;

        GlMatrixCapture.captureMvp(mvp);
        AureumWorldRenderer aureum = AureumWorldRenderer.getInstance();
        Minecraft mc = Minecraft.getMinecraft();
        mc.entityRenderer.enableLightmap();
        boolean dynLightsBound = aureum.bindDynamicLightsUbo();
        if (dynLightsBound) {
            aureum.bindDynamicLightVolume();
        }

        GL20.glUseProgram(programId);
        GL20.glUniformMatrix4fv(uModelViewProj, false, mvp);
        GL20.glUniform3f(uCamRight, layerRotX, 0.0f, layerRotYZ);
        GL20.glUniform3f(uCamUp, layerRotXY, layerRotZ, layerRotXZ);
        CameraState cam = aureum.getLastCamera();
        if (uCameraFrac >= 0) {
            if (cam != null) {
                float fx = (float) (cam.x() - Math.floor(cam.x()));
                float fy = (float) (cam.y() - Math.floor(cam.y()));
                float fz = (float) (cam.z() - Math.floor(cam.z()));
                GL20.glUniform3f(uCameraFrac, fx, fy, fz);
            } else {
                GL20.glUniform3f(uCameraFrac, 0.0f, 0.0f, 0.0f);
            }
        }
        if (uHasDynLights >= 0) {
            GL20.glUniform1i(uHasDynLights, dynLightsBound ? 1 : 0);
        }
        if (uDynLightGrid >= 0) {
            GL20.glUniform1i(uDynLightGrid, GpuLightVolume.DYN_LIGHT_TEX_UNIT);
        }
        if (uOpacityGrid >= 0) {
            GL20.glUniform1i(uOpacityGrid, GpuLightVolume.OPACITY_TEX_UNIT);
        }
        if (uLightGridRelOrigin >= 0 && cam != null) {
            OpacityVolumeGrid opGrid = aureum.getOpacityVolumeGrid();
            if (opGrid != null) {
                int camBx = (int) Math.floor(cam.x());
                int camBy = (int) Math.floor(cam.y());
                int camBz = (int) Math.floor(cam.z());
                GL20.glUniform3i(
                        uLightGridRelOrigin,
                        opGrid.getOriginX() - camBx,
                        opGrid.getOriginY() - camBy,
                        opGrid.getOriginZ() - camBz
                );
            }
        }
        if (uSmoothLight >= 0) {
            GL20.glUniform1i(uSmoothLight, mc.gameSettings.ambientOcclusion != 0 ? 1 : 0);
        }
        GL20.glUniform1i(uAtlas, 0);
        GL20.glUniform1i(uLightmap, 1);

        FogStateController fog = aureum.getFogController();
        int fogMode = fog.getActiveMode();
        GL20.glUniform1i(uFogMode, fogMode);
        if (fogMode != 0) {
            GL20.glUniform4f(uFogColor, fog.getActiveR(), fog.getActiveG(), fog.getActiveB(), 1.0f);
            GL20.glUniform1f(uFogStart, fog.getActiveStart());
            GL20.glUniform1f(uFogEnd, fog.getActiveEnd());
            GL20.glUniform1f(uFogDensity, fog.getActiveDensity());
        }

        int slotIndex = syncManager.getCurrentFrameSlot();
        GL42.glMemoryBarrier(GL44.GL_CLIENT_MAPPED_BUFFER_BARRIER_BIT | GL42.GL_VERTEX_ATTRIB_ARRAY_BARRIER_BIT);
        GL30.glBindVertexArray(vaoId);
        long baseOffset = ((long) slotIndex * MAX_INSTANCES_PER_FRAME + startInstance) * INSTANCE_STRIDE_BYTES;
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId);
        bindInstanceAttributes(baseOffset);
        GL31.glDrawElementsInstanced(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_INT, 0L, count);

        GL30.glBindVertexArray(0);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        GL20.glUseProgram(0);
        if (dynLightsBound) {
            aureum.unbindDynamicLightVolume();
            aureum.unbindDynamicLightsUbo();
        }
        mc.entityRenderer.disableLightmap();
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
    }

    private void bindInstanceAttributes(long baseOffset) {
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, INSTANCE_STRIDE_BYTES, baseOffset);
        GL20.glVertexAttribPointer(1, 1, GL11.GL_FLOAT, false, INSTANCE_STRIDE_BYTES, baseOffset + 12);
        GL20.glVertexAttribPointer(2, 4, GL11.GL_UNSIGNED_SHORT, true, INSTANCE_STRIDE_BYTES, baseOffset + 16);
        GL20.glVertexAttribPointer(3, 4, GL11.GL_UNSIGNED_BYTE, true, INSTANCE_STRIDE_BYTES, baseOffset + 24);
        GL20.glVertexAttribPointer(4, 2, GL11.GL_UNSIGNED_BYTE, true, INSTANCE_STRIDE_BYTES, baseOffset + 28);
        GL20.glVertexAttribPointer(5, 1, GL11.GL_SHORT, true, INSTANCE_STRIDE_BYTES, baseOffset + 30);
    }

    private void initializeGl() {
        try {
            String vert = GlShaderUtils.loadResource("/assets/aureum/shaders/particle.vert");
            String frag = GlShaderUtils.loadResource("/assets/aureum/shaders/particle.frag");
            programId = GlShaderUtils.linkProgram(vert, frag);

            uModelViewProj = GL20.glGetUniformLocation(programId, "uModelViewProj");
            uCamRight = GL20.glGetUniformLocation(programId, "uCamRight");
            uCamUp = GL20.glGetUniformLocation(programId, "uCamUp");
            uCameraFrac = GL20.glGetUniformLocation(programId, "uCameraFrac");
            uHasDynLights = GL20.glGetUniformLocation(programId, "uHasDynLights");
            uDynLightGrid = GL20.glGetUniformLocation(programId, "uDynLightGrid");
            uOpacityGrid = GL20.glGetUniformLocation(programId, "uOpacityGrid");
            uLightGridRelOrigin = GL20.glGetUniformLocation(programId, "uLightGridRelOrigin");
            uSmoothLight = GL20.glGetUniformLocation(programId, "uSmoothLight");
            int uboIdx = GL31.glGetUniformBlockIndex(programId, "DynamicLightsUBO");
            if (uboIdx != GL31.GL_INVALID_INDEX) {
                GL31.glUniformBlockBinding(programId, uboIdx, UniformLightBuffer.UBO_BINDING);
            }
            uFogMode = GL20.glGetUniformLocation(programId, "uFogMode");
            uFogStart = GL20.glGetUniformLocation(programId, "uFogStart");
            uFogEnd = GL20.glGetUniformLocation(programId, "uFogEnd");
            uFogDensity = GL20.glGetUniformLocation(programId, "uFogDensity");
            uFogColor = GL20.glGetUniformLocation(programId, "uFogColor");
            uAtlas = GL20.glGetUniformLocation(programId, "uAtlas");
            uLightmap = GL20.glGetUniformLocation(programId, "uLightmap");

            vaoId = GL30.glGenVertexArrays();
            vboId = GL15.glGenBuffers();
            iboId = GL15.glGenBuffers();

            int flags = GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
            long totalBytes = (long) MAX_INSTANCES_PER_FRAME * INSTANCE_STRIDE_BYTES * EngineConstants.FRAMES_IN_FLIGHT;
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId);
            GL44.glBufferStorage(GL15.GL_ARRAY_BUFFER, totalBytes, flags);
            mapped = GL30.glMapBufferRange(GL15.GL_ARRAY_BUFFER, 0L, totalBytes, flags).order(ByteOrder.nativeOrder());
            mappedAddress = MemoryUtil.memAddress(mapped);

            GL30.glBindVertexArray(vaoId);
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
            bindInstanceAttributes(0L);
            GL30.glBindVertexArray(0);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            initialized = true;
        } catch (Throwable t) {
            AureumMod.LOGGER.error("Failed initializing FastParticleRenderer; falling back to vanilla particles.", t);
            destroy();
            initFailed = true;
        }
    }

    public void destroy() {
        syncManager.destroy();
        if (vboId != 0) {
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId);
            GL15.glUnmapBuffer(GL15.GL_ARRAY_BUFFER);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GL15.glDeleteBuffers(vboId);
            vboId = 0;
        }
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
        mapped = null;
        mappedAddress = 0L;
        initialized = false;
        initFailed = false;
        instanceCursor = 0;
        queuedCount = 0;
    }
}
