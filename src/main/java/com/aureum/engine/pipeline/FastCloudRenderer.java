package com.aureum.engine.pipeline;

import com.aureum.AureumMod;
import com.aureum.engine.backend.GlStateAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.IResourceManagerReloadListener;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.util.Arrays;

public final class FastCloudRenderer implements IResourceManagerReloadListener {
    public static final int GRID_SIZE = 256;
    public static final float CELL_SIZE = 12.0f;
    public static final float CLOUD_HEIGHT = 4.0f;
    public static final float TILE_WORLD_SIZE = GRID_SIZE * CELL_SIZE;
    private static final float DRAW_RADIUS_BLOCKS = 384.0f;
    private static final ResourceLocation CLOUDS_TEXTURE = new ResourceLocation("textures/environment/clouds.png");
    private static final FastCloudRenderer INSTANCE = new FastCloudRenderer();

    private int vboId = 0;
    private int topStart, topCount;
    private int bottomStart, bottomCount;
    private int xSideStart, xSideCount;
    private int zSideStart, zSideCount;
    private int totalVertices = 0;
    private boolean meshUploaded = false;
    private boolean builtFancy = false;
    private boolean loadFailed = false;
    private boolean[] cachedCloudMask = null;

    private FastCloudRenderer() {
    }

    public static FastCloudRenderer getInstance() {
        return INSTANCE;
    }

    @Override
    public void onResourceManagerReload(IResourceManager resourceManager) {
        invalidate();
    }

    public void invalidate() {
        if (vboId != 0) {
            GL15.glDeleteBuffers(vboId);
            vboId = 0;
        }
        meshUploaded = false;
        totalVertices = 0;
        loadFailed = false;
        cachedCloudMask = null;
    }

    public boolean render(float partialTicks, double camX, double camY, double camZ) {
        Minecraft mc = Minecraft.getMinecraft();
        if (!AureumMod.getConfig().enableFastClouds
                || mc.world == null
                || !mc.world.provider.isSurfaceWorld()
                || mc.world.provider.getCloudRenderer() != null) {
            return false;
        }
        int cloudsMode = mc.gameSettings.shouldRenderClouds();
        if (cloudsMode == 0) {
            return true;
        }
        boolean fancy = cloudsMode == 2;
        if (!ensureMeshUploaded(mc, fancy)) {
            return false;
        }
        if (totalVertices == 0) {
            return true;
        }

        Vec3d color = mc.world.getCloudColour(partialTicks);
        float cr = (float) color.x;
        float cg = (float) color.y;
        float cb = (float) color.z;

        double cloudTime = (mc.world.getTotalWorldTime() + partialTicks) * 0.03;
        double worldX = camX + cloudTime;
        double worldZ = camZ;
        double offsetX = worldX - Math.floor(worldX / TILE_WORLD_SIZE) * TILE_WORLD_SIZE;
        double offsetZ = worldZ - Math.floor(worldZ / TILE_WORLD_SIZE) * TILE_WORLD_SIZE;
        float cloudY = mc.world.provider.getCloudHeight() - (float) camY + 0.33f;

        int prevDepthFunc = GlStateAccess.getDepthFunc();
        GlStateManager.disableCull();
        GlStateManager.disableTexture2D();
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        if (fancy) {
            GlStateManager.depthFunc(GL11.GL_LEQUAL);
        }

        GL30.glBindVertexArray(0);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId);
        GL11.glEnableClientState(GL11.GL_VERTEX_ARRAY);
        GL11.glVertexPointer(3, GL11.GL_FLOAT, 12, 0L);

