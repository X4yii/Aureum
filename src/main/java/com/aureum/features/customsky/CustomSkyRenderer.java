package com.aureum.features.customsky;

import com.aureum.AureumMod;
import com.aureum.core.ResourcePackScanner;
import com.aureum.engine.backend.GlStateAccess;
import com.aureum.engine.pipeline.FogStateMirror;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.IResourceManagerReloadListener;
import net.minecraft.entity.Entity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.biome.Biome;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;

public final class CustomSkyRenderer implements IResourceManagerReloadListener {
    private static final CustomSkyRenderer INSTANCE = new CustomSkyRenderer();
    private static final String[] SKY_PREFIXES = {"mcpatcher/sky/", "optifine/sky/"};
    private static final int VERTEX_STRIDE_BYTES = 20;
    private static final int INDEX_COUNT = 36;
    private static final float SKY_RADIUS = 100.0f;

    private final BlockPos.MutableBlockPos camPosScratch = new BlockPos.MutableBlockPos();
    private volatile Int2ObjectOpenHashMap<List<CustomSkyLayer>> layersByDim = new Int2ObjectOpenHashMap<>();

    private int vboId = 0;
    private int iboId = 0;
    private boolean glInitialized = false;

    private CustomSkyRenderer() {
    }

    public static CustomSkyRenderer getInstance() {
        return INSTANCE;
    }

    @Override
    public void onResourceManagerReload(IResourceManager resourceManager) {
        Int2ObjectOpenHashMap<List<CustomSkyLayer>> map = new Int2ObjectOpenHashMap<>();
        java.util.Set<String> domains = resourceManager.getResourceDomains();
        if (domains == null || domains.isEmpty()) {
            domains = java.util.Collections.singleton("minecraft");
        }
        List<ResourceLocation> propFiles = new ArrayList<>();
        for (String domain : domains) {
            for (String prefix : SKY_PREFIXES) {
                propFiles.addAll(ResourcePackScanner.findResources(domain, prefix, ".properties"));
            }
        }
        int loaded = 0;
        for (ResourceLocation loc : propFiles) {
            int dim = CustomSkyParser.parseDimensionFromPath(loc.getPath());
            if (dim == Integer.MIN_VALUE) {
                continue;
            }
            try (IResource res = resourceManager.getResource(loc); InputStream is = res.getInputStream()) {
                CustomSkyLayer layer = CustomSkyParser.parse(loc, is);
                if (layer != null && resourceExists(resourceManager, layer.source)) {
                    map.computeIfAbsent(dim, k -> new ArrayList<>(4)).add(layer);
                    loaded++;
                }
            } catch (IOException | RuntimeException e) {
                AureumMod.LOGGER.warn("Skipping invalid Custom Sky layer {}: {}", loc, e.getMessage());
            }
        }
        this.layersByDim = map;
        if (loaded > 0) {
            AureumMod.LOGGER.info("Loaded {} Custom Sky layers across {} dimensions.", loaded, map.size());
        }
    }

