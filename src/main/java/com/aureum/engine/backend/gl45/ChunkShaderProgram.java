package com.aureum.engine.backend.gl45;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

public final class ChunkShaderProgram {
    private ProgramVariant solidVariant;
    private ProgramVariant cutoutVariant;

    public void initialize() {
        String vertSrc = loadResource("/assets/aureum/shaders/chunk.vert");
        String fragSrc = loadResource("/assets/aureum/shaders/chunk.frag");
        String cutoutFragSrc = fragSrc.replaceFirst(
                "#version 450 compatibility",
                "#version 450 compatibility\n#define ALPHA_CUTOUT"
        );

        solidVariant = linkVariant(vertSrc, fragSrc, false);
        cutoutVariant = linkVariant(vertSrc, cutoutFragSrc, true);
    }

    public void bind(
            float[] mvpMatrix,
            int camBlockX, int camBlockY, int camBlockZ,
            float camFracX, float camFracY, float camFracZ,
            float alphaCutoff,
            int fogMode,
            float fogR, float fogG, float fogB,
            float fogStart, float fogEnd, float fogDensity
    ) {
        ProgramVariant variant = alphaCutoff > 0.0f ? cutoutVariant : solidVariant;
        GL20.glUseProgram(variant.programId);
        GL20.glUniformMatrix4fv(variant.uModelViewProj, false, mvpMatrix);
        GL20.glUniform3i(variant.uCameraBlock, camBlockX, camBlockY, camBlockZ);
        GL20.glUniform3f(variant.uCameraFrac, camFracX, camFracY, camFracZ);
        GL20.glUniform1i(variant.uBlockAtlas, 0);
        GL20.glUniform1i(variant.uLightmap, 1);
        if (variant.hasCutoff) {
            GL20.glUniform1f(variant.uAlphaCutoff, alphaCutoff);
        }
        GL20.glUniform1i(variant.uFogMode, fogMode);
        GL20.glUniform4f(variant.uFogColor, fogR, fogG, fogB, 1.0f);
        GL20.glUniform1f(variant.uFogStart, fogStart);
        GL20.glUniform1f(variant.uFogEnd, fogEnd);
        GL20.glUniform1f(variant.uFogDensity, fogDensity);
    }

    public void destroy() {
        if (solidVariant != null) {
            GL20.glDeleteProgram(solidVariant.programId);
            solidVariant = null;
        }
        if (cutoutVariant != null) {
            GL20.glDeleteProgram(cutoutVariant.programId);
            cutoutVariant = null;
        }
    }

    private static ProgramVariant linkVariant(String vertSrc, String fragSrc, boolean hasCutoff) {
        int vert = compileShader(GL20.GL_VERTEX_SHADER, vertSrc);
        int frag = compileShader(GL20.GL_FRAGMENT_SHADER, fragSrc);

        int programId = GL20.glCreateProgram();
        GL20.glAttachShader(programId, vert);
        GL20.glAttachShader(programId, frag);
        GL20.glLinkProgram(programId);

        if (GL20.glGetProgrami(programId, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
            String log = GL20.glGetProgramInfoLog(programId);
            GL20.glDeleteShader(vert);
            GL20.glDeleteShader(frag);
            GL20.glDeleteProgram(programId);
            throw new IllegalStateException("Failed to link Aureum chunk shader: " + log);
        }

        GL20.glDeleteShader(vert);
        GL20.glDeleteShader(frag);

        return new ProgramVariant(
                programId,
                hasCutoff,
                GL20.glGetUniformLocation(programId, "uModelViewProj"),
                GL20.glGetUniformLocation(programId, "uCameraBlock"),
                GL20.glGetUniformLocation(programId, "uCameraFrac"),
                GL20.glGetUniformLocation(programId, "uBlockAtlas"),
                GL20.glGetUniformLocation(programId, "uLightmap"),
                hasCutoff ? GL20.glGetUniformLocation(programId, "uAlphaCutoff") : -1,
                GL20.glGetUniformLocation(programId, "uFogMode"),
                GL20.glGetUniformLocation(programId, "uFogColor"),
                GL20.glGetUniformLocation(programId, "uFogStart"),
                GL20.glGetUniformLocation(programId, "uFogEnd"),
                GL20.glGetUniformLocation(programId, "uFogDensity")
        );
    }

    private static int compileShader(int type, String src) {
        int id = GL20.glCreateShader(type);
        GL20.glShaderSource(id, src);
        GL20.glCompileShader(id);
        if (GL20.glGetShaderi(id, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            String log = GL20.glGetShaderInfoLog(id);
            GL20.glDeleteShader(id);
            throw new IllegalStateException("Failed to compile Aureum shader (" + type + "): " + log);
        }
        return id;
    }

    private static String loadResource(String path) {
        try (InputStream is = ChunkShaderProgram.class.getResourceAsStream(path)) {
            if (is == null) {
                throw new IllegalStateException("Missing shader resource: " + path);
            }
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Failed reading shader resource: " + path, e);
        }
    }

    private record ProgramVariant(
            int programId,
            boolean hasCutoff,
            int uModelViewProj,
            int uCameraBlock,
            int uCameraFrac,
            int uBlockAtlas,
            int uLightmap,
            int uAlphaCutoff,
            int uFogMode,
            int uFogColor,
            int uFogStart,
            int uFogEnd,
            int uFogDensity
    ) {
    }
}
