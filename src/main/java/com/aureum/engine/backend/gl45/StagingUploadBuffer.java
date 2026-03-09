package com.aureum.engine.backend.gl45;

import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL44;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

public final class StagingUploadBuffer {
    public static final int FRAMES_IN_FLIGHT = 3;
    public static final int SLOT_BYTES = 8 * 1024 * 1024;

    private int bufferId;
    private ByteBuffer mapped;
    private long mappedAddress;
    private final long[] fences = new long[FRAMES_IN_FLIGHT];
    private int activeFrameSlot = 0;
    private int slotCursor = 0;
    private boolean frameActive = false;

    public void initialize() {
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
        if (frameActive) {
            endFrame();
        }
        this.activeFrameSlot = Math.floorMod(frameSlot, FRAMES_IN_FLIGHT);
        long fence = fences[this.activeFrameSlot];
        if (fence != 0L) {
            for (int attempt = 0; attempt < 5; attempt++) {
                int status = GL32.glClientWaitSync(fence, GL32.GL_SYNC_FLUSH_COMMANDS_BIT, 1_000_000_000L);
                if (status == GL32.GL_ALREADY_SIGNALED || status == GL32.GL_CONDITION_SATISFIED) {
                    break;
                }
                if (status == GL32.GL_WAIT_FAILED) {
                    GL32.glClientWaitSync(fence, 0, 1_000_000_000L);
                    break;
                }
            }
            GL32.glDeleteSync(fence);
            fences[this.activeFrameSlot] = 0L;
        }
        slotCursor = 0;
        frameActive = true;
    }

    public void uploadToVbo(int dstVboId, long dstByteOffset, long srcAddress, long byteSize) {
        if (byteSize <= 0L) {
            return;
        }
        int alignedSize = (int) ((byteSize + 15L) & ~15L);
        if (bufferId != 0 && alignedSize <= SLOT_BYTES && slotCursor + alignedSize <= SLOT_BYTES) {
            long ringByteOffset = (long) activeFrameSlot * SLOT_BYTES + slotCursor;
            MemoryUtil.memCopy(srcAddress, mappedAddress + ringByteOffset, byteSize);
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, bufferId);
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, dstVboId);
            GL31.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, ringByteOffset, dstByteOffset, byteSize);
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
            slotCursor += alignedSize;
        } else {
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, dstVboId);
            GL15.nglBufferSubData(GL15.GL_ARRAY_BUFFER, dstByteOffset, byteSize, srcAddress);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        }
    }

    public void endFrame() {
        if (!frameActive) {
            return;
        }
        if (slotCursor > 0) {
            fences[activeFrameSlot] = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        }
        frameActive = false;
    }

    public void destroy() {
        frameActive = false;
        for (int i = 0; i < FRAMES_IN_FLIGHT; i++) {
            if (fences[i] != 0L) {
                GL32.glDeleteSync(fences[i]);
                fences[i] = 0L;
            }
        }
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
