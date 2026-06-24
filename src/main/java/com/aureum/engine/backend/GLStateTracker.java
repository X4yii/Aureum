package com.aureum.engine.backend;

import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;

public final class GLStateTracker {
    private GLStateTracker() {
    }

    /**
     * Zero-query cleanup for GL 4.5 MDI passes that only touch VAO, program, indirect/SSBO/UBO bindings.
     */
    public static void resetAfterMdiPass() {
        GL30.glBindVertexArray(0);
        GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, 0);
        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
        GL20.glUseProgram(0);
    }
}
