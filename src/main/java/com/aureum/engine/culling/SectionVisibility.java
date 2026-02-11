package com.aureum.engine.culling;

public final class SectionVisibility {
    public static final int NORTH = 0;
    public static final int SOUTH = 1;
    public static final int WEST = 2;
    public static final int EAST = 3;
    public static final int DOWN = 4;
    public static final int UP = 5;

    public static final long ALL_VISIBLE = (1L << 36) - 1L;
    public static final long NONE_VISIBLE = 0L;

    private static final int[] OPPOSITE = {SOUTH, NORTH, EAST, WEST, UP, DOWN};

    private SectionVisibility() {
    }

    public static int opposite(int face) {
        return OPPOSITE[face];
    }

    public static boolean isVisible(long mask, int inFace, int outFace) {
        return ((mask >>> (inFace * 6 + outFace)) & 1L) != 0L;
    }

    public static long compute(boolean[] opaque4096, int[] scratchQueue, boolean[] scratchVisited) {
        int opaqueCount = 0;
        for (int i = 0; i < 4096; i++) {
            if (opaque4096[i]) {
                opaqueCount++;
            }
            scratchVisited[i] = false;
        }
        if (opaqueCount == 4096) {
            return NONE_VISIBLE;
        }
        if (opaqueCount < 256) {
            return ALL_VISIBLE;
        }

        long visibility = 0L;
        for (int i = 0; i < 4096; i++) {
            if (opaque4096[i] || scratchVisited[i]) {
                continue;
            }
            int x0 = i & 15;
            int z0 = (i >>> 4) & 15;
            int y0 = (i >>> 8) & 15;
            if (x0 != 0 && x0 != 15 && y0 != 0 && y0 != 15 && z0 != 0 && z0 != 15) {
                continue;
            }

            int head = 0;
            int tail = 0;
            scratchQueue[tail++] = i;
            scratchVisited[i] = true;
            int touchedFaces = 0;

            while (head < tail) {
                int idx = scratchQueue[head++];
                int x = idx & 15;
                int z = (idx >>> 4) & 15;
                int y = (idx >>> 8) & 15;

                if (z == 0) touchedFaces |= (1 << NORTH);
                if (z == 15) touchedFaces |= (1 << SOUTH);
                if (x == 0) touchedFaces |= (1 << WEST);
                if (x == 15) touchedFaces |= (1 << EAST);
                if (y == 0) touchedFaces |= (1 << DOWN);
                if (y == 15) touchedFaces |= (1 << UP);

                if (x > 0) {
                    int n = idx - 1;
                    if (!opaque4096[n] && !scratchVisited[n]) {
                        scratchVisited[n] = true;
                        scratchQueue[tail++] = n;
                    }
                }
                if (x < 15) {
                    int n = idx + 1;
                    if (!opaque4096[n] && !scratchVisited[n]) {
                        scratchVisited[n] = true;
                        scratchQueue[tail++] = n;
                    }
                }
                if (z > 0) {
                    int n = idx - 16;
                    if (!opaque4096[n] && !scratchVisited[n]) {
                        scratchVisited[n] = true;
                        scratchQueue[tail++] = n;
                    }
                }
                if (z < 15) {
                    int n = idx + 16;
                    if (!opaque4096[n] && !scratchVisited[n]) {
                        scratchVisited[n] = true;
                        scratchQueue[tail++] = n;
                    }
                }
                if (y > 0) {
                    int n = idx - 256;
                    if (!opaque4096[n] && !scratchVisited[n]) {
                        scratchVisited[n] = true;
                        scratchQueue[tail++] = n;
                    }
                }
                if (y < 15) {
                    int n = idx + 256;
                    if (!opaque4096[n] && !scratchVisited[n]) {
                        scratchVisited[n] = true;
                        scratchQueue[tail++] = n;
                    }
                }
            }

            if (Integer.bitCount(touchedFaces) >= 2) {
                for (int f1 = 0; f1 < 6; f1++) {
                    if ((touchedFaces & (1 << f1)) == 0) continue;
                    for (int f2 = 0; f2 < 6; f2++) {
                        if ((touchedFaces & (1 << f2)) != 0) {
                            visibility |= (1L << (f1 * 6 + f2));
                        }
                    }
                }
            } else if (touchedFaces != 0) {
                int f = Integer.numberOfTrailingZeros(touchedFaces);
                visibility |= (1L << (f * 6 + f));
            }
        }
        return visibility;
    }
}
