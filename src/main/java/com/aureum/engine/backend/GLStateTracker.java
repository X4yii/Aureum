package com.aureum.engine.backend;

import com.aureum.engine.EngineConstants;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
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
        scope.capture();
        mdiDepth++;
        return scope;
    }

    public static Scope pushComputeState() {
        ComputeScope scope = computeDepth < MAX_STACK_DEPTH ? COMPUTE_SCOPES[computeDepth] : new ComputeScope();
        scope.capture();
        computeDepth++;
        return scope;
    }

    public static Scope pushPixelUnpackState() {
        PixelUnpackScope scope = pixelUnpackDepth < MAX_STACK_DEPTH
                ? PIXEL_UNPACK_SCOPES[pixelUnpackDepth]
                : new PixelUnpackScope();
        scope.capture();
        pixelUnpackDepth++;
        return scope;
    }

    private static int sanitizeTextureUnit(int unit) {
        return unit >= GL13.GL_TEXTURE0 ? unit : GL13.GL_TEXTURE0;
    }

    private static final class MdiScope implements Scope {
        private boolean closed = true;
        private int prevProgram;
        private int prevVao;
        private int prevArrayBuffer;
        private int prevElementArrayBuffer;
        private int prevIndirectBuffer;
        private int prevSsbo;
        private int prevUbo;
        private int prevActiveTexture;

        void capture() {
            prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
            prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
            prevArrayBuffer = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
            prevElementArrayBuffer = GL11.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING);
            prevIndirectBuffer = GL11.glGetInteger(GL40.GL_DRAW_INDIRECT_BUFFER_BINDING);
            prevSsbo = GL11.glGetInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING);
            prevUbo = GL11.glGetInteger(GL31.GL_UNIFORM_BUFFER_BINDING);
            prevActiveTexture = sanitizeTextureUnit(GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
            closed = false;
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
            GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, prevIndirectBuffer);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, 0);
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, prevSsbo);
            GL30.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, EngineConstants.DYNAMIC_LIGHTS_UBO_BINDING, 0);
            GL15.glBindBuffer(GL31.GL_UNIFORM_BUFFER, prevUbo);
            GlStateAccess.syncActiveTexture(prevActiveTexture);
        }
    }

    private static final class ComputeScope implements Scope {
        private boolean closed = true;
        private int prevProgram;
        private int prevActiveTexture;

        void capture() {
            prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
            prevActiveTexture = sanitizeTextureUnit(GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
            closed = false;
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
            GlStateAccess.syncActiveTexture(prevActiveTexture);
        }
    }

    private static final class PixelUnpackScope implements Scope {
        private boolean closed = true;
        private int prevPbo;
        private int prevRowLength;
        private int prevSkipPixels;
        private int prevSkipRows;
        private int prevImageHeight;
        private int prevSkipImages;
        private int prevAlignment;
        private int prevActiveTexture;

        void capture() {
            prevPbo = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
            prevRowLength = GL11.glGetInteger(GL11.GL_UNPACK_ROW_LENGTH);
            prevSkipPixels = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_PIXELS);
            prevSkipRows = GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS);
            prevImageHeight = GL11.glGetInteger(GL12.GL_UNPACK_IMAGE_HEIGHT);
            prevSkipImages = GL11.glGetInteger(GL12.GL_UNPACK_SKIP_IMAGES);
            prevAlignment = GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT);
            prevActiveTexture = sanitizeTextureUnit(GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));

            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
            GL11.glPixelStorei(GL12.GL_UNPACK_IMAGE_HEIGHT, 0);
            GL11.glPixelStorei(GL12.GL_UNPACK_SKIP_IMAGES, 0);
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
            closed = false;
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
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, prevAlignment > 0 ? prevAlignment : 4);
            GlStateAccess.syncActiveTexture(prevActiveTexture);
        }
    }
}
