package com.aureum.engine.backend.gl45;

import com.aureum.engine.EngineConstants;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL45;
import org.lwjgl.system.MemoryUtil;

public final class StagingUploadBuffer {
    public static final int FRAMES_IN_FLIGHT = EngineConstants.FRAMES_IN_FLIGHT;
    public static final int DEFAULT_SLOT_BYTES = 8 * 1024 * 1024;
    private static final int MIN_SLOT_BYTES = 2 * 1024 * 1024;
    private static final int MAX_SLOT_BYTES = 16 * 1024 * 1024;

    private final PersistentGlBuffer buffer = new PersistentGlBuffer();
    private int slotBytes = DEFAULT_SLOT_BYTES;
    private int activeFrameSlot = 0;
    private int slotCursor = 0;
    private boolean useDsa = false;

    public void initialize() {
        initialize(false, DEFAULT_SLOT_BYTES);
    }

    public void initialize(boolean useDsa) {
        initialize(useDsa, DEFAULT_SLOT_BYTES);
    }

    public void initialize(boolean useDsa, int requestedSlotBytes) {
        this.useDsa = useDsa;
        this.slotBytes = Math.min(MAX_SLOT_BYTES, Math.max(MIN_SLOT_BYTES, requestedSlotBytes));
        long totalBytes = (long) slotBytes * FRAMES_IN_FLIGHT;
        buffer.allocate(GL31.GL_COPY_READ_BUFFER, totalBytes);
    }

    public void beginFrame(int frameSlot) {
        this.activeFrameSlot = Math.floorMod(frameSlot, FRAMES_IN_FLIGHT);
        this.slotCursor = 0;
    }

    public void uploadToVbo(int dstVboId, long dstByteOffset, long srcAddress, long byteSize) {
        if (byteSize <= 0L) {
            return;
        }
        long alignedSizeLong = (byteSize + 15L) & ~15L;
        if (buffer.isAllocated()
                && alignedSizeLong > 0L
                && alignedSizeLong <= slotBytes
                && (long) slotCursor + alignedSizeLong <= slotBytes) {
            int alignedSize = (int) alignedSizeLong;
            long ringByteOffset = (long) activeFrameSlot * slotBytes + slotCursor;
            MemoryUtil.memCopy(srcAddress, buffer.getMappedAddress() + ringByteOffset, byteSize);
            if (useDsa) {
                GL45.glCopyNamedBufferSubData(buffer.getBufferId(), dstVboId, ringByteOffset, dstByteOffset, byteSize);
            } else {
                int prevRead = GL11.glGetInteger(GL42.GL_COPY_READ_BUFFER_BINDING);
                int prevWrite = GL11.glGetInteger(GL42.GL_COPY_WRITE_BUFFER_BINDING);
                GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, buffer.getBufferId());
                GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, dstVboId);
                GL31.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, ringByteOffset, dstByteOffset, byteSize);
                GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, prevRead);
                GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, prevWrite);
            }
            slotCursor += alignedSize;
        } else if (useDsa) {
            GL45.nglNamedBufferSubData(dstVboId, dstByteOffset, byteSize, srcAddress);
        } else {
            int prevWrite = GL11.glGetInteger(GL42.GL_COPY_WRITE_BUFFER_BINDING);
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, dstVboId);
            GL15.nglBufferSubData(GL31.GL_COPY_WRITE_BUFFER, dstByteOffset, byteSize, srcAddress);
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, prevWrite);
        }
    }

    public void destroy() {
        buffer.destroy();
    }
}
