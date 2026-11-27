package com.aureum.engine.backend.gl45;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL31;
import org.lwjgl.system.MemoryUtil;

import java.nio.ShortBuffer;

public final class SharedIndexBuffer {
    public static final int MAX_QUADS = 16_383;
    public static final int MAX_VERTICES = MAX_QUADS * 4;
    private static final boolean DEBUG_GL_ERRORS = Boolean.getBoolean("aureum.debug.glErrors");

    private int iboId;
    private int capacityQuads;

    public void initialize(int initialQuads) {
        this.iboId = GL15.glGenBuffers();
        if (this.iboId == 0) {
            throw new IllegalStateException("Failed allocating SharedIndexBuffer");
        }
        ensureCapacity(Math.min(MAX_QUADS, Math.max(4096, initialQuads)));
    }

    public void ensureCapacity(int requiredQuads) {
        if (iboId == 0 || capacityQuads >= MAX_QUADS) {
            return;
        }
        int clampedRequired = Math.min(MAX_QUADS, requiredQuads);
        if (clampedRequired <= capacityQuads) {
            return;
        }
        int newQuads = Math.min(MAX_QUADS, Math.max(clampedRequired, capacityQuads * 2));
        int indexCount = newQuads * 6;
        ShortBuffer buf = MemoryUtil.memAllocShort(indexCount);
        try {
            for (int q = 0; q < newQuads; q++) {
                int v0 = q * 4;
                buf.put((short) v0).put((short) (v0 + 1)).put((short) (v0 + 2));
                buf.put((short) (v0 + 2)).put((short) (v0 + 3)).put((short) v0);
            }
            buf.flip();
            if (DEBUG_GL_ERRORS) {
                while (GL11.glGetError() != GL11.GL_NO_ERROR) {
                }
            }
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, iboId);
            GL15.glBufferData(GL31.GL_COPY_WRITE_BUFFER, buf, GL15.GL_STATIC_DRAW);
            if (DEBUG_GL_ERRORS) {
                int err = GL11.glGetError();
                if (err == GL11.GL_NO_ERROR) {
                    capacityQuads = newQuads;
                } else {
                    com.aureum.AureumMod.LOGGER.error("SharedIndexBuffer resize to {} quads failed (GL error 0x{})", newQuads, Integer.toHexString(err));
                }
            } else {
                capacityQuads = newQuads;
            }
        } finally {
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
            MemoryUtil.memFree(buf);
        }
    }

    public int getIboId() {
        return iboId;
    }

    public int getCapacityQuads() {
        return capacityQuads;
    }

    public void destroy() {
        if (iboId != 0) {
            GL15.glDeleteBuffers(iboId);
            iboId = 0;
            capacityQuads = 0;
        }
    }
}
