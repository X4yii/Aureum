package com.aureum.features.leaves;

import java.util.Arrays;

public final class LeafBackdropProcessor {
    public static final int OPAQUE_ALPHA_THRESHOLD = 128;
    private static final double GAMMA = 2.2;
    private static final double INV_GAMMA = 1.0 / GAMMA;
    private static final double LINEAR_DARKEN = 0.25;
    private static final double[] SRGB_TO_LINEAR = buildSrgbToLinearLut();

    private LeafBackdropProcessor() {
    }

    private static double[] buildSrgbToLinearLut() {
        double[] lut = new double[256];
        for (int i = 0; i < 256; i++) {
            lut[i] = Math.pow(i / 255.0, GAMMA);
        }
        return lut;
    }

    public static int computeFillRgb(int[] pixels) {
        if (pixels == null || pixels.length == 0) {
            return -1;
        }
        double sumR = 0.0;
        double sumG = 0.0;
        double sumB = 0.0;
        int opaqueCount = 0;
        int transparentCount = 0;
        for (int p : pixels) {
            int a = (p >>> 24) & 0xFF;
            if (a >= OPAQUE_ALPHA_THRESHOLD) {
                sumR += SRGB_TO_LINEAR[(p >>> 16) & 0xFF];
                sumG += SRGB_TO_LINEAR[(p >>> 8) & 0xFF];
                sumB += SRGB_TO_LINEAR[p & 0xFF];
                opaqueCount++;
            } else if (a == 0) {
                transparentCount++;
            }
        }
        if (opaqueCount == 0 || transparentCount == 0) {
            return -1;
        }
        double inv = LINEAR_DARKEN / (double) opaqueCount;
        int r = linearToSrgb(sumR * inv);
        int g = linearToSrgb(sumG * inv);
        int b = linearToSrgb(sumB * inv);
        if (r == 0 && g == 0 && b == 0 && (sumR + sumG + sumB) > 0.0) {
            if (sumG >= sumR && sumG >= sumB) {
                g = 1;
            } else if (sumR >= sumB) {
                r = 1;
            } else {
                b = 1;
            }
        }
        return (r << 16) | (g << 8) | b;
    }

    public static int[] fillTransparentPixels(int[] srcPixels, int fillRgb) {
        if (srcPixels == null) {
            return null;
        }
        int[] out = new int[srcPixels.length];
        if (fillRgb < 0) {
            System.arraycopy(srcPixels, 0, out, 0, srcPixels.length);
            return out;
        }
        int cleanRgb = fillRgb & 0x00FFFFFF;
        for (int i = 0; i < srcPixels.length; i++) {
            int p = srcPixels[i];
            if ((p >>> 24) == 0) {
                out[i] = cleanRgb;
            } else {
                out[i] = p;
            }
        }
        return out;
    }

    public static int maxMipLevelsFor(int width, int height) {
        if (width <= 1 || height <= 1) {
            return 0;
        }
        int minDim = Math.min(width, height);
        return 31 - Integer.numberOfLeadingZeros(minDim);
    }

    public static int[][] generateMipmapChain(int[] basePixels, int width, int height, int mipmapLevels) {
        if (basePixels == null || width <= 0 || height <= 0) {
            return new int[0][];
        }
        long expectedLong = (long) width * (long) height;
        if (expectedLong > basePixels.length) {
            return new int[0][];
        }
        int expected = (int) expectedLong;
        int maxSupported = maxMipLevelsFor(width, height);
        int levels = Math.max(0, Math.min(mipmapLevels, maxSupported));
        int[][] chain = new int[levels + 1][];
        chain[0] = Arrays.copyOf(basePixels, expected);

        int curW = width;
        int curH = height;
        for (int level = 1; level <= levels; level++) {
            int[] prev = chain[level - 1];
            int nextW = curW >>> 1;
            int nextH = curH >>> 1;
            int[] next = new int[nextW * nextH];
            for (int y = 0; y < nextH; y++) {
                int sy0 = (y << 1) * curW;
                int sy1 = ((y << 1) + 1) * curW;
                int dy = y * nextW;
                for (int x = 0; x < nextW; x++) {
                    int sx0 = x << 1;
                    int sx1 = sx0 + 1;
                    next[dy + x] = blendQuadPreservingRgb(
                            prev[sy0 + sx0],
                            prev[sy0 + sx1],
                            prev[sy1 + sx0],
                            prev[sy1 + sx1]
                    );
                }
            }
            chain[level] = next;
            curW = nextW;
            curH = nextH;
        }
        return chain;
    }

    private static int blendQuadPreservingRgb(int c00, int c10, int c01, int c11) {
        int a = (((c00 >>> 24) & 0xFF)
                + ((c10 >>> 24) & 0xFF)
                + ((c01 >>> 24) & 0xFF)
                + ((c11 >>> 24) & 0xFF)
                + 2) >>> 2;
        double r = (SRGB_TO_LINEAR[(c00 >>> 16) & 0xFF]
                + SRGB_TO_LINEAR[(c10 >>> 16) & 0xFF]
                + SRGB_TO_LINEAR[(c01 >>> 16) & 0xFF]
                + SRGB_TO_LINEAR[(c11 >>> 16) & 0xFF]) * 0.25;
        double g = (SRGB_TO_LINEAR[(c00 >>> 8) & 0xFF]
                + SRGB_TO_LINEAR[(c10 >>> 8) & 0xFF]
                + SRGB_TO_LINEAR[(c01 >>> 8) & 0xFF]
                + SRGB_TO_LINEAR[(c11 >>> 8) & 0xFF]) * 0.25;
        double b = (SRGB_TO_LINEAR[c00 & 0xFF]
                + SRGB_TO_LINEAR[c10 & 0xFF]
                + SRGB_TO_LINEAR[c01 & 0xFF]
                + SRGB_TO_LINEAR[c11 & 0xFF]) * 0.25;
        return (a << 24) | (linearToSrgb(r) << 16) | (linearToSrgb(g) << 8) | linearToSrgb(b);
    }

    private static int linearToSrgb(double linear) {
        if (!Double.isFinite(linear) || linear <= 0.0) {
            return 0;
        }
        if (linear >= 1.0) {
            return 255;
        }
        int val = (int) Math.round(Math.pow(linear, INV_GAMMA) * 255.0);
        return Math.max(0, Math.min(255, val));
    }
}
