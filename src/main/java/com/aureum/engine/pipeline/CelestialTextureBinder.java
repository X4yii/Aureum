package com.aureum.engine.pipeline;

import com.aureum.engine.EngineConstants;
import com.aureum.engine.backend.GlStateAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL13;

public final class CelestialTextureBinder {
    public static final int SUN_TEX_UNIT = EngineConstants.SUN_TEX_UNIT;
    public static final int MOON_TEX_UNIT = EngineConstants.MOON_TEX_UNIT;
    private static final ResourceLocation SUN_TEXTURES = new ResourceLocation("textures/environment/sun.png");
    private static final ResourceLocation MOON_PHASES_TEXTURES = new ResourceLocation("textures/environment/moon_phases.png");

    private CelestialTextureBinder() {
    }

    public static void bind() {
        Minecraft mc = Minecraft.getMinecraft();
        TextureManager tm = mc != null ? mc.getTextureManager() : null;
        if (tm == null) {
            return;
        }
        try {
            int sunTexId = resolveTextureId(tm, SUN_TEXTURES, SUN_TEX_UNIT);
            int moonTexId = resolveTextureId(tm, MOON_PHASES_TEXTURES, MOON_TEX_UNIT);
            GlStateAccess.syncBindTexture2D(GL13.GL_TEXTURE0 + SUN_TEX_UNIT, sunTexId);
            GlStateAccess.syncBindTexture2D(GL13.GL_TEXTURE0 + MOON_TEX_UNIT, moonTexId);
            GlStateAccess.syncActiveTexture(GL13.GL_TEXTURE0);
        } catch (Throwable t) {
            unbind();
            throw t;
        }
    }

    public static void unbind() {
        GlStateAccess.syncBindTexture2D(GL13.GL_TEXTURE0 + SUN_TEX_UNIT, 0);
        GlStateAccess.syncBindTexture2D(GL13.GL_TEXTURE0 + MOON_TEX_UNIT, 0);
        GlStateAccess.syncActiveTexture(GL13.GL_TEXTURE0);
    }

    private static int resolveTextureId(TextureManager tm, ResourceLocation loc, int unitIndex) {
        ITextureObject tex = tm.getTexture(loc);
        if (tex == null) {
            GlStateAccess.syncActiveTexture(GL13.GL_TEXTURE0 + unitIndex);
            tm.bindTexture(loc);
            tex = tm.getTexture(loc);
        }
        return tex != null ? tex.getGlTextureId() : 0;
    }
}
