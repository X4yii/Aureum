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

    private static final class MdiScope implements Scope {
        private boolean closed;

        void capture() {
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
            GL20.glUseProgram(0);
            GL30.glBindVertexArray(0);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
            GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, 0);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, 0);
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
            GL30.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, UniformLightBuffer.UBO_BINDING, 0);
            GL15.glBindBuffer(GL31.GL_UNIFORM_BUFFER, 0);
            GlStateManager.setActiveTexture(GL13.GL_TEXTURE0);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
        }
    }

    private static final class ComputeScope implements Scope {
        void capture() {
        }

        @Override
        public void close() {
            GL20.glUseProgram(0);
            GL30.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, UniformLightBuffer.UBO_BINDING, 0);
            GL15.glBindBuffer(GL31.GL_UNIFORM_BUFFER, 0);
        }
    }

    private static final class PixelUnpackScope implements Scope {
        void capture() {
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
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
        }
    }
}
