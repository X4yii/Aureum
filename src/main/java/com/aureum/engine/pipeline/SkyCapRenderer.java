package com.aureum.engine.pipeline;

import com.aureum.AureumMod;
import net.minecraft.client.renderer.GlStateManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.FloatBuffer;

public final class SkyCapRenderer {
    public static final float CAP_HEIGHT = 16.0f;
    public static final int SEGMENTS = 32;
    public static final float[] RINGS = {0.0f, 0.04f, 0.10f, 0.18f, 0.28f, 0.40f, 0.52f, 0.62f, 0.74f, 0.87f, 1.0f};
    private static final float FALLBACK_FAR_PLANE = 128.0f;
    private static final float MIN_OUTER_RADIUS = 32.0f;
    private static final float FAR_PLANE_SCALE = 1.65f;
    private static final double VANILLA_DEFAULT_HORIZON = 63.0;
    private static final SkyCapRenderer INSTANCE = new SkyCapRenderer();

    private int vboId = 0;
    private int vertexCount = 0;
    private boolean uploaded = false;
    private boolean initFailed = false;

    private SkyCapRenderer() {
    }

    public static SkyCapRenderer getInstance() {
        return INSTANCE;
    }

    public static boolean shouldSuppressVoidHemisphere(double cameraEyeY, boolean enableSkyHorizonFix) {
        return enableSkyHorizonFix && (Double.isNaN(cameraEyeY) || cameraEyeY >= 0.0);
    }

    public static double resolveAdjustedHorizon(
            double originalHorizon,
            int dimensionId,
            boolean isSurfaceWorld,
            boolean enableSkyHorizonFix
    ) {
        if (!enableSkyHorizonFix || !isSurfaceWorld) {
            return originalHorizon;
        }
        if (dimensionId == 0 || Math.abs(originalHorizon - VANILLA_DEFAULT_HORIZON) < 1e-6) {
            return Double.isFinite(originalHorizon) ? Math.min(originalHorizon, 0.0) : 0.0;
        }
        return originalHorizon;
    }

    public static float computeOuterRadius(float farPlaneDistance) {
        float safeFar = Float.isFinite(farPlaneDistance) && farPlaneDistance > 0.0f
                ? farPlaneDistance
                : FALLBACK_FAR_PLANE;
        double scaled = (double) safeFar * FAR_PLANE_SCALE;
        if (!Double.isFinite(scaled) || scaled >= Float.MAX_VALUE) {
            return Float.MAX_VALUE;
        }
        return (float) Math.max(MIN_OUTER_RADIUS, scaled);
    }

    public static float[] buildRadialSkyCapVertices() {
        int ringCount = RINGS.length;
        int triangleCount = SEGMENTS + Math.max(0, ringCount - 2) * SEGMENTS * 2;
        float[] vertices = new float[triangleCount * 3 * 3];
        double step = (Math.PI * 2.0) / SEGMENTS;
        int out = 0;

        float rInner = RINGS[0];
        float rFirst = RINGS[1];
        for (int s = 0; s < SEGMENTS; s++) {
            double a0 = step * s;
            double a1 = step * ((s + 1) % SEGMENTS);
            float x0 = (float) Math.cos(a0);
            float z0 = (float) Math.sin(a0);
            float x1 = (float) Math.cos(a1);
            float z1 = (float) Math.sin(a1);

            vertices[out++] = x0 * rInner;
            vertices[out++] = CAP_HEIGHT;
            vertices[out++] = z0 * rInner;
            vertices[out++] = x0 * rFirst;
            vertices[out++] = CAP_HEIGHT;
            vertices[out++] = z0 * rFirst;
            vertices[out++] = x1 * rFirst;
            vertices[out++] = CAP_HEIGHT;
            vertices[out++] = z1 * rFirst;
        }

        for (int r = 1; r < ringCount - 1; r++) {
            float r0 = RINGS[r];
            float r1 = RINGS[r + 1];
            for (int s = 0; s < SEGMENTS; s++) {
                double a0 = step * s;
                double a1 = step * ((s + 1) % SEGMENTS);
                float c0 = (float) Math.cos(a0);
                float s0 = (float) Math.sin(a0);
                float c1 = (float) Math.cos(a1);
                float s1 = (float) Math.sin(a1);

                float ax = c0 * r0;
                float az = s0 * r0;
                float bx = c0 * r1;
                float bz = s0 * r1;
                float cx = c1 * r1;
                float cz = s1 * r1;
                float dx = c1 * r0;
                float dz = s1 * r0;

                vertices[out++] = ax;
                vertices[out++] = CAP_HEIGHT;
                vertices[out++] = az;
                vertices[out++] = bx;
                vertices[out++] = CAP_HEIGHT;
                vertices[out++] = bz;
                vertices[out++] = cx;
                vertices[out++] = CAP_HEIGHT;
                vertices[out++] = cz;

                vertices[out++] = ax;
                vertices[out++] = CAP_HEIGHT;
                vertices[out++] = az;
                vertices[out++] = cx;
                vertices[out++] = CAP_HEIGHT;
                vertices[out++] = cz;
                vertices[out++] = dx;
                vertices[out++] = CAP_HEIGHT;
                vertices[out++] = dz;
            }
        }
        return vertices;
    }

    public boolean renderUpperCap(float farPlaneDistance) {
        if (initFailed) {
            return false;
        }
        if (!ensureUploaded()) {
            return false;
        }
        float outerRadius = computeOuterRadius(farPlaneDistance);
        try {
            GL30.glBindVertexArray(0);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId);
            GL11.glEnableClientState(GL11.GL_VERTEX_ARRAY);
            GL11.glVertexPointer(3, GL11.GL_FLOAT, 12, 0L);

            GlStateManager.pushMatrix();
            try {
                GlStateManager.scale(outerRadius, 1.0f, outerRadius);
                GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, vertexCount);
            } finally {
                GlStateManager.popMatrix();
            }
            return true;
        } catch (Throwable t) {
            AureumMod.LOGGER.error("Failed rendering SkyCapRenderer; falling back to vanilla sky geometry.", t);
            destroy();
            initFailed = true;
            return false;
        } finally {
            GL11.glDisableClientState(GL11.GL_VERTEX_ARRAY);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GL30.glBindVertexArray(0);
        }
    }

    private boolean ensureUploaded() {
        if (uploaded && vboId != 0 && vertexCount > 0) {
            return true;
        }
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int prevArrayBuf = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        FloatBuffer buf = null;
        try {
            float[] vertices = buildRadialSkyCapVertices();
            vertexCount = vertices.length / 3;
            vboId = GL15.glGenBuffers();
            buf = MemoryUtil.memAllocFloat(vertices.length);
            buf.put(vertices).flip();
            GL30.glBindVertexArray(0);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, buf, GL15.GL_STATIC_DRAW);
            uploaded = true;
            return true;
        } catch (Throwable t) {
            AureumMod.LOGGER.error("Failed uploading SkyCapRenderer geometry; falling back to vanilla sky geometry.", t);
            destroy();
            initFailed = true;
            return false;
        } finally {
            if (buf != null) {
                MemoryUtil.memFree(buf);
            }
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevArrayBuf);
            GL30.glBindVertexArray(prevVao);
        }
    }

    public void destroy() {
        if (vboId != 0) {
            GL15.glDeleteBuffers(vboId);
            vboId = 0;
        }
        vertexCount = 0;
        uploaded = false;
        initFailed = false;
    }
}
