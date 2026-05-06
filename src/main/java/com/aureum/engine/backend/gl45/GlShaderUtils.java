package com.aureum.engine.backend.gl45;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL43;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Shared GLSL resource loader, shader compiler, and program linker.
 */
public final class GlShaderUtils {
    private GlShaderUtils() {
    }

    public static String loadResource(String path) {
        try (InputStream is = GlShaderUtils.class.getResourceAsStream(path)) {
            if (is == null) {
                throw new IllegalStateException("Missing shader resource: " + path);
            }
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Failed reading shader resource: " + path, e);
        }
    }

    public static int compileShader(int type, String src) {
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

    public static int linkProgram(String vertSrc, String fragSrc) {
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
            throw new IllegalStateException("Failed to link Aureum shader program: " + log);
        }

        GL20.glDeleteShader(vert);
        GL20.glDeleteShader(frag);
        return programId;
    }

    public static int linkComputeProgram(String computeSrc) {
        int comp = compileShader(GL43.GL_COMPUTE_SHADER, computeSrc);
        int programId = GL20.glCreateProgram();
        GL20.glAttachShader(programId, comp);
        GL20.glLinkProgram(programId);

        if (GL20.glGetProgrami(programId, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
            String log = GL20.glGetProgramInfoLog(programId);
            GL20.glDeleteShader(comp);
            GL20.glDeleteProgram(programId);
            throw new IllegalStateException("Failed to link Aureum compute program: " + log);
        }

        GL20.glDeleteShader(comp);
        return programId;
    }
}
