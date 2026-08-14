package com.aureum.engine.backend;

import com.aureum.features.dynamiclights.UniformLightBuffer;
import net.minecraft.client.renderer.GlStateManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;

public final class GLStateTracker {
    private static final int MAX_STACK_DEPTH = 4;
    private static final MdiScope[] MDI_SCOPES = new MdiScope[MAX_STACK_DEPTH];
    private static int mdiDepth = 0;

    static {
        for (int i = 0; i < MAX_STACK_DEPTH; i++) {
            MDI_SCOPES[i] = new MdiScope();
        }
    }

    private GLStateTracker() {
    }

    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }

    public static Scope pushMdiState() {
        MdiScope scope = mdiDepth < MAX_STACK_DEPTH ? MDI_SCOPES[mdiDepth] : new MdiScope();
        mdiDepth++;
        scope.capture();
        return scope;
    }

    public static Scope pushComputeState() {
        ComputeScope scope = new ComputeScope();
        scope.capture();
        return scope;
    }

    public static Scope pushPixelUnpackState() {
        PixelUnpackScope scope = new PixelUnpackScope();
        scope.capture();
        return scope;
    }

    private static void restoreIndexedBuffer(int target, int slot, int bufferId, long start, long size) {
        if (bufferId != 0 && size > 0L) {
            GL30.glBindBufferRange(target, slot, bufferId, start, size);
        } else {
            GL30.glBindBufferBase(target, slot, bufferId);
        }
    }

    private static final class MdiScope implements Scope {
        private int prevVao;
        private int prevProgram;
        private int prevArrayBuffer;
        private int prevElementArrayBuffer;
        private int prevDrawIndirectBuffer;
        private int prevSsboGeneric;
        private int prevSsboSlot0;
        private long prevSsboSlot0Start;
        private long prevSsboSlot0Size;
        private int prevUboGeneric;
        private int prevUboSlot1;
        private long prevUboSlot1Start;
        private long prevUboSlot1Size;
        private int prevActiveTexture;
        private boolean closed;

        void capture() {
            closed = false;
            prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
            prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
            prevArrayBuffer = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
            prevElementArrayBuffer = GL11.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING);
            prevDrawIndirectBuffer = GL11.glGetInteger(GL40.GL_DRAW_INDIRECT_BUFFER_BINDING);
            prevSsboGeneric = GL11.glGetInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING);
            prevSsboSlot0 = GL30.glGetIntegeri(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, 0);
            prevSsboSlot0Start = prevSsboSlot0 != 0 ? GL32.glGetInteger64i(GL43.GL_SHADER_STORAGE_BUFFER_START, 0) : 0L;
            prevSsboSlot0Size = prevSsboSlot0 != 0 ? GL32.glGetInteger64i(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, 0) : 0L;
            prevUboGeneric = GL11.glGetInteger(GL31.GL_UNIFORM_BUFFER_BINDING);
            prevUboSlot1 = GL30.glGetIntegeri(GL31.GL_UNIFORM_BUFFER_BINDING, UniformLightBuffer.UBO_BINDING);
            prevUboSlot1Start = prevUboSlot1 != 0 ? GL32.glGetInteger64i(GL31.GL_UNIFORM_BUFFER_START, UniformLightBuffer.UBO_BINDING) : 0L;
            prevUboSlot1Size = prevUboSlot1 != 0 ? GL32.glGetInteger64i(GL31.GL_UNIFORM_BUFFER_SIZE, UniformLightBuffer.UBO_BINDING) : 0L;
            prevActiveTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            if (mdiDepth > 0) {
                mdiDepth--;
            }
            GL20.glUseProgram(prevProgram);
            GL30.glBindVertexArray(prevVao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevArrayBuffer);
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, prevElementArrayBuffer);
            GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, prevDrawIndirectBuffer);
            restoreIndexedBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0, prevSsboSlot0, prevSsboSlot0Start, prevSsboSlot0Size);
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, prevSsboGeneric);
            restoreIndexedBuffer(GL31.GL_UNIFORM_BUFFER, UniformLightBuffer.UBO_BINDING, prevUboSlot1, prevUboSlot1Start, prevUboSlot1Size);
            GL15.glBindBuffer(GL31.GL_UNIFORM_BUFFER, prevUboGeneric);
            GlStateManager.setActiveTexture(prevActiveTexture);
            GL13.glActiveTexture(prevActiveTexture);
        }
    }

    private static final class ComputeScope implements Scope {
        private int prevProgram;
        private int prevUboGeneric;
        private int prevUboSlot1;
        private long prevUboSlot1Start;
        private long prevUboSlot1Size;

        void capture() {
            prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
            prevUboGeneric = GL11.glGetInteger(GL31.GL_UNIFORM_BUFFER_BINDING);
            prevUboSlot1 = GL30.glGetIntegeri(GL31.GL_UNIFORM_BUFFER_BINDING, UniformLightBuffer.UBO_BINDING);
            prevUboSlot1Start = prevUboSlot1 != 0 ? GL32.glGetInteger64i(GL31.GL_UNIFORM_BUFFER_START, UniformLightBuffer.UBO_BINDING) : 0L;
            prevUboSlot1Size = prevUboSlot1 != 0 ? GL32.glGetInteger64i(GL31.GL_UNIFORM_BUFFER_SIZE, UniformLightBuffer.UBO_BINDING) : 0L;
        }

        @Override
        public void close() {
            GL20.glUseProgram(prevProgram);
            restoreIndexedBuffer(GL31.GL_UNIFORM_BUFFER, UniformLightBuffer.UBO_BINDING, prevUboSlot1, prevUboSlot1Start, prevUboSlot1Size);
            GL15.glBindBuffer(GL31.GL_UNIFORM_BUFFER, prevUboGeneric);
        }
    }

    private static final class PixelUnpackScope implements Scope {
        private int prevAlignment;
        private int prevRowLength;
        private int prevSkipPixels;
        private int prevSkipRows;
        private int prevImageHeight;
        private int prevSkipImages;
        private int prevUnpackBuffer;

        void capture() {
            prevAlignment = GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT);
            prevRowLength = GL11.glGetInteger(GL11.GL_UNPACK_ROW_LENGTH);
            prevSkipPixels = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_PIXELS);
            prevSkipRows = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS);
            prevImageHeight = GL11.glGetInteger(GL12.GL_UNPACK_IMAGE_HEIGHT);
            prevSkipImages = GL11.glGetInteger(GL12.GL_UNPACK_SKIP_IMAGES);
            prevUnpackBuffer = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
            if (prevUnpackBuffer != 0) {
                GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            }
            if (prevRowLength != 0) {
                GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
            }
            if (prevSkipPixels != 0) {
                GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
            }
            if (prevSkipRows != 0) {
                GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
            }
            if (prevImageHeight != 0) {
                GL11.glPixelStorei(GL12.GL_UNPACK_IMAGE_HEIGHT, 0);
            }
            if (prevSkipImages != 0) {
                GL11.glPixelStorei(GL12.GL_UNPACK_SKIP_IMAGES, 0);
            }
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
        }

        @Override
        public void close() {
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, prevAlignment);
            if (prevRowLength != 0) {
                GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, prevRowLength);
            }
            if (prevSkipPixels != 0) {
                GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, prevSkipPixels);
            }
            if (prevSkipRows != 0) {
                GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, prevSkipRows);
            }
            if (prevImageHeight != 0) {
                GL11.glPixelStorei(GL12.GL_UNPACK_IMAGE_HEIGHT, prevImageHeight);
            }
            if (prevSkipImages != 0) {
                GL11.glPixelStorei(GL12.GL_UNPACK_SKIP_IMAGES, prevSkipImages);
            }
            if (prevUnpackBuffer != 0) {
                GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, prevUnpackBuffer);
            }
        }
    }
}