        try {
            float drawRadius = Math.max(DRAW_RADIUS_BLOCKS, (mc.gameSettings.renderDistanceChunks + 4) * 16.0f);
            int minTx = offsetX < drawRadius ? -1 : 0;
            int maxTx = (TILE_WORLD_SIZE - offsetX) < drawRadius ? 1 : 0;
            int minTz = offsetZ < drawRadius ? -1 : 0;
            int maxTz = (TILE_WORLD_SIZE - offsetZ) < drawRadius ? 1 : 0;

            for (int tz = minTz; tz <= maxTz; tz++) {
                float transZ = (float) (-offsetZ + tz * TILE_WORLD_SIZE);
                for (int tx = minTx; tx <= maxTx; tx++) {
                    float transX = (float) (-offsetX + tx * TILE_WORLD_SIZE);
                    GlStateManager.pushMatrix();
                    GlStateManager.translate(transX, cloudY, transZ);
                    if (fancy) {
                        GlStateManager.colorMask(false, false, false, false);
                        drawAllRanges(cr, cg, cb, false);
                        GlStateManager.colorMask(true, true, true, true);
                        drawAllRanges(cr, cg, cb, true);
                    } else {
                        GlStateManager.color(cr, cg, cb, 0.8f);
                        GL11.glDrawArrays(GL11.GL_QUADS, bottomStart, bottomCount);
                    }
                    GlStateManager.popMatrix();
                }
            }
        } finally {
            GL11.glDisableClientState(GL11.GL_VERTEX_ARRAY);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            if (fancy) {
                GlStateManager.depthFunc(prevDepthFunc);
            }
            GlStateManager.colorMask(true, true, true, true);
            GlStateManager.color(1.0f, 1.0f, 1.0f, 1.0f);
            GlStateManager.disableBlend();
            GlStateManager.enableTexture2D();
            GlStateManager.enableCull();
        }
        return true;
    }

    private void drawAllRanges(float cr, float cg, float cb, boolean setColors) {
        if (topCount > 0) {
            if (setColors) {
                GlStateManager.color(cr, cg, cb, 0.8f);
            }
            GL11.glDrawArrays(GL11.GL_QUADS, topStart, topCount);
        }
        if (bottomCount > 0) {
            if (setColors) {
                GlStateManager.color(cr * 0.7f, cg * 0.7f, cb * 0.7f, 0.8f);
            }
            GL11.glDrawArrays(GL11.GL_QUADS, bottomStart, bottomCount);
        }
        if (xSideCount > 0) {
            if (setColors) {
                GlStateManager.color(cr * 0.9f, cg * 0.9f, cb * 0.9f, 0.8f);
            }
            GL11.glDrawArrays(GL11.GL_QUADS, xSideStart, xSideCount);
        }
        if (zSideCount > 0) {
            if (setColors) {
                GlStateManager.color(cr * 0.8f, cg * 0.8f, cb * 0.8f, 0.8f);
            }
            GL11.glDrawArrays(GL11.GL_QUADS, zSideStart, zSideCount);
        }
    }

    private boolean ensureMeshUploaded(Minecraft mc, boolean fancy) {
        if (loadFailed) {
            return false;
        }
        if (meshUploaded && vboId != 0 && builtFancy == fancy) {
            return true;
        }
        boolean[] solid = cachedCloudMask;
        if (solid == null) {
            solid = loadCloudMask(mc);
            if (solid == null) {
                loadFailed = true;
                return false;
            }
            cachedCloudMask = solid;
        }
        CloudMeshData data = buildCloudMesh(solid, fancy);
        if (vboId == 0) {
            vboId = GL15.glGenBuffers();
        }
        if (data.totalVertices() > 0) {
            FloatBuffer buf = MemoryUtil.memAllocFloat(data.vertices().length);
            try {
                buf.put(data.vertices()).flip();
                GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId);
                GL15.glBufferData(GL15.GL_ARRAY_BUFFER, buf, GL15.GL_STATIC_DRAW);
                GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            } finally {
                MemoryUtil.memFree(buf);
            }
        }
        this.topStart = data.topStart();
        this.topCount = data.topCount();
        this.bottomStart = data.bottomStart();
        this.bottomCount = data.bottomCount();
        this.xSideStart = data.xSideStart();
        this.xSideCount = data.xSideCount();
        this.zSideStart = data.zSideStart();
        this.zSideCount = data.zSideCount();
        this.totalVertices = data.totalVertices();
        this.meshUploaded = true;
        this.builtFancy = fancy;
        return true;
    }

    private static boolean[] loadCloudMask(Minecraft mc) {
        try (IResource res = mc.getResourceManager().getResource(CLOUDS_TEXTURE);
             InputStream is = res.getInputStream()) {
            BufferedImage img = ImageIO.read(is);
            if (img == null || img.getWidth() <= 0 || img.getHeight() <= 0) {
                return null;
            }
            int w = img.getWidth();
            int h = img.getHeight();
            boolean[] solid = new boolean[GRID_SIZE * GRID_SIZE];
            for (int z = 0; z < GRID_SIZE; z++) {
                int sz = (z * h) / GRID_SIZE;
                for (int x = 0; x < GRID_SIZE; x++) {
                    int sx = (x * w) / GRID_SIZE;
                    int argb = img.getRGB(sx, sz);
                    int alpha = (argb >>> 24) & 0xFF;
                    solid[z * GRID_SIZE + x] = alpha >= 128;
                }
            }
            return solid;
        } catch (Exception e) {
            AureumMod.LOGGER.warn("Failed loading cloud texture for FastCloudRenderer; falling back to vanilla.", e);
            return null;
        }
    }

    public record CloudMeshData(
            float[] vertices,
            int topStart, int topCount,
            int bottomStart, int bottomCount,
            int xSideStart, int xSideCount,
            int zSideStart, int zSideCount
    ) {
        public int totalVertices() {
            return topCount + bottomCount + xSideCount + zSideCount;
        }
    }

    public static CloudMeshData buildCloudMesh(boolean[] solid, boolean fancy) {
        FloatListBuilder out = new FloatListBuilder(16384);
        boolean[] visited = new boolean[GRID_SIZE * GRID_SIZE];

        int topStart = 0;
        int topCount = 0;
        if (fancy) {
            emitGreedyHorizontalFaces(solid, visited, CLOUD_HEIGHT, out);
            topCount = out.vertexCount() - topStart;
        }

        int bottomStart = out.vertexCount();
        emitGreedyHorizontalFaces(solid, visited, 0.0f, out);
        int bottomCount = out.vertexCount() - bottomStart;

        int xSideStart = out.vertexCount();
        int xSideCount = 0;
        int zSideStart = out.vertexCount();
        int zSideCount = 0;

        if (fancy) {
            for (int x = 0; x < GRID_SIZE; x++) {
                int xPrev = (x - 1) & (GRID_SIZE - 1);
                int xNext = (x + 1) & (GRID_SIZE - 1);
                emitGreedyXSide(solid, x, xPrev, x * CELL_SIZE, out);
                emitGreedyXSide(solid, x, xNext, (x + 1) * CELL_SIZE, out);
            }
            xSideCount = out.vertexCount() - xSideStart;

            zSideStart = out.vertexCount();
            for (int z = 0; z < GRID_SIZE; z++) {
                int zPrev = (z - 1) & (GRID_SIZE - 1);
                int zNext = (z + 1) & (GRID_SIZE - 1);
                emitGreedyZSide(solid, z, zPrev, z * CELL_SIZE, out);
                emitGreedyZSide(solid, z, zNext, (z + 1) * CELL_SIZE, out);
            }
            zSideCount = out.vertexCount() - zSideStart;
        }

        return new CloudMeshData(
                out.toArray(),
                topStart, topCount,
                bottomStart, bottomCount,
                xSideStart, xSideCount,
                zSideStart, zSideCount
        );
    }

    private static void emitGreedyHorizontalFaces(boolean[] solid, boolean[] visited, float y, FloatListBuilder out) {
        Arrays.fill(visited, false);
        for (int z = 0; z < GRID_SIZE; z++) {
            int row = z * GRID_SIZE;
            for (int x = 0; x < GRID_SIZE; x++) {
                int idx = row + x;
                if (!solid[idx] || visited[idx]) {
                    continue;
                }
                int w = 1;
                while (x + w < GRID_SIZE && solid[row + x + w] && !visited[row + x + w]) {
                    w++;
                }
                int h = 1;
                outer:
                while (z + h < GRID_SIZE) {
                    int nRow = (z + h) * GRID_SIZE;
                    for (int k = 0; k < w; k++) {
                        if (!solid[nRow + x + k] || visited[nRow + x + k]) {
                            break outer;
                        }
                    }
                    h++;
                }
                for (int dz = 0; dz < h; dz++) {
                    int vRow = (z + dz) * GRID_SIZE;
                    for (int dx = 0; dx < w; dx++) {
                        visited[vRow + x + dx] = true;
                    }
                }
                float x0 = x * CELL_SIZE;
                float z0 = z * CELL_SIZE;
                float x1 = (x + w) * CELL_SIZE;
                float z1 = (z + h) * CELL_SIZE;
                out.addQuad(x0, y, z0, x1, y, z0, x1, y, z1, x0, y, z1);
            }
        }
    }

    private static void emitGreedyXSide(boolean[] solid, int x, int neighborX, float worldX, FloatListBuilder out) {
        int z = 0;
        while (z < GRID_SIZE) {
            int idx = z * GRID_SIZE + x;
            int nIdx = z * GRID_SIZE + neighborX;
            if (solid[idx] && !solid[nIdx]) {
                int startZ = z;
                z++;
                while (z < GRID_SIZE && solid[z * GRID_SIZE + x] && !solid[z * GRID_SIZE + neighborX]) {
                    z++;
                }
                float z0 = startZ * CELL_SIZE;
                float z1 = z * CELL_SIZE;
                out.addQuad(worldX, 0.0f, z0, worldX, CLOUD_HEIGHT, z0, worldX, CLOUD_HEIGHT, z1, worldX, 0.0f, z1);
            } else {
                z++;
            }
        }
    }

    private static void emitGreedyZSide(boolean[] solid, int z, int neighborZ, float worldZ, FloatListBuilder out) {
        int row = z * GRID_SIZE;
        int nRow = neighborZ * GRID_SIZE;
        int x = 0;
        while (x < GRID_SIZE) {
            if (solid[row + x] && !solid[nRow + x]) {
                int startX = x;
                x++;
                while (x < GRID_SIZE && solid[row + x] && !solid[nRow + x]) {
                    x++;
                }
                float x0 = startX * CELL_SIZE;
                float x1 = x * CELL_SIZE;
                out.addQuad(x0, 0.0f, worldZ, x1, 0.0f, worldZ, x1, CLOUD_HEIGHT, worldZ, x0, CLOUD_HEIGHT, worldZ);
            } else {
                x++;
            }
        }
    }

    private static final class FloatListBuilder {
        private float[] data;
        private int size = 0;

        FloatListBuilder(int initialFloats) {
            this.data = new float[initialFloats];
        }

        void addQuad(
                float x0, float y0, float z0,
                float x1, float y1, float z1,
                float x2, float y2, float z2,
                float x3, float y3, float z3
        ) {
            if (size + 12 > data.length) {
                data = Arrays.copyOf(data, Math.max(data.length * 2, size + 12));
            }
            data[size++] = x0; data[size++] = y0; data[size++] = z0;
            data[size++] = x1; data[size++] = y1; data[size++] = z1;
            data[size++] = x2; data[size++] = y2; data[size++] = z2;
            data[size++] = x3; data[size++] = y3; data[size++] = z3;
        }

        int vertexCount() {
            return size / 3;
        }

        float[] toArray() {
            return Arrays.copyOf(data, size);
        }
    }
}
