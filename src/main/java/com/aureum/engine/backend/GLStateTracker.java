package com.aureum.engine.backend;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;

public final class GLStateTracker implements AutoCloseable {
    private final int prevVao;
    private final int prevArrayBuffer;
    private final int prevElementBuffer;
    private final int prevDrawIndirectBuffer;
    private final int prevSsbo;
    private final int prevProgram;
    private final int prevDrawFbo;
    private final int prevReadFbo;
    private final int prevActiveTexture;
    private final int prevTexture2D;
    private final boolean restoreIndirect;

    private GLStateTracker(boolean restoreIndirect) {
        this.restoreIndirect = restoreIndirect;
        this.prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        this.prevArrayBuffer = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        this.prevElementBuffer = GL11.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING);
        this.prevDrawIndirectBuffer = restoreIndirect ? GL11.glGetInteger(GL40.GL_DRAW_INDIRECT_BUFFER_BINDING) : 0;
        this.prevSsbo = restoreIndirect ? GL11.glGetInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING) : 0;
        this.prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        this.prevDrawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        this.prevReadFbo = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        this.prevActiveTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        this.prevTexture2D = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        GL13.glActiveTexture(this.prevActiveTexture);
    }

    public static GLStateTracker push(boolean includeIndirectBuffer) {
        return new GLStateTracker(includeIndirectBuffer);
    }

    @Override
    public void close() {
        GL30.glBindVertexArray(prevVao);
        GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, prevElementBuffer);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevArrayBuffer);
        if (restoreIndirect) {
            GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, prevDrawIndirectBuffer);
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, prevSsbo);
        }
        GL20.glUseProgram(prevProgram);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevReadFbo);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTexture2D);
        GL13.glActiveTexture(prevActiveTexture);
    }
}
