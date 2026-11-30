package com.aureum.engine.pipeline;

import com.aureum.AureumMod;
import com.aureum.engine.AureumWorldRenderer;
import com.aureum.engine.culling.FrustumCuller;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.Entity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.biome.Biome;
import org.lwjgl.opengl.GL11;

import java.util.Random;

public final class FastWeatherRenderer {
    private static final ResourceLocation RAIN_TEXTURES = new ResourceLocation("textures/environment/rain.png");
    private static final ResourceLocation SNOW_TEXTURES = new ResourceLocation("textures/environment/snow.png");
    private static final int MAX_RANGE = 10;
    private static final int MAX_GRID_SIDE = MAX_RANGE * 2 + 1;
    private static final int MAX_COLUMNS = MAX_GRID_SIDE * MAX_GRID_SIDE;
    private static final int CACHE_REFRESH_TICKS = 10;
    private static final int RAIN_LUT_SIDE = 32;
    private static final int RAIN_LUT_SIZE = RAIN_LUT_SIDE * RAIN_LUT_SIDE;

    private static final FastWeatherRenderer INSTANCE = new FastWeatherRenderer();

    private final float[] rainXCoords = new float[RAIN_LUT_SIZE];
    private final float[] rainYCoords = new float[RAIN_LUT_SIZE];
    private final byte[] colType = new byte[MAX_COLUMNS];
    private final int[] colHeight = new int[MAX_COLUMNS];
    private final int[] colLight = new int[MAX_COLUMNS];
    private final int[] rainQueue = new int[MAX_COLUMNS];
    private final int[] snowQueue = new int[MAX_COLUMNS];
    private final Random weatherRng = new Random();
    private final BlockPos.MutableBlockPos scratchPos = new BlockPos.MutableBlockPos();

    private int cachedPlayerX = Integer.MIN_VALUE;
    private int cachedPlayerY = Integer.MIN_VALUE;
    private int cachedPlayerZ = Integer.MIN_VALUE;
    private int cachedRange = -1;
    private long cachedTick = Long.MIN_VALUE;

    private FastWeatherRenderer() {
        for (int i = 0; i < 32; i++) {
            for (int j = 0; j < 32; j++) {
                float f = (float) (j - 16);
                float f1 = (float) (i - 16);
                float f2 = MathHelper.sqrt(f * f + f1 * f1);
                if (f2 > 1e-4f) {
                    rainXCoords[i << 5 | j] = -f1 / f2;
                    rainYCoords[i << 5 | j] = f / f2;
                } else {
                    rainXCoords[i << 5 | j] = 0.0f;
                    rainYCoords[i << 5 | j] = 0.0f;
                }
            }
        }
    }

    public static FastWeatherRenderer getInstance() {
        return INSTANCE;
    }

    public void invalidate() {
        cachedPlayerX = Integer.MIN_VALUE;
        cachedPlayerY = Integer.MIN_VALUE;
        cachedPlayerZ = Integer.MIN_VALUE;
        cachedRange = -1;
        cachedTick = Long.MIN_VALUE;
    }

    public static boolean shouldRefreshCache(
            int playerX, int playerZ, int range, long worldTick,
            int cachedX, int cachedZ, int cachedRange, long cachedTick
    ) {
        return playerX != cachedX
                || playerZ != cachedZ
                || range != cachedRange
                || Math.abs(worldTick - cachedTick) >= CACHE_REFRESH_TICKS;
    }

    public static boolean isColumnVisible(
            FrustumCuller frustum,
            int worldX, int minY, int maxY, int worldZ,
            double camX, double camY, double camZ
    ) {
        if (frustum == null) {
            return true;
        }
        float rx = (float) (worldX - camX);
        float ry0 = (float) (minY - camY);
        float ry1 = (float) (maxY - camY);
        float rz = (float) (worldZ - camZ);
        return frustum.isBoxVisible(rx, ry0, rz, rx + 1.0f, ry1, rz + 1.0f);
    }

