package com.aureum.engine.backend.gl45;

import com.aureum.engine.EngineConstants;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL44;
import org.lwjgl.opengl.GL45;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

public final class StagingUploadBuffer {
    public static final int FRAMES_IN_FLIGHT = EngineConstants.FRAMES_IN_FLIGHT;
    public static final int SLOT_BYTES = 8 * 1024 * 1024;

    private int bufferId;
    private ByteBuffer mapped;
    private long mappedAddress;
    private int activeFrameSlot = 0;
    private int slotCursor = 0;
    private boolean useDsa = false;

    public void initialize() {
        initialize(false);
    }

    public void initialize(boolean useDsa) {
        this.useDsa = useDsa;
        int flags = GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
        long totalBytes = (long) SLOT_BYTES * FRAMES_IN_FLIGHT;
        bufferId = GL15.glGenBuffers();
        GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, bufferId);
        GL44.glBufferStorage(GL31.GL_COPY_READ_BUFFER, totalBytes, flags);
        mapped = GL30.glMapBufferRange(GL31.GL_COPY_READ_BUFFER, 0L, totalBytes, flags);
        mappedAddress = MemoryUtil.memAddress(mapped);
        GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
    }

    public void beginFrame(int frameSlot) {
        this.activeFrameSlot = Math.floorMod(frameSlot, FRAMES_IN_FLIGHT);
        this.slotCursor = 0;
    }

    public void uploadToVbo(int dstVboId, long dstByteOffset, long srcAddress, long byteSize) {
        if (byteSize <= 0L) {
            return;
        }
        int alignedSize = (int) ((byteSize + 15L) & ~15L);
        if (bufferId != 0 && alignedSize <= SLOT_BYTES && slotCursor + alignedSize <= SLOT_BYTES) {
            long ringByteOffset = (long) activeFrameSlot * SLOT_BYTES + slotCursor;
            MemoryUtil.memCopy(srcAddress, mappedAddress + ringByteOffset, byteSize);
            if (useDsa) {
                GL45.glCopyNamedBufferSubData(bufferId, dstVboId, ringByteOffset, dstByteOffset, byteSize);
            } else {
                GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, bufferId);
                GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, dstVboId);
                GL31.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, ringByteOffset, dstByteOffset, byteSize);
                GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
                GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
            }
            slotCursor += alignedSize;
        } else if (useDsa) {
            GL45.nglNamedBufferSubData(dstVboId, dstByteOffset, byteSize, srcAddress);
        } else {
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, dstVboId);
            GL15.nglBufferSubData(GL31.GL_COPY_WRITE_BUFFER, dstByteOffset, byteSize, srcAddress);
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
        }
    }

    public void destroy() {
        if (bufferId != 0) {
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, bufferId);
            GL15.glUnmapBuffer(GL31.GL_COPY_READ_BUFFER);
            GL15.glDeleteBuffers(bufferId);
            bufferId = 0;
        }
        mapped = null;
        mappedAddress = 0L;
    }
}
