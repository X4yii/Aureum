package com.aureum.engine.backend.gl45;

import org.lwjgl.opengl.GL15;
import org.lwjgl.system.MemoryUtil;

import java.nio.IntBuffer;

public final class SharedIndexBuffer {
    private int iboId;
    private int capacityQuads;

    public void initialize(int initialQuads) {
        this.iboId = GL15.glGenBuffers();
        ensureCapacity(Math.max(4096, initialQuads));
    }

    public void ensureCapacity(int requiredQuads) {
        if (requiredQuads <= capacityQuads) {
            return;
        }
        int newQuads = Math.max(requiredQuads, capacityQuads * 2);
        int indexCount = newQuads * 6;
        IntBuffer buf = MemoryUtil.memAllocInt(indexCount);
        try {
            for (int q = 0; q < newQuads; q++) {
                int v0 = q * 4;
                buf.put(v0).put(v0 + 1).put(v0 + 2);
                buf.put(v0 + 2).put(v0 + 3).put(v0);
            }
            buf.flip();
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, iboId);
            GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, buf, GL15.GL_STATIC_DRAW);
            capacityQuads = newQuads;
        } finally {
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