    public boolean render(float partialTicks) {
        Minecraft mc = Minecraft.getMinecraft();
        AureumWorldRenderer aureum = AureumWorldRenderer.getInstance();
        if (!AureumMod.getConfig().enableFastWeather || !aureum.isActive() || mc.world == null) {
            return false;
        }
        WorldClient world = mc.world;
        if (world.provider.getWeatherRenderer() != null) {
            return false;
        }

        float rainStrength = world.getRainStrength(partialTicks);
        if (rainStrength <= 0.0f) {
            return true;
        }

        Entity view = mc.getRenderViewEntity();
        if (view == null) {
            return false;
        }

        mc.entityRenderer.enableLightmap();
        Tessellator tessellator = Tessellator.getInstance();
        BufferBuilder buffer = tessellator.getBuffer();
        try {
            double camX = view.lastTickPosX + (view.posX - view.lastTickPosX) * partialTicks;
            double camY = view.lastTickPosY + (view.posY - view.lastTickPosY) * partialTicks;
            double camZ = view.lastTickPosZ + (view.posZ - view.lastTickPosZ) * partialTicks;
            int playerX = MathHelper.floor(view.posX);
            int playerY = MathHelper.floor(view.posY);
            int playerZ = MathHelper.floor(view.posZ);
            int range = mc.gameSettings.fancyGraphics ? 7 : 5;
            long worldTick = world.getTotalWorldTime();
            int animTicks = (int) Math.floorMod(worldTick, 16384L);

            if (playerY != cachedPlayerY
                    || shouldRefreshCache(playerX, playerZ, range, worldTick, cachedPlayerX, cachedPlayerZ, cachedRange, cachedTick)) {
                refreshColumnCache(world, playerX, playerY, playerZ, range);
                cachedPlayerX = playerX;
                cachedPlayerY = playerY;
                cachedPlayerZ = playerZ;
                cachedRange = range;
                cachedTick = worldTick;
            }

            FrustumCuller frustum = aureum.getFrustumCuller();
            int side = range * 2 + 1;
            int minYBound = Math.max(0, playerY - range);
            int maxYBound = Math.min(world.getHeight() - 1, playerY + range);

            int rainCount = 0;
            int snowCount = 0;
            for (int dz = -range; dz <= range; dz++) {
                int wz = playerZ + dz;
                int row = (dz + range) * side;
                for (int dx = -range; dx <= range; dx++) {
                    int idx = row + (dx + range);
                    byte type = colType[idx];
                    if (type == 0) {
                        continue;
                    }
                    int precipY = colHeight[idx];
                    int y0 = Math.max(minYBound, precipY);
                    if (y0 >= maxYBound) {
                        continue;
                    }
                    int wx = playerX + dx;
                    if (!isColumnVisible(frustum, wx, y0, maxYBound, wz, camX, camY, camZ)) {
                        continue;
                    }
                    if (type == 1) {
                        rainQueue[rainCount++] = idx;
                    } else {
                        snowQueue[snowCount++] = idx;
                    }
                }
            }

            if (rainCount == 0 && snowCount == 0) {
                return true;
            }

            GlStateManager.disableCull();
            GlStateManager.glNormal3f(0.0f, 1.0f, 0.0f);
            GlStateManager.enableBlend();
            GlStateManager.tryBlendFuncSeparate(
                    GlStateManager.SourceFactor.SRC_ALPHA,
                    GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                    GlStateManager.SourceFactor.ONE,
                    GlStateManager.DestFactor.ZERO
            );
            GlStateManager.enableAlpha();
            GlStateManager.alphaFunc(516, 0.1f);
            GlStateManager.depthMask(false);
            buffer.setTranslation(-camX, -camY, -camZ);

            if (rainCount > 0) {
                mc.getTextureManager().bindTexture(RAIN_TEXTURES);
                emitPrecipitationPass(buffer, tessellator, rainQueue, rainCount, side, range,
                        playerX, playerZ, minYBound, maxYBound, view, animTicks, partialTicks, rainStrength, false);
            }
            if (snowCount > 0) {
                mc.getTextureManager().bindTexture(SNOW_TEXTURES);
                emitPrecipitationPass(buffer, tessellator, snowQueue, snowCount, side, range,
                        playerX, playerZ, minYBound, maxYBound, view, animTicks, partialTicks, rainStrength, true);
            }
            return true;
        } finally {
            buffer.setTranslation(0.0, 0.0, 0.0);
            GlStateManager.depthMask(true);
            GlStateManager.enableCull();
            GlStateManager.disableBlend();
            GlStateManager.enableAlpha();
            GlStateManager.alphaFunc(516, 0.1f);
            mc.entityRenderer.disableLightmap();
        }
    }

