package com.aureum.engine.backend.gl45;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL44;
import org.lwjgl.opengl.GL45;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class PersistentGlBuffer {
    private static final int STORAGE_FLAGS = GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT;
    private static final int MAP_FLAGS =
            GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL30.GL_MAP_FLUSH_EXPLICIT_BIT;
    private static final int SAFE_BIND_TARGET = GL31.GL_COPY_WRITE_BUFFER;
    private static final boolean DEBUG_GL_ERRORS = Boolean.getBoolean("aureum.debug.glErrors");

    private int bufferId;
    private ByteBuffer mapped;
    private long mappedAddress;
    private long capacityBytes;
    private boolean useDsa;
    private boolean persistentMode;

    public void allocate(long totalBytes) {
        if (totalBytes <= 0L || totalBytes > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid persistent buffer size: " + totalBytes);
        }
        destroy();
        GLCapabilities caps = GL.getCapabilities();
        this.useDsa = caps != null && (caps.OpenGL45 || caps.GL_ARB_direct_state_access);
        boolean supportsStorage = caps != null && (caps.OpenGL44 || caps.GL_ARB_buffer_storage);
        int id = GL15.glGenBuffers();
        if (id == 0) {
            throw new IllegalStateException("glGenBuffers returned 0");
        }
        int prevCopyWrite = GL11.glGetInteger(GL42.GL_COPY_WRITE_BUFFER_BINDING);
        GL15.glBindBuffer(SAFE_BIND_TARGET, id);
        try {
            if (DEBUG_GL_ERRORS) {
                while (GL11.glGetError() != GL11.GL_NO_ERROR) {
                }
            }
            if (supportsStorage) {
                GL44.glBufferStorage(SAFE_BIND_TARGET, totalBytes, STORAGE_FLAGS);
                if (DEBUG_GL_ERRORS) {
                    int err = GL11.glGetError();
                    if (err != GL11.GL_NO_ERROR) {
                        throw new IllegalStateException("glBufferStorage failed with GL error 0x"
                                + Integer.toHexString(err) + " (" + totalBytes + " bytes)");
                    }
                }
                ByteBuffer buf = GL30.glMapBufferRange(SAFE_BIND_TARGET, 0L, totalBytes, MAP_FLAGS);
                if (buf == null) {
                    throw new IllegalStateException("glMapBufferRange returned null (" + totalBytes + " bytes)");
                }
                this.bufferId = id;
                this.mapped = buf.order(ByteOrder.nativeOrder());
                this.mappedAddress = MemoryUtil.memAddress(this.mapped);
                this.capacityBytes = totalBytes;
                this.persistentMode = true;
            } else {
                GL15.glBufferData(SAFE_BIND_TARGET, totalBytes, GL15.GL_STREAM_DRAW);
                ByteBuffer shadow = MemoryUtil.memAlloc((int) totalBytes).order(ByteOrder.nativeOrder());
                this.bufferId = id;
                this.mapped = shadow;
                this.mappedAddress = MemoryUtil.memAddress(shadow);
                this.capacityBytes = totalBytes;
                this.persistentMode = false;
            }
        } catch (RuntimeException e) {
            GL15.glBindBuffer(SAFE_BIND_TARGET, prevCopyWrite);
            GL15.glDeleteBuffers(id);
            this.bufferId = 0;
            this.mapped = null;
            this.mappedAddress = 0L;
            this.capacityBytes = 0L;
            this.persistentMode = false;
            throw e;
        } finally {
            GL15.glBindBuffer(SAFE_BIND_TARGET, prevCopyWrite);
        }
    }

    public void flushRange(long byteOffset, long byteLength) {
        if (bufferId == 0 || byteLength <= 0L || byteOffset < 0L || byteOffset + byteLength > capacityBytes) {
            return;
        }
        if (persistentMode) {
            if (useDsa) {
                GL45.glFlushMappedNamedBufferRange(bufferId, byteOffset, byteLength);
            } else {
                int prevCopyWrite = GL11.glGetInteger(GL42.GL_COPY_WRITE_BUFFER_BINDING);
                GL15.glBindBuffer(SAFE_BIND_TARGET, bufferId);
                try {
                    GL30.glFlushMappedBufferRange(SAFE_BIND_TARGET, byteOffset, byteLength);
                } finally {
                    GL15.glBindBuffer(SAFE_BIND_TARGET, prevCopyWrite);
                }
            }
        } else {
            if (useDsa) {
                GL45.nglNamedBufferSubData(bufferId, byteOffset, byteLength, mappedAddress + byteOffset);
            } else {
                int prevCopyWrite = GL11.glGetInteger(GL42.GL_COPY_WRITE_BUFFER_BINDING);
                GL15.glBindBuffer(SAFE_BIND_TARGET, bufferId);
                try {
                    GL15.nglBufferSubData(SAFE_BIND_TARGET, byteOffset, byteLength, mappedAddress + byteOffset);
                } finally {
                    GL15.glBindBuffer(SAFE_BIND_TARGET, prevCopyWrite);
                }
            }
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

    public boolean isPersistentMode() {
        return persistentMode;
    }

    public void destroy() {
        if (bufferId != 0) {
            if (mapped != null) {
                if (persistentMode) {
                    int prevCopyWrite = GL11.glGetInteger(GL42.GL_COPY_WRITE_BUFFER_BINDING);
                    GL15.glBindBuffer(SAFE_BIND_TARGET, bufferId);
                    try {
                        GL15.glUnmapBuffer(SAFE_BIND_TARGET);
                    } finally {
                        GL15.glBindBuffer(SAFE_BIND_TARGET, prevCopyWrite);
                    }
                } else {
                    MemoryUtil.memFree(mapped);
                }
            }
            GL15.glDeleteBuffers(bufferId);
            bufferId = 0;
        }
        mapped = null;
        mappedAddress = 0L;
        capacityBytes = 0L;
        persistentMode = false;
    }
}