    public void render(WorldClient world, float partialTicks) {
        if (!AureumMod.getConfig().enableCustomSky || world == null) {
            return;
        }
        if (world.provider.getSkyRenderer() != null) {
            return;
        }
        int dim = world.provider.getDimension();
        List<CustomSkyLayer> layers = layersByDim.get(dim);
        if (layers == null || layers.isEmpty()) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        Entity view = mc.getRenderViewEntity();
        if (view == null) {
            return;
        }
        int camX = (int) Math.floor(view.posX);
        int camY = Math.max(0, Math.min(255, (int) Math.floor(view.posY + view.getEyeHeight())));
        int camZ = (int) Math.floor(view.posZ);
        camPosScratch.setPos(camX, camY, camZ);

        ensureGlGeometry();
        if (!glInitialized) {
            return;
        }

        long rawWorldTime = world.getWorldTime();
        long effectiveTime = CustomSkyLayer.resolveEffectiveWorldTime(rawWorldTime);
        float timeOfDay = (float) (effectiveTime % CustomSkyLayer.TICKS_PER_DAY) + (rawWorldTime < 0L ? 0.0f : partialTicks);
        float celestialAngle = world.getCelestialAngle(partialTicks);
        float rain = world.getRainStrength(partialTicks);
        float thunder = world.getThunderStrength(partialTicks);
        Biome biome = world.getBiome(camPosScratch);

        boolean prevFog = FogStateMirror.isEnabled();
        boolean prevTexture2D = GlStateAccess.isTexture2DEnabled();
        boolean prevBlend = GlStateAccess.isBlendEnabled();
        boolean prevAlpha = GlStateAccess.isAlphaEnabled();
        boolean prevDepthMask = GlStateAccess.isDepthMask();
        int prevBlendSrcRgb = GlStateAccess.getBlendSrcRgb();
        int prevBlendDstRgb = GlStateAccess.getBlendDstRgb();
        int prevBlendSrcAlpha = GlStateAccess.getBlendSrcAlpha();
        int prevBlendDstAlpha = GlStateAccess.getBlendDstAlpha();
        int prevBlendEq = GL11.glGetInteger(GL20.GL_BLEND_EQUATION_RGB);

        GlStateManager.enableTexture2D();
        GlStateManager.depthMask(false);
        GlStateManager.disableFog();

        GL30.glBindVertexArray(0);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId);
        GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, iboId);
        GL11.glEnableClientState(GL11.GL_VERTEX_ARRAY);
        GL11.glEnableClientState(GL11.GL_TEXTURE_COORD_ARRAY);
        GL11.glVertexPointer(3, GL11.GL_FLOAT, VERTEX_STRIDE_BYTES, 0L);
        GL11.glTexCoordPointer(2, GL11.GL_FLOAT, VERTEX_STRIDE_BYTES, 12L);

        try {
            for (int i = 0, n = layers.size(); i < n; i++) {
                CustomSkyLayer layer = layers.get(i);
                if (!layer.matchesDay(rawWorldTime) || !layer.matchesBiomeAndHeight(biome, camY)) {
                    continue;
                }
                float alpha = layer.computeTimeAlpha(timeOfDay) * layer.computeWeatherAlpha(rain, thunder);
                if (alpha <= 0.001f) {
                    continue;
                }
                mc.getTextureManager().bindTexture(layer.source);
                GlStateManager.glBlendEquation(GL14.GL_FUNC_ADD);
                layer.blend.applyGlBlend(alpha);

                GlStateManager.pushMatrix();
                try {
                    if (layer.rotate) {
                        GlStateManager.rotate(celestialAngle * 360.0f * layer.speed, layer.axisX, layer.axisY, layer.axisZ);
                    }
                    GL11.glDrawElements(GL11.GL_TRIANGLES, INDEX_COUNT, GL11.GL_UNSIGNED_INT, 0L);
                } finally {
                    GlStateManager.popMatrix();
                }
            }
        } finally {
            GL11.glDisableClientState(GL11.GL_TEXTURE_COORD_ARRAY);
            GL11.glDisableClientState(GL11.GL_VERTEX_ARRAY);
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GlStateManager.glBlendEquation(prevBlendEq != 0 ? prevBlendEq : GL14.GL_FUNC_ADD);
            GlStateManager.color(1.0f, 1.0f, 1.0f, 1.0f);
            GlStateManager.tryBlendFuncSeparate(prevBlendSrcRgb, prevBlendDstRgb, prevBlendSrcAlpha, prevBlendDstAlpha);
            if (prevBlend) {
                GlStateManager.enableBlend();
            } else {
                GlStateManager.disableBlend();
            }
            if (prevAlpha) {
                GlStateManager.enableAlpha();
            } else {
                GlStateManager.disableAlpha();
            }
            if (prevFog) {
                GlStateManager.enableFog();
            } else {
                GlStateManager.disableFog();
            }
            if (prevTexture2D) {
                GlStateManager.enableTexture2D();
            } else {
                GlStateManager.disableTexture2D();
            }
            GlStateManager.depthMask(prevDepthMask);
        }
    }

    private static boolean resourceExists(IResourceManager rm, ResourceLocation loc) {
        if (loc == null) {
            return false;
        }
        try (IResource res = rm.getResource(loc)) {
            return res != null;
        } catch (IOException | RuntimeException ignored) {
            return false;
        }
    }

    private void ensureGlGeometry() {
        if (glInitialized) {
            return;
        }
        float r = SKY_RADIUS;
        float u0 = 0.0f;
        float u1 = 1.0f / 3.0f;
        float u2 = 2.0f / 3.0f;
        float u3 = 1.0f;
        float v0 = 0.0f;
        float v1 = 0.5f;
        float v2 = 1.0f;

        FloatBuffer vb = MemoryUtil.memAllocFloat(24 * 5);
        IntBuffer ib = MemoryUtil.memAllocInt(INDEX_COUNT);
        try {
            putQuad(vb, -r, -r, -r, -r, -r, r, r, -r, r, r, -r, -r, u0, v0, u1, v1);
            putQuad(vb, -r, r, -r, -r, -r, -r, r, -r, -r, r, r, -r, u1, v0, u2, v1);
            putQuad(vb, r, r, r, r, -r, r, -r, -r, r, -r, r, r, u2, v0, u3, v1);
            putQuad(vb, -r, r, r, -r, r, -r, r, r, -r, r, r, r, u0, v1, u1, v2);
            putQuad(vb, r, r, -r, r, -r, -r, r, -r, r, r, r, r, u1, v1, u2, v2);
            putQuad(vb, -r, r, r, -r, -r, r, -r, -r, -r, -r, r, -r, u2, v1, u3, v2);
            vb.flip();

            for (int f = 0; f < 6; f++) {
                int base = f * 4;
                ib.put(base).put(base + 1).put(base + 2);
                ib.put(base + 2).put(base + 3).put(base);
            }
            ib.flip();

            vboId = GL15.glGenBuffers();
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vboId);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, vb, GL15.GL_STATIC_DRAW);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);

            iboId = GL15.glGenBuffers();
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, iboId);
            GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, ib, GL15.GL_STATIC_DRAW);
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
            glInitialized = true;
        } finally {
            MemoryUtil.memFree(vb);
            MemoryUtil.memFree(ib);
        }
    }

    private static void putQuad(
            FloatBuffer vb,
            float x0, float y0, float z0,
            float x1, float y1, float z1,
            float x2, float y2, float z2,
            float x3, float y3, float z3,
            float uMin, float vMin, float uMax, float vMax
    ) {
        vb.put(x0).put(y0).put(z0).put(uMin).put(vMin);
        vb.put(x1).put(y1).put(z1).put(uMin).put(vMax);
        vb.put(x2).put(y2).put(z2).put(uMax).put(vMax);
        vb.put(x3).put(y3).put(z3).put(uMax).put(vMin);
    }

    public void destroy() {
        if (vboId != 0) {
            GL15.glDeleteBuffers(vboId);
            vboId = 0;
        }
        if (iboId != 0) {
            GL15.glDeleteBuffers(iboId);
            iboId = 0;
        }
        glInitialized = false;
    }
}