    private void emitPrecipitationPass(
            BufferBuilder buffer,
            Tessellator tessellator,
            int[] queue,
            int count,
            int side,
            int range,
            int playerX,
            int playerZ,
            int minYBound,
            int maxYBound,
            Entity view,
            int animTicks,
            float partialTicks,
            float rainStrength,
            boolean snow
    ) {
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP);
        boolean drawn = false;
        try {
            double snowYShift = snow ? -((double) (animTicks & 511) + partialTicks) / 512.0 : 0.0;
            for (int i = 0; i < count; i++) {
                int idx = queue[i];
                int dz = (idx / side) - range;
                int dx = (idx % side) - range;
                int wx = playerX + dx;
                int wz = playerZ + dz;
                int precipY = colHeight[idx];
                int y0 = Math.max(minYBound, precipY);
                int y1 = maxYBound;

                int coordIdx = (wz - playerZ + 16) * 32 + (wx - playerX + 16);
                float rx = rainXCoords[coordIdx] * 0.5f;
                float rz = rainYCoords[coordIdx] * 0.5f;

                weatherRng.setSeed((long) wx * wx * 3121L + wx * 45238971L ^ (long) wz * wz * 418711L + wz * 13761L);
                double uShift;
                double vShift;
                float alpha;
                int light = colLight[idx];
                int sky;
                int block;

                double distX = (double) wx + 0.5 - view.posX;
                double distZ = (double) wz + 0.5 - view.posZ;
                float distFactor = MathHelper.sqrt(distX * distX + distZ * distZ) / (float) range;

                if (snow) {
                    uShift = (weatherRng.nextDouble() + (animTicks + partialTicks) * 0.01 * (float) weatherRng.nextGaussian()) % 1.0;
                    vShift = snowYShift + ((weatherRng.nextDouble() + (animTicks + partialTicks) * (float) weatherRng.nextGaussian() * 0.001) % 1.0);
                    alpha = ((1.0f - distFactor * distFactor) * 0.3f + 0.5f) * rainStrength;
                    sky = ((light >> 16) & 65535) * 3 / 4 + 60;
                    block = (light & 65535) * 3 / 4 + 60;
                } else {
                    uShift = 0.0;
                    vShift = -((double) (animTicks + wx * wx * 3121 + wx * 45238971 + wz * wz * 418711 + wz * 13761 & 31) + partialTicks)
                            / 32.0 * (3.0 + weatherRng.nextDouble());
                    alpha = ((1.0f - distFactor * distFactor) * 0.5f + 0.5f) * rainStrength;
                    sky = (light >> 16) & 65535;
                    block = light & 65535;
                }

                buffer.pos(wx - rx + 0.5, y1, wz - rz + 0.5).tex(uShift, y0 * 0.25 + vShift).color(1f, 1f, 1f, alpha).lightmap(sky, block).endVertex();
                buffer.pos(wx + rx + 0.5, y1, wz + rz + 0.5).tex(1.0 + uShift, y0 * 0.25 + vShift).color(1f, 1f, 1f, alpha).lightmap(sky, block).endVertex();
                buffer.pos(wx + rx + 0.5, y0, wz + rz + 0.5).tex(1.0 + uShift, y1 * 0.25 + vShift).color(1f, 1f, 1f, alpha).lightmap(sky, block).endVertex();
                buffer.pos(wx - rx + 0.5, y0, wz - rz + 0.5).tex(uShift, y1 * 0.25 + vShift).color(1f, 1f, 1f, alpha).lightmap(sky, block).endVertex();
            }
            tessellator.draw();
            drawn = true;
        } finally {
            if (!drawn) {
                try {
                    buffer.finishDrawing();
                } catch (IllegalStateException ignored) {
                }
            }
        }
    }

    private void refreshColumnCache(WorldClient world, int playerX, int playerY, int playerZ, int range) {
        int side = range * 2 + 1;
        for (int dz = -range; dz <= range; dz++) {
            int wz = playerZ + dz;
            int row = (dz + range) * side;
            for (int dx = -range; dx <= range; dx++) {
                int wx = playerX + dx;
                int idx = row + (dx + range);
                scratchPos.setPos(wx, playerY, wz);
                Biome biome = world.getBiome(scratchPos);
                boolean canRain = biome.canRain();
                boolean canSnow = biome.getEnableSnow();
                if (!canRain && !canSnow) {
                    colType[idx] = 0;
                    continue;
                }
                int precipY = world.getPrecipitationHeight(scratchPos).getY();
                colHeight[idx] = precipY;
                scratchPos.setY(precipY);
                float baseTemp = biome.getTemperature(scratchPos);
                var biomeProvider = world.getBiomeProvider();
                float temp = biomeProvider != null
                        ? biomeProvider.getTemperatureAtHeight(baseTemp, precipY)
                        : baseTemp;
                colType[idx] = (byte) (temp >= 0.15f && canRain ? 1 : 2);
                int sampleY = Math.max(precipY, playerY);
                scratchPos.setY(sampleY);
                colLight[idx] = world.getCombinedLight(scratchPos, 0);
            }
        }
    }
}
