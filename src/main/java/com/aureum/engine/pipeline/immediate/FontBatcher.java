package com.aureum.engine.pipeline.immediate;

import com.aureum.AureumMod;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.util.ResourceLocation;

public final class FontBatcher {
    private static final FontBatcher INSTANCE = new FontBatcher();

    private int sessionDepth = 0;

    private FontBatcher() {
    }

    public static FontBatcher getInstance() {
        return INSTANCE;
    }

    public boolean canBatch(FontRenderer renderer) {
        return renderer != null
                && renderer.getClass() == FontRenderer.class
                && AureumMod.getConfig().enableImmediateBatching
                && ImmediateBufferBuilder.getInstance().isAvailable();
    }

    public void beginSession() {
        sessionDepth++;
    }

    public void endSession() {
        if (sessionDepth <= 0) {
            sessionDepth = 0;
            return;
        }
        sessionDepth--;
        if (sessionDepth == 0) {
            ImmediateBufferBuilder.getInstance().flush();
        }
    }

    public boolean isSessionActive() {
        return sessionDepth > 0;
    }

    public void resetSession() {
        sessionDepth = 0;
    }

    public void flush() {
        ImmediateBufferBuilder.getInstance().flush();
    }

    public static int resolveTextureId(TextureManager textureManager, ResourceLocation location) {
        if (textureManager == null || location == null) {
            return -1;
        }
        ITextureObject obj = textureManager.getTexture(location);
        if (obj == null) {
            textureManager.bindTexture(location);
            obj = textureManager.getTexture(location);
        }
        return obj != null ? obj.getGlTextureId() : -1;
    }

    public boolean emitGlyphQuad(
            int textureId,
            float x0, float y0, float x1, float y1,
            float u0, float v0, float u1, float v1,
            float italicShear,
            float r, float g, float b, float a
    ) {
        if (sessionDepth <= 0 || textureId <= 0) {
            return false;
        }
        int rgba = ImmediateBufferBuilder.packRgba(r, g, b, a);
        return ImmediateBufferBuilder.getInstance().emitQuad(
                textureId, x0, y0, x1, y1, u0, v0, u1, v1, italicShear, rgba
        );
    }

    public static final class BatchStateMachine {
        private final int maxQuads;
        private int depth = 0;
        private int activeTexture = -1;
        private int queued = 0;
        private int totalFlushes = 0;
        private int totalQuads = 0;

        public BatchStateMachine(int maxQuads) {
            this.maxQuads = Math.max(1, maxQuads);
        }

        public void beginSession() {
            depth++;
        }

        public void endSession() {
            if (depth <= 0) {
                depth = 0;
                return;
            }
            depth--;
            if (depth == 0) {
                flush();
            }
        }

        public void emit(int textureId) {
            if (queued > 0 && textureId != activeTexture) {
                flush();
            }
            if (queued >= maxQuads) {
                flush();
            }
            if (queued == 0) {
                activeTexture = textureId;
            }
            queued++;
            totalQuads++;
        }

        public void flush() {
            if (queued > 0) {
                totalFlushes++;
                queued = 0;
            }
        }

        public int getDepth() {
            return depth;
        }

        public int getQueued() {
            return queued;
        }

        public int getTotalFlushes() {
            return totalFlushes;
        }

        public int getTotalQuads() {
            return totalQuads;
        }
    }
}
