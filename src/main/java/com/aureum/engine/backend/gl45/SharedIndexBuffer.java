package com.aureum.engine.backend.gl45;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL42;
import org.lwjgl.system.MemoryUtil;

import java.nio.IntBuffer;

public final class SharedIndexBuffer {
    public static final int MAX_QUADS = Integer.MAX_VALUE / 6;

    private int iboId;
    private int capacityQuads;

    public void initialize(int initialQuads) {
        this.iboId = GL15.glGenBuffers();
        if (this.iboId == 0) {
            throw new IllegalStateException("Failed allocating SharedIndexBuffer");
        }
        ensureCapacity(Math.max(4096, initialQuads));
    }

    public void ensureCapacity(int requiredQuads) {
        if (iboId == 0 || requiredQuads <= capacityQuads) {
            return;
        }
        if (requiredQuads > MAX_QUADS) {
            throw new IllegalArgumentException("SharedIndexBuffer quad count overflow: " + requiredQuads);
        }
        int newQuads = (int) Math.min(MAX_QUADS, Math.max((long) requiredQuads, (long) capacityQuads * 2L));
        int indexCount = newQuads * 6;
        IntBuffer buf = MemoryUtil.memAllocInt(indexCount);
        int prevCopyWrite = GL11.glGetInteger(GL42.GL_COPY_WRITE_BUFFER_BINDING);
        try {
            for (int q = 0; q < newQuads; q++) {
                int v0 = q * 4;
                buf.put(v0).put(v0 + 1).put(v0 + 2);
                buf.put(v0 + 2).put(v0 + 3).put(v0);
            }
            buf.flip();
            while (GL11.glGetError() != GL11.GL_NO_ERROR) {
            }
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, iboId);
            GL15.glBufferData(GL31.GL_COPY_WRITE_BUFFER, buf, GL15.GL_STATIC_DRAW);
            int err = GL11.glGetError();
            if (err == GL11.GL_NO_ERROR) {
                capacityQuads = newQuads;
            } else {
                com.aureum.AureumMod.LOGGER.error("SharedIndexBuffer resize to {} quads failed (GL error 0x{})", newQuads, Integer.toHexString(err));
            }
        } finally {
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, prevCopyWrite);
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
