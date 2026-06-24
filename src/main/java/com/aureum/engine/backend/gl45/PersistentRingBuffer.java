package com.aureum.engine.backend.gl45;

import com.aureum.engine.EngineConstants;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class PersistentRingBuffer {
    public static final int FRAMES_IN_FLIGHT = EngineConstants.FRAMES_IN_FLIGHT;
    public static final int COMMAND_STRIDE_BYTES = 20;
    public static final int META_STRIDE_BYTES = 16;
    public static final int MAX_COMMANDS_PER_FRAME = 1 << 20;

    private int maxCommandsPerFrame;
    private int cmdBufferId;
    private int metaBufferId;
    private ByteBuffer cmdMapped;
    private ByteBuffer metaMapped;
    private int activeFrameSlot = 0;

    public PersistentRingBuffer(int maxCommandsPerFrame) {
        this.maxCommandsPerFrame = Math.max(1024, maxCommandsPerFrame);
    }

    public void initialize() {
        allocateBuffers(maxCommandsPerFrame);
    }

    private void allocateBuffers(int capacityPerFrame) {
        int storageFlags = GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
        int mapFlags = GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;

        long cmdTotalBytes = (long) capacityPerFrame * COMMAND_STRIDE_BYTES * FRAMES_IN_FLIGHT;
        cmdBufferId = GL15.glGenBuffers();
        GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, cmdBufferId);
        GL44.glBufferStorage(GL40.GL_DRAW_INDIRECT_BUFFER, cmdTotalBytes, storageFlags);
        cmdMapped = GL30.glMapBufferRange(GL40.GL_DRAW_INDIRECT_BUFFER, 0L, cmdTotalBytes, mapFlags)
                .order(ByteOrder.nativeOrder());

        long metaTotalBytes = (long) capacityPerFrame * META_STRIDE_BYTES * FRAMES_IN_FLIGHT;
        metaBufferId = GL15.glGenBuffers();
        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, metaBufferId);
        GL44.glBufferStorage(GL43.GL_SHADER_STORAGE_BUFFER, metaTotalBytes, storageFlags);
        metaMapped = GL30.glMapBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, 0L, metaTotalBytes, mapFlags)
                .order(ByteOrder.nativeOrder());

        GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, 0);
        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
        this.maxCommandsPerFrame = capacityPerFrame;
    }

    public void grow(int minCommandsPerFrame) {
        if (minCommandsPerFrame <= maxCommandsPerFrame || maxCommandsPerFrame >= MAX_COMMANDS_PER_FRAME) {
            return;
        }
        destroyBuffers();
        int next = Math.min(MAX_COMMANDS_PER_FRAME, Math.max(minCommandsPerFrame, maxCommandsPerFrame * 2));
        allocateBuffers(next);
    }

    public void beginFrame(int frameSlot) {
        this.activeFrameSlot = Math.floorMod(frameSlot, FRAMES_IN_FLIGHT);
    }

    public boolean writeDrawCommand(
            int commandIndex,
            int indexCount,
            int firstIndex,
            int baseVertex,
            int originX, int originY, int originZ, int flags
    ) {
        if (commandIndex >= maxCommandsPerFrame) {
            return false;
        }
        int baseInstance = activeFrameSlot * maxCommandsPerFrame + commandIndex;
        int baseCmdOffset = baseInstance * COMMAND_STRIDE_BYTES;

        cmdMapped.putInt(baseCmdOffset, indexCount);
        cmdMapped.putInt(baseCmdOffset + 4, 1);
        cmdMapped.putInt(baseCmdOffset + 8, firstIndex);
        cmdMapped.putInt(baseCmdOffset + 12, baseVertex);
        cmdMapped.putInt(baseCmdOffset + 16, baseInstance);

        int baseMetaOffset = baseInstance * META_STRIDE_BYTES;
        metaMapped.putInt(baseMetaOffset, originX);
        metaMapped.putInt(baseMetaOffset + 4, originY);
        metaMapped.putInt(baseMetaOffset + 8, originZ);
        metaMapped.putInt(baseMetaOffset + 12, flags);
        return true;
    }

    public long commandByteOffset(int commandIndex) {
        return (long) (activeFrameSlot * maxCommandsPerFrame + commandIndex) * COMMAND_STRIDE_BYTES;
    }

    public int getCmdBufferId() {
        return cmdBufferId;
    }

    public int getMetaBufferId() {
        return metaBufferId;
    }

    public int getMaxCommandsPerFrame() {
        return maxCommandsPerFrame;
    }

    private void destroyBuffers() {
        if (cmdBufferId != 0) {
            GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, cmdBufferId);
            GL15.glUnmapBuffer(GL40.GL_DRAW_INDIRECT_BUFFER);
            GL15.glDeleteBuffers(cmdBufferId);
            cmdBufferId = 0;
        }
        if (metaBufferId != 0) {
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, metaBufferId);
            GL15.glUnmapBuffer(GL43.GL_SHADER_STORAGE_BUFFER);
            GL15.glDeleteBuffers(metaBufferId);
            metaBufferId = 0;
        }
        cmdMapped = null;
        metaMapped = null;
    }

    public void destroy() {
        destroyBuffers();
    }
}
