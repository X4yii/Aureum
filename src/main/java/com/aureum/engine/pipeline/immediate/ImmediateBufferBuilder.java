package com.aureum.engine.pipeline.immediate;

import com.aureum.AureumMod;
import com.aureum.engine.EngineConstants;
import com.aureum.engine.backend.gl45.FrameSyncManager;
import com.aureum.engine.backend.gl45.PersistentGlBuffer;
import com.aureum.engine.backend.gl45.SharedIndexBuffer;
import net.minecraft.client.renderer.GlStateManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;

public final class ImmediateBufferBuilder {
    public static final int VERTEX_STRIDE_BYTES = 24;
    public static final int VERTICES_PER_QUAD = 4;
    public static final int QUAD_STRIDE_BYTES = VERTEX_STRIDE_BYTES * VERTICES_PER_QUAD;
    public static final int MAX_QUADS_PER_FRAME = 16384;

    private static final ValueLayout.OfFloat FLOAT_LE = ValueLayout.JAVA_FLOAT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
    private static final ValueLayout.OfInt INT_LE = ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN);
    private static final ImmediateBufferBuilder INSTANCE = new ImmediateBufferBuilder();

    private final FrameSyncManager syncManager = new FrameSyncManager();
    private final SharedIndexBuffer sharedIbo = new SharedIndexBuffer();
    private final PersistentGlBuffer vbo = new PersistentGlBuffer();

    private boolean initialized = false;
    private boolean initFailed = false;
    private MemorySegment mappedSegment;

    private int frameQuadCursor = 0;
    private int batchStartQuad = 0;
    private int batchQuadCount = 0;
    private int boundTextureId = -1;
    private int lastFrameDrawCalls = 0;
    private int currentFrameDrawCalls = 0;
    private int lastFrameQuads = 0;
    private int currentFrameQuads = 0;

    private ImmediateBufferBuilder() {
    }

    public static ImmediateBufferBuilder getInstance() {
        return INSTANCE;
    }

    public boolean isAvailable() {
        if (initFailed) {
            return false;
        }
        if (!initialized) {
            var hw = AureumMod.getHardwareReport();
            if (hw == null || !hw.supportsBufferStorage()) {
                return false;
            }
            initializeGl();
        }
        return initialized && !initFailed;
    }

    public void beginFrame() {
        if (!initialized || initFailed) {
            return;
        }
        if (syncManager.isFrameOpen()) {
            flush();
            syncManager.finishFrame();
        }
        if (!syncManager.waitForCurrentSlot()) {
            return;
        }
        syncManager.beginFrame();
        lastFrameDrawCalls = currentFrameDrawCalls;
        lastFrameQuads = currentFrameQuads;
        currentFrameDrawCalls = 0;
        currentFrameQuads = 0;
        frameQuadCursor = 0;
        batchStartQuad = 0;
        batchQuadCount = 0;
        boundTextureId = -1;
    }

    public void endFrame() {
        FontBatcher.getInstance().resetSession();
        if (!initialized || initFailed) {
            return;
        }
        flush();
        if (syncManager.isFrameOpen()) {
            syncManager.finishFrame();
        }
    }

    public boolean emitQuad(
            int textureId,
            float x0, float y0, float x1, float y1,
            float u0, float v0, float u1, float v1,
            float italicShear,
            int rgba
    ) {
        if (!isAvailable()) {
            return false;
        }
        if (!syncManager.isFrameOpen()) {
            beginFrame();
            if (!syncManager.isFrameOpen()) {
                return false;
            }
        }
        if (batchQuadCount > 0 && textureId != boundTextureId) {
            flush();
        }
        if (frameQuadCursor >= MAX_QUADS_PER_FRAME) {
            flush();
            return false;
        }
        if (batchQuadCount == 0) {
            boundTextureId = textureId;
            batchStartQuad = frameQuadCursor;
        }
        int slot = syncManager.getCurrentFrameSlot();
        long dstOffset = ((long) slot * MAX_QUADS_PER_FRAME + frameQuadCursor) * QUAD_STRIDE_BYTES;
        writeQuadVertices(mappedSegment, dstOffset, x0, y0, x1, y1, u0, v0, u1, v1, italicShear, rgba);
        frameQuadCursor++;
        batchQuadCount++;
        currentFrameQuads++;
        return true;
    }

    public void flush() {
        if (batchQuadCount <= 0 || !initialized || initFailed) {
            batchQuadCount = 0;
            return;
        }
        int quads = batchQuadCount;
        int startQuad = batchStartQuad;
        int texId = boundTextureId;
        batchQuadCount = 0;

        int prevActiveTex = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        if (texId > 0) {
            if (prevActiveTex != GL13.GL_TEXTURE0) {
                GlStateManager.setActiveTexture(GL13.GL_TEXTURE0);
                GL13.glActiveTexture(GL13.GL_TEXTURE0);
            }
            GlStateManager.bindTexture(texId);
        }

        int slot = syncManager.getCurrentFrameSlot();
        long baseOffset = ((long) slot * MAX_QUADS_PER_FRAME + startQuad) * QUAD_STRIDE_BYTES;

        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int prevClientTex = GL11.glGetInteger(GL13.GL_CLIENT_ACTIVE_TEXTURE);
        GL30.glBindVertexArray(0);
        GL13.glClientActiveTexture(GL13.GL_TEXTURE0);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo.getBufferId());
        GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, sharedIbo.getIboId());

        GL11.glEnableClientState(GL11.GL_VERTEX_ARRAY);
        GL11.glEnableClientState(GL11.GL_TEXTURE_COORD_ARRAY);
        GL11.glEnableClientState(GL11.GL_COLOR_ARRAY);

        GL11.glVertexPointer(3, GL11.GL_FLOAT, VERTEX_STRIDE_BYTES, baseOffset);
        GL11.glTexCoordPointer(2, GL11.GL_FLOAT, VERTEX_STRIDE_BYTES, baseOffset + 12L);
        GL11.glColorPointer(4, GL11.GL_UNSIGNED_BYTE, VERTEX_STRIDE_BYTES, baseOffset + 20L);

        GL11.glDrawElements(GL11.GL_TRIANGLES, quads * 6, GL11.GL_UNSIGNED_INT, 0L);

        GL11.glDisableClientState(GL11.GL_COLOR_ARRAY);
        GL11.glDisableClientState(GL11.GL_TEXTURE_COORD_ARRAY);
        GL11.glDisableClientState(GL11.GL_VERTEX_ARRAY);

        GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        if (prevClientTex != GL13.GL_TEXTURE0) {
            GL13.glClientActiveTexture(prevClientTex);
        }
        if (prevVao != 0) {
            GL30.glBindVertexArray(prevVao);
        }
        if (prevActiveTex != GL13.GL_TEXTURE0) {
            GlStateManager.setActiveTexture(prevActiveTex);
            GL13.glActiveTexture(prevActiveTex);
        }
        GlStateManager.resetColor();
        currentFrameDrawCalls++;
    }

    public static void writeQuadVertices(
            MemorySegment segment,
            long byteOffset,
            float x0, float y0, float x1, float y1,
            float u0, float v0, float u1, float v1,
            float italicShear,
            int rgba
    ) {
        writeVertex(segment, byteOffset, x0 + italicShear, y0, 0.0f, u0, v0, rgba);
        writeVertex(segment, byteOffset + VERTEX_STRIDE_BYTES, x0 - italicShear, y1, 0.0f, u0, v1, rgba);
        writeVertex(segment, byteOffset + VERTEX_STRIDE_BYTES * 2L, x1 - italicShear, y1, 0.0f, u1, v1, rgba);
        writeVertex(segment, byteOffset + VERTEX_STRIDE_BYTES * 3L, x1 + italicShear, y0, 0.0f, u1, v0, rgba);
    }

    private static void writeVertex(MemorySegment segment, long offset, float x, float y, float z, float u, float v, int rgba) {
        segment.set(FLOAT_LE, offset, x);
        segment.set(FLOAT_LE, offset + 4L, y);
        segment.set(FLOAT_LE, offset + 8L, z);
        segment.set(FLOAT_LE, offset + 12L, u);
        segment.set(FLOAT_LE, offset + 16L, v);
        segment.set(INT_LE, offset + 20L, rgba);
    }

    public static int packRgba(float r, float g, float b, float a) {
        int ri = Math.max(0, Math.min(255, Math.round(r * 255.0f)));
        int gi = Math.max(0, Math.min(255, Math.round(g * 255.0f)));
        int bi = Math.max(0, Math.min(255, Math.round(b * 255.0f)));
        int ai = Math.max(0, Math.min(255, Math.round(a * 255.0f)));
        return ri | (gi << 8) | (bi << 16) | (ai << 24);
    }

    public int getLastFrameDrawCalls() {
        return lastFrameDrawCalls;
    }

    public int getLastFrameQuads() {
        return lastFrameQuads;
    }

    private void initializeGl() {
        try {
            sharedIbo.initialize(MAX_QUADS_PER_FRAME);
            long totalBytes = (long) MAX_QUADS_PER_FRAME * QUAD_STRIDE_BYTES * EngineConstants.FRAMES_IN_FLIGHT;
            vbo.allocate(GL15.GL_ARRAY_BUFFER, totalBytes);
            mappedSegment = MemorySegment.ofBuffer(vbo.getMappedBuffer());
            initialized = true;
        } catch (Throwable t) {
            AureumMod.LOGGER.error("Failed initializing ImmediateBufferBuilder; falling back to vanilla immediate rendering.", t);
            destroy();
            initFailed = true;
        }
    }

    public void destroy() {
        syncManager.destroy();
        sharedIbo.destroy();
        vbo.destroy();
        mappedSegment = null;
        initialized = false;
        initFailed = false;
        frameQuadCursor = 0;
        batchStartQuad = 0;
        batchQuadCount = 0;
        boundTextureId = -1;
    }
}
