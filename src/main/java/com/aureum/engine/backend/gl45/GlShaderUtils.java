package com.aureum.engine.backend.gl45;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL43;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

public final class GlShaderUtils {
    private static final String CELESTIAL_FOG_HELPER_PATH = "/assets/aureum/shaders/celestial_fog.glsl";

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

    public static String injectDefines(String source, String definesBlock) {
        if (definesBlock == null || definesBlock.isEmpty()) {
            return source;
        }
        String[] lines = source.split("\n");
        StringBuilder preamble = new StringBuilder(source.length() + definesBlock.length() + 16);
        int bodyStart = 0;
        for (int i = 0; i < lines.length; i++) {
            String trimmed = lines[i].trim();
            if (trimmed.startsWith("#version") || trimmed.startsWith("#extension") || trimmed.isEmpty()) {
                preamble.append(lines[i]).append('\n');
                bodyStart = i + 1;
            } else {
                break;
            }
        }
        preamble.append(definesBlock).append('\n');
        for (int i = bodyStart; i < lines.length; i++) {
            preamble.append(lines[i]).append('\n');
        }
        return preamble.toString();
    }

    public static String injectSkyFogDefines(String source, float skyBlendEnd, String extraDefines) {
        float safeEnd = Float.isFinite(skyBlendEnd) && skyBlendEnd > 0.0f ? skyBlendEnd : 0.35f;
        String formatted = safeEnd >= 0.0001f && safeEnd < 1000000.0f
                ? String.format(Locale.ROOT, "%.4f", safeEnd)
                : Float.toString(safeEnd);
        String celestialHelper = loadResource(CELESTIAL_FOG_HELPER_PATH);
        String skyDefine = "#define SKY_FOG_BLEND_END " + formatted;
        String combined = (extraDefines == null || extraDefines.isEmpty())
                ? skyDefine + "\n" + celestialHelper
                : skyDefine + "\n" + extraDefines + "\n" + celestialHelper;
        return injectDefines(source, combined);
    }

    public static int compileShader(int type, String src) {
        int id = GL20.glCreateShader(type);
        if (id == 0) {
            throw new IllegalStateException("glCreateShader(" + type + ") returned 0");
        }
        GL20.glShaderSource(id, src);
        GL20.glCompileShader(id);
        if (GL20.glGetShaderi(id, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            String log = GL20.glGetShaderInfoLog(id);
            GL20.glDeleteShader(id);
            throw new IllegalStateException("Failed to compile shader (" + type + "): " + log);
        }
        return id;
    }

    public static int linkProgram(String vertSrc, String fragSrc) {
        int vert = compileShader(GL20.GL_VERTEX_SHADER, vertSrc);
        int frag;
        try {
            frag = compileShader(GL20.GL_FRAGMENT_SHADER, fragSrc);
        } catch (RuntimeException e) {
            GL20.glDeleteShader(vert);
            throw e;
        }

        int programId = GL20.glCreateProgram();
        GL20.glAttachShader(programId, vert);
        GL20.glAttachShader(programId, frag);
        GL20.glLinkProgram(programId);

        if (GL20.glGetProgrami(programId, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
            String log = GL20.glGetProgramInfoLog(programId);
            GL20.glDeleteShader(vert);
            GL20.glDeleteShader(frag);
            GL20.glDeleteProgram(programId);
            throw new IllegalStateException("Failed to link shader program: " + log);
        }

        GL20.glDetachShader(programId, vert);
        GL20.glDetachShader(programId, frag);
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
            throw new IllegalStateException("Failed to link compute program: " + log);
        }

        GL20.glDetachShader(programId, comp);
        GL20.glDeleteShader(comp);
        return programId;
    }
}
