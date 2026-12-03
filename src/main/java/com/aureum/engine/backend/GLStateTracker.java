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
    private static final ComputeScope[] COMPUTE_SCOPES = new ComputeScope[MAX_STACK_DEPTH];
    private static final PixelUnpackScope[] PIXEL_UNPACK_SCOPES = new PixelUnpackScope[MAX_STACK_DEPTH];
    private static int mdiDepth = 0;
    private static int computeDepth = 0;
    private static int pixelUnpackDepth = 0;

    static {
        for (int i = 0; i < MAX_STACK_DEPTH; i++) {
            MDI_SCOPES[i] = new MdiScope();
            COMPUTE_SCOPES[i] = new ComputeScope();
            PIXEL_UNPACK_SCOPES[i] = new PixelUnpackScope();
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
        ComputeScope scope = computeDepth < MAX_STACK_DEPTH ? COMPUTE_SCOPES[computeDepth] : new ComputeScope();
        computeDepth++;
        scope.capture();
        return scope;
    }

    public static Scope pushPixelUnpackState() {
        PixelUnpackScope scope = pixelUnpackDepth < MAX_STACK_DEPTH
                ? PIXEL_UNPACK_SCOPES[pixelUnpackDepth]
                : new PixelUnpackScope();
        pixelUnpackDepth++;
        scope.capture();
        return scope;
    }

    private static void restoreIndexedBuffer(int target, int bindingIndex, int buffer, long start, long size) {
        if (buffer != 0 && size > 0L) {
            GL30.glBindBufferRange(target, bindingIndex, buffer, start, size);
        } else {
            GL30.glBindBufferBase(target, bindingIndex, buffer);
        }
    }

    private static final class MdiScope implements Scope {
        private boolean closed;
        private int prevProgram;
        private int prevVao;
        private int prevArrayBuf;
        private int prevElementBuf;
        private int prevIndirectBuf;
        private int prevSsbo;
        private int prevSsboSlot0;
        private long prevSsboSlot0Start;
        private long prevSsboSlot0Size;
        private int prevUbo;
        private int prevUboSlot;
        private long prevUboSlotStart;
        private long prevUboSlotSize;
        private int prevActiveTex;

        void capture() {
            closed = false;
            prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
            prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
            prevArrayBuf = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
            prevElementBuf = prevVao == 0 ? GL11.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING) : 0;
            prevIndirectBuf = GL11.glGetInteger(GL40.GL_DRAW_INDIRECT_BUFFER_BINDING);
            prevSsbo = GL11.glGetInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING);
            prevSsboSlot0 = GL30.glGetIntegeri(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, 0);
            if (prevSsboSlot0 != 0) {
                prevSsboSlot0Start = GL32.glGetInteger64i(GL43.GL_SHADER_STORAGE_BUFFER_START, 0);
                prevSsboSlot0Size = GL32.glGetInteger64i(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, 0);
            } else {
                prevSsboSlot0Start = 0L;
                prevSsboSlot0Size = 0L;
            }
            prevUbo = GL11.glGetInteger(GL31.GL_UNIFORM_BUFFER_BINDING);
            prevUboSlot = GL30.glGetIntegeri(GL31.GL_UNIFORM_BUFFER_BINDING, UniformLightBuffer.UBO_BINDING);
            if (prevUboSlot != 0) {
                prevUboSlotStart = GL32.glGetInteger64i(GL31.GL_UNIFORM_BUFFER_START, UniformLightBuffer.UBO_BINDING);
                prevUboSlotSize = GL32.glGetInteger64i(GL31.GL_UNIFORM_BUFFER_SIZE, UniformLightBuffer.UBO_BINDING);
            } else {
                prevUboSlotStart = 0L;
                prevUboSlotSize = 0L;
            }
            prevActiveTex = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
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
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevArrayBuf);
            if (prevVao == 0) {
                GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, prevElementBuf);
            }
            GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, prevIndirectBuf);
            restoreIndexedBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0, prevSsboSlot0, prevSsboSlot0Start, prevSsboSlot0Size);
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, prevSsbo);
            restoreIndexedBuffer(GL31.GL_UNIFORM_BUFFER, UniformLightBuffer.UBO_BINDING, prevUboSlot, prevUboSlotStart, prevUboSlotSize);
            GL15.glBindBuffer(GL31.GL_UNIFORM_BUFFER, prevUbo);
            int targetTex = prevActiveTex >= GL13.GL_TEXTURE0 ? prevActiveTex : GL13.GL_TEXTURE0;
            GlStateManager.setActiveTexture(targetTex);
            GL13.glActiveTexture(targetTex);
        }
    }

    private static final class ComputeScope implements Scope {
        private boolean closed;
        private int prevProgram;
        private int prevUbo;
        private int prevUboSlot;
        private long prevUboSlotStart;
        private long prevUboSlotSize;

        void capture() {
            closed = false;
            prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
            prevUbo = GL11.glGetInteger(GL31.GL_UNIFORM_BUFFER_BINDING);
            prevUboSlot = GL30.glGetIntegeri(GL31.GL_UNIFORM_BUFFER_BINDING, UniformLightBuffer.UBO_BINDING);
            if (prevUboSlot != 0) {
                prevUboSlotStart = GL32.glGetInteger64i(GL31.GL_UNIFORM_BUFFER_START, UniformLightBuffer.UBO_BINDING);
                prevUboSlotSize = GL32.glGetInteger64i(GL31.GL_UNIFORM_BUFFER_SIZE, UniformLightBuffer.UBO_BINDING);
            } else {
                prevUboSlotStart = 0L;
                prevUboSlotSize = 0L;
            }
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            if (computeDepth > 0) {
                computeDepth--;
            }
            GL20.glUseProgram(prevProgram);
            restoreIndexedBuffer(GL31.GL_UNIFORM_BUFFER, UniformLightBuffer.UBO_BINDING, prevUboSlot, prevUboSlotStart, prevUboSlotSize);
            GL15.glBindBuffer(GL31.GL_UNIFORM_BUFFER, prevUbo);
        }
    }

    private static final class PixelUnpackScope implements Scope {
        private boolean closed;
        private int prevPbo;
        private int prevRowLength;
        private int prevSkipPixels;
        private int prevSkipRows;
        private int prevImageHeight;
        private int prevSkipImages;
        private int prevAlignment;
        private int prevActiveTex;

        void capture() {
            closed = false;
            prevPbo = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
            prevRowLength = GL11.glGetInteger(GL11.GL_UNPACK_ROW_LENGTH);
            prevSkipPixels = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_PIXELS);
            prevSkipRows = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS);
            prevImageHeight = GL11.glGetInteger(GL12.GL_UNPACK_IMAGE_HEIGHT);
            prevSkipImages = GL11.glGetInteger(GL12.GL_UNPACK_SKIP_IMAGES);
            prevAlignment = GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT);
            prevActiveTex = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);

            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
            GL11.glPixelStorei(GL12.GL_UNPACK_IMAGE_HEIGHT, 0);
            GL11.glPixelStorei(GL12.GL_UNPACK_SKIP_IMAGES, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            if (pixelUnpackDepth > 0) {
                pixelUnpackDepth--;
            }
            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, prevPbo);
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, prevRowLength);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, prevSkipPixels);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, prevSkipRows);
            GL11.glPixelStorei(GL12.GL_UNPACK_IMAGE_HEIGHT, prevImageHeight);
            GL11.glPixelStorei(GL12.GL_UNPACK_SKIP_IMAGES, prevSkipImages);
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, prevAlignment);
            int targetTex = prevActiveTex >= GL13.GL_TEXTURE0 ? prevActiveTex : GL13.GL_TEXTURE0;
            GlStateManager.setActiveTexture(targetTex);
            GL13.glActiveTexture(targetTex);
        }
    }
}
