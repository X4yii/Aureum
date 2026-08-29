package com.aureum.mixin.gui;

import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(FontRenderer.class)
public interface FontRendererAccessor {
    @Accessor("charWidth")
    int[] aureum$getCharWidth();

    @Accessor("glyphWidth")
    byte[] aureum$getGlyphWidth();

    @Accessor("locationFontTexture")
    ResourceLocation aureum$getLocationFontTexture();

    @Accessor("renderEngine")
    TextureManager aureum$getRenderEngine();

    @Accessor("posX")
    float aureum$getPosX();

    @Accessor("posY")
    float aureum$getPosY();

    @Accessor("red")
    float aureum$getRed();

    @Accessor("green")
    float aureum$getGreen();

    @Accessor("blue")
    float aureum$getBlue();

    @Accessor("alpha")
    float aureum$getAlpha();

    @Accessor("strikethroughStyle")
    boolean aureum$isStrikethroughStyle();

    @Accessor("underlineStyle")
    boolean aureum$isUnderlineStyle();

    @Invoker("getUnicodePageLocation")
    ResourceLocation aureum$invokeGetUnicodePageLocation(int page);
}
