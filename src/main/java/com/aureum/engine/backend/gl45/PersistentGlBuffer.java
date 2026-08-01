package com.aureum.engine.backend.gl45;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL44;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class PersistentGlBuffer {
    private static final int PERSISTENT_WRITE_FLAGS =
            GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
    private static final int SAFE_BIND_TARGET = GL31.GL_COPY_WRITE_BUFFER;

    private int bufferId;
    private ByteBuffer mapped;
    private long mappedAddress;
    private long capacityBytes;

    public void allocate(int glTarget, long totalBytes) {
        if (totalBytes <= 0L || totalBytes > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid persistent buffer size: " + totalBytes);
        }
        destroy();
        int id = GL15.glGenBuffers();
        if (id == 0) {
            throw new IllegalStateException("glGenBuffers returned 0");
        }
        int prevCopyWrite = GL11.glGetInteger(GL42.GL_COPY_WRITE_BUFFER_BINDING);
        GL15.glBindBuffer(SAFE_BIND_TARGET, id);
        try {
            while (GL11.glGetError() != GL11.GL_NO_ERROR) {
            }
            GL44.glBufferStorage(SAFE_BIND_TARGET, totalBytes, PERSISTENT_WRITE_FLAGS);
            int err = GL11.glGetError();
            if (err != GL11.GL_NO_ERROR) {
                throw new IllegalStateException("glBufferStorage failed with GL error 0x"
                        + Integer.toHexString(err) + " (" + totalBytes + " bytes)");
            }
            ByteBuffer buf = GL30.glMapBufferRange(SAFE_BIND_TARGET, 0L, totalBytes, PERSISTENT_WRITE_FLAGS);
            if (buf == null) {
                throw new IllegalStateException("glMapBufferRange returned null (" + totalBytes + " bytes)");
            }
            this.bufferId = id;
            this.mapped = buf.order(ByteOrder.nativeOrder());
            this.mappedAddress = MemoryUtil.memAddress(this.mapped);
            this.capacityBytes = totalBytes;
        } catch (RuntimeException e) {
            GL15.glBindBuffer(SAFE_BIND_TARGET, prevCopyWrite);
            GL15.glDeleteBuffers(id);
            this.bufferId = 0;
            this.mapped = null;
            this.mappedAddress = 0L;
            this.capacityBytes = 0L;
            throw e;
        } finally {
            GL15.glBindBuffer(SAFE_BIND_TARGET, prevCopyWrite);
        }
    }

    public int getBufferId() {
        return bufferId;
    }

    public ByteBuffer getMappedBuffer() {
        return mapped;
    }

    public long getMappedAddress() {
        return mappedAddress;
    }

    public long getCapacityBytes() {
        return capacityBytes;
    }

    public boolean isAllocated() {
        return bufferId != 0 && mappedAddress != 0L;
    }

    public void destroy() {
        if (bufferId != 0) {
            if (mapped != null) {
                int prevCopyWrite = GL11.glGetInteger(GL42.GL_COPY_WRITE_BUFFER_BINDING);
                GL15.glBindBuffer(SAFE_BIND_TARGET, bufferId);
                try {
                    GL15.glUnmapBuffer(SAFE_BIND_TARGET);
                } finally {
                    GL15.glBindBuffer(SAFE_BIND_TARGET, prevCopyWrite);
                }
            }
            GL15.glDeleteBuffers(bufferId);
            bufferId = 0;
        }
        mapped = null;
        mappedAddress = 0L;
        capacityBytes = 0L;
    }
}
