package com.aureum.mixin.gui;

import com.aureum.engine.pipeline.immediate.FontBatcher;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(FontRenderer.class)
public abstract class MixinFontRenderer {
    @Unique
    private float aureum$curR = 1.0f;
    @Unique
    private float aureum$curG = 1.0f;
    @Unique
    private float aureum$curB = 1.0f;
    @Unique
    private float aureum$curA = 1.0f;

    @Inject(method = "setColor", at = @At("HEAD"), remap = false, require = 0)
    private void aureum$trackActiveColor(float r, float g, float b, float a, CallbackInfo ci) {
        this.aureum$curR = r;
        this.aureum$curG = g;
        this.aureum$curB = b;
        this.aureum$curA = a;
    }

    @WrapMethod(method = "renderStringAtPos", require = 0)
    private void aureum$wrapFontBatch(String text, boolean shadow, Operation<Void> original) {
        FontRendererAccessor acc = (FontRendererAccessor) this;
        this.aureum$curR = acc.aureum$getRed();
        this.aureum$curG = acc.aureum$getBlue();
        this.aureum$curB = acc.aureum$getGreen();
        this.aureum$curA = acc.aureum$getAlpha();
        FontBatcher batcher = FontBatcher.getInstance();
        boolean started = batcher.canBatch((FontRenderer) (Object) this);
        if (started) {
            batcher.beginSession();
        }
        try {
            original.call(text, shadow);
        } finally {
            if (started) {
                batcher.endSession();
                GlStateManager.color(aureum$curR, aureum$curG, aureum$curB, aureum$curA);
            }
        }
    }

    @Inject(method = "doDraw", at = @At("HEAD"), remap = false, require = 0)
    private void aureum$flushBeforeLineDecoration(float f, CallbackInfo ci) {
        FontBatcher batcher = FontBatcher.getInstance();
        if (batcher.isSessionActive()) {
            FontRendererAccessor acc = (FontRendererAccessor) this;
            if (acc.aureum$isStrikethroughStyle() || acc.aureum$isUnderlineStyle()) {
                batcher.flush();
                GlStateManager.color(aureum$curR, aureum$curG, aureum$curB, aureum$curA);
            }
        }
    }

    @Inject(method = "renderDefaultChar", at = @At("HEAD"), cancellable = true, require = 0)
    private void aureum$batchDefaultChar(int ch, boolean italic, CallbackInfoReturnable<Float> cir) {
        FontBatcher batcher = FontBatcher.getInstance();
        if (!batcher.isSessionActive()) {
            return;
        }
        FontRendererAccessor acc = (FontRendererAccessor) this;
        if (acc.aureum$isStrikethroughStyle() || acc.aureum$isUnderlineStyle()) {
            batcher.flush();
            GlStateManager.color(aureum$curR, aureum$curG, aureum$curB, aureum$curA);
            return;
        }
        int[] charWidth = acc.aureum$getCharWidth();
        if (ch < 0 || ch >= charWidth.length) {
            return;
        }
        int texId = FontBatcher.resolveTextureId(acc.aureum$getRenderEngine(), acc.aureum$getLocationFontTexture());
        if (texId <= 0) {
            batcher.flush();
            GlStateManager.color(aureum$curR, aureum$curG, aureum$curB, aureum$curA);
            return;
        }
        int col = (ch % 16) * 8;
        int row = (ch / 16) * 8;
        float shear = italic ? 1.0f : 0.0f;
        int w = charWidth[ch];
        float f = (float) w - 0.01f;
        float px = acc.aureum$getPosX();
        float py = acc.aureum$getPosY();

        boolean ok = batcher.emitGlyphQuad(
                texId,
                px, py,
                px + f - 1.0f, py + 7.99f,
                col / 128.0f, row / 128.0f,
                (col + f - 1.0f) / 128.0f, (row + 7.99f) / 128.0f,
                shear,
                aureum$curR, aureum$curG, aureum$curB, aureum$curA
        );
        if (ok) {
            cir.setReturnValue((float) w);
        } else {
            batcher.flush();
            GlStateManager.color(aureum$curR, aureum$curG, aureum$curB, aureum$curA);
        }
    }

    @Inject(method = "renderUnicodeChar", at = @At("HEAD"), cancellable = true, require = 0)
    private void aureum$batchUnicodeChar(char ch, boolean italic, CallbackInfoReturnable<Float> cir) {
        FontBatcher batcher = FontBatcher.getInstance();
        if (!batcher.isSessionActive()) {
            return;
        }
        FontRendererAccessor acc = (FontRendererAccessor) this;
        if (acc.aureum$isStrikethroughStyle() || acc.aureum$isUnderlineStyle()) {
            batcher.flush();
            GlStateManager.color(aureum$curR, aureum$curG, aureum$curB, aureum$curA);
            return;
        }
        byte[] glyphWidth = acc.aureum$getGlyphWidth();
        int widthByte = glyphWidth[ch] & 0xFF;
        if (widthByte == 0) {
            cir.setReturnValue(0.0f);
            return;
        }
        int page = ch >>> 8;
        ResourceLocation pageLoc = acc.aureum$invokeGetUnicodePageLocation(page);
        int texId = FontBatcher.resolveTextureId(acc.aureum$getRenderEngine(), pageLoc);
        if (texId <= 0) {
            batcher.flush();
            GlStateManager.color(aureum$curR, aureum$curG, aureum$curB, aureum$curA);
            return;
        }
        int startCol = widthByte >>> 4;
        int endCol = widthByte & 15;
        float fStart = (float) startCol;
        float fEnd = (float) (endCol + 1);
        float uPx = (float) ((ch % 16) * 16) + fStart;
        float vPx = (float) (((ch & 0xFF) / 16) * 16);
        float glyphW = fEnd - fStart - 0.02f;
        float shear = italic ? 1.0f : 0.0f;
        float px = acc.aureum$getPosX();
        float py = acc.aureum$getPosY();

        boolean ok = batcher.emitGlyphQuad(
                texId,
                px, py,
                px + glyphW * 0.5f, py + 7.99f,
                uPx / 256.0f, vPx / 256.0f,
                (uPx + glyphW) / 256.0f, (vPx + 15.98f) / 256.0f,
                shear,
                aureum$curR, aureum$curG, aureum$curB, aureum$curA
        );
        if (ok) {
            cir.setReturnValue((fEnd - fStart) * 0.5f + 1.0f);
        } else {
            batcher.flush();
            GlStateManager.color(aureum$curR, aureum$curG, aureum$curB, aureum$curA);
        }
    }
}
