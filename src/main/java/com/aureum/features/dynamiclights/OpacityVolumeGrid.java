package com.aureum.features.dynamiclights;

import com.aureum.debug.ChunkLoadMetrics;
import com.aureum.engine.backend.GLStateTracker;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.Chunk;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

public final class OpacityVolumeGrid {
    public static final int SIZE_X = 48;
    public static final int SIZE_Y = 32;
    public static final int SIZE_Z = 48;
    public static final int HALF_X = SIZE_X / 2;
    public static final int HALF_Y = SIZE_Y / 2;
    public static final int HALF_Z = SIZE_Z / 2;
    public static final int VOXEL_COUNT = SIZE_X * SIZE_Y * SIZE_Z;
    public static final int SOLID_OPACITY = 15;

    public static final int SHIFT_HYSTERESIS_BLOCKS = 2;

    private final byte[] opacity = new byte[VOXEL_COUNT];
    private final byte[] shiftScratch = new byte[VOXEL_COUNT];
    private final BlockPos.MutableBlockPos scratchPos = new BlockPos.MutableBlockPos();

    private ByteBuffer uploadBuffer;
    private int textureId = 0;
    private int originX = Integer.MIN_VALUE;
    private int originY = Integer.MIN_VALUE;
    private int originZ = Integer.MIN_VALUE;
    private boolean valid = false;
    private boolean gpuDirty = true;

    private boolean hasPendingDirtyBox = false;
    private int dirtyWorldMinX, dirtyWorldMinY, dirtyWorldMinZ;
    private int dirtyWorldMaxX, dirtyWorldMaxY, dirtyWorldMaxZ;

    public void initializeGl() {
        if (textureId != 0) {
            return;
        }
        uploadBuffer = MemoryUtil.memAlloc(VOXEL_COUNT);
        textureId = GL11.glGenTextures();
        GlStateManager.setActiveTexture(GL13.GL_TEXTURE0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL11.glBindTexture(GL12.GL_TEXTURE_3D, textureId);
        GL42.glTexStorage3D(GL12.GL_TEXTURE_3D, 1, GL30.GL_R8UI, SIZE_X, SIZE_Y, SIZE_Z);
        GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL12.GL_TEXTURE_WRAP_R, GL12.GL_CLAMP_TO_EDGE);
        GL11.glBindTexture(GL12.GL_TEXTURE_3D, 0);
        valid = false;
        gpuDirty = true;
        hasPendingDirtyBox = false;
    }

    public boolean updateForCamera(WorldClient world, int camBlockX, int camBlockY, int camBlockZ) {
        if (world == null) {
            return false;
        }
        int targetOx = camBlockX - HALF_X;
        int targetOy = camBlockY - HALF_Y;
        int targetOz = camBlockZ - HALF_Z;

        boolean rebuiltAll = false;
        if (!valid) {
            originX = targetOx;
            originY = targetOy;
            originZ = targetOz;
            rebuildBox(world, 0, 0, 0, SIZE_X, SIZE_Y, SIZE_Z);
            valid = true;
            gpuDirty = true;
            hasPendingDirtyBox = false;
            rebuiltAll = true;
        } else {
            int dx = targetOx - originX;
            int dy = targetOy - originY;
            int dz = targetOz - originZ;
            if (Math.abs(dx) >= SHIFT_HYSTERESIS_BLOCKS
                    || Math.abs(dy) >= SHIFT_HYSTERESIS_BLOCKS
                    || Math.abs(dz) >= SHIFT_HYSTERESIS_BLOCKS) {
                if (Math.abs(dx) >= SIZE_X || Math.abs(dy) >= SIZE_Y || Math.abs(dz) >= SIZE_Z) {
                    originX = targetOx;
                    originY = targetOy;
                    originZ = targetOz;
                    rebuildBox(world, 0, 0, 0, SIZE_X, SIZE_Y, SIZE_Z);
                    hasPendingDirtyBox = false;
                    rebuiltAll = true;
                } else {
                    shiftOverlap(dx, dy, dz);
                    originX = targetOx;
                    originY = targetOy;
                    originZ = targetOz;
                    fillShiftedEdges(world, dx, dy, dz);
                }
                gpuDirty = true;
            }
        }

        if (!rebuiltAll && hasPendingDirtyBox) {
            flushPendingDirtyBox(world);
        }

        if (gpuDirty && textureId != 0 && uploadBuffer != null) {
            uploadBuffer.clear();
            uploadBuffer.put(opacity, 0, VOXEL_COUNT);
            uploadBuffer.flip();
            try (var ignored = GLStateTracker.pushPixelUnpackState()) {
                GlStateManager.setActiveTexture(GL13.GL_TEXTURE0);
                GL13.glActiveTexture(GL13.GL_TEXTURE0);
                GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
                GL11.glBindTexture(GL12.GL_TEXTURE_3D, textureId);
                GL12.glTexSubImage3D(
                        GL12.GL_TEXTURE_3D, 0, 0, 0, 0,
                        SIZE_X, SIZE_Y, SIZE_Z,
                        GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_BYTE, uploadBuffer
                );
                GL11.glBindTexture(GL12.GL_TEXTURE_3D, 0);
            }
            gpuDirty = false;
            return true;
        }
        return false;
    }

    public boolean flushPendingDirtyBox(WorldClient world) {
        if (!hasPendingDirtyBox || !valid || world == null) {
            hasPendingDirtyBox = false;
            return false;
        }
        hasPendingDirtyBox = false;
        int lx0 = Math.max(0, dirtyWorldMinX - originX);
        int ly0 = Math.max(0, dirtyWorldMinY - originY);
        int lz0 = Math.max(0, dirtyWorldMinZ - originZ);
        int lx1 = Math.min(SIZE_X, dirtyWorldMaxX - originX + 1);
        int ly1 = Math.min(SIZE_Y, dirtyWorldMaxY - originY + 1);
        int lz1 = Math.min(SIZE_Z, dirtyWorldMaxZ - originZ + 1);
        if (lx0 < lx1 && ly0 < ly1 && lz0 < lz1) {
            rebuildBox(world, lx0, ly0, lz0, lx1, ly1, lz1);
            gpuDirty = true;
            ChunkLoadMetrics.getInstance().recordOpacityRebuild();
            return true;
        }
        return false;
    }

    public boolean hasPendingDirtyBox() {
        return hasPendingDirtyBox;
    }

    public void markChunkLoaded(WorldClient world, int chunkX, int chunkZ) {
        int minX = chunkX << 4;
        int minZ = chunkZ << 4;
        markBlockRangeDirty(world, minX, 0, minZ, minX + 15, 255, minZ + 15);
    }

    public void markBlockRangeDirty(WorldClient world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        if (!valid || minX > maxX || minY > maxY || minZ > maxZ) {
            return;
        }
        long volMaxX = (long) originX + SIZE_X - 1L;
        long volMaxY = (long) originY + SIZE_Y - 1L;
        long volMaxZ = (long) originZ + SIZE_Z - 1L;
        if (maxX < originX || minX > volMaxX || maxY < originY || minY > volMaxY || maxZ < originZ || minZ > volMaxZ) {
            return;
        }
        int clampedMinX = Math.max(originX, minX);
        int clampedMinY = Math.max(originY, minY);
        int clampedMinZ = Math.max(originZ, minZ);
        int clampedMaxX = (int) Math.min(volMaxX, maxX);
        int clampedMaxY = (int) Math.min(volMaxY, maxY);
        int clampedMaxZ = (int) Math.min(volMaxZ, maxZ);
        if (!hasPendingDirtyBox) {
            dirtyWorldMinX = clampedMinX;
            dirtyWorldMinY = clampedMinY;
            dirtyWorldMinZ = clampedMinZ;
            dirtyWorldMaxX = clampedMaxX;
            dirtyWorldMaxY = clampedMaxY;
            dirtyWorldMaxZ = clampedMaxZ;
            hasPendingDirtyBox = true;
        } else {
            if (clampedMinX < dirtyWorldMinX) dirtyWorldMinX = clampedMinX;
            if (clampedMinY < dirtyWorldMinY) dirtyWorldMinY = clampedMinY;
            if (clampedMinZ < dirtyWorldMinZ) dirtyWorldMinZ = clampedMinZ;
            if (clampedMaxX > dirtyWorldMaxX) dirtyWorldMaxX = clampedMaxX;
            if (clampedMaxY > dirtyWorldMaxY) dirtyWorldMaxY = clampedMaxY;
            if (clampedMaxZ > dirtyWorldMaxZ) dirtyWorldMaxZ = clampedMaxZ;
        }
    }

    public void setVoxelOpacityLocal(int lx, int ly, int lz, int op) {
        if (lx >= 0 && lx < SIZE_X && ly >= 0 && ly < SIZE_Y && lz >= 0 && lz < SIZE_Z) {
            opacity[index(lx, ly, lz)] = (byte) Math.max(0, Math.min(SOLID_OPACITY, op));
        }
    }

    public int getVoxelOpacityWorld(int wx, int wy, int wz) {
        if (!valid) {
            return 0;
        }
        long lx = (long) wx - (long) originX;
        long ly = (long) wy - (long) originY;
        long lz = (long) wz - (long) originZ;
        if (lx < 0L || lx >= SIZE_X || ly < 0L || ly >= SIZE_Y || lz < 0L || lz >= SIZE_Z) {
            return 0;
        }
        return opacity[index((int) lx, (int) ly, (int) lz)] & 0xFF;
    }

    public void setValidBoundsForTest(int ox, int oy, int oz) {
        this.originX = ox;
        this.originY = oy;
        this.originZ = oz;
        this.valid = true;
        this.hasPendingDirtyBox = false;
    }

    public int computeRayOpacityAttenuation(double x0, double y0, double z0, double x1, double y1, double z1) {
        if (!valid) {
            return 0;
        }
        int cx = (int) Math.floor(x0);
        int cy = (int) Math.floor(y0);
        int cz = (int) Math.floor(z0);
        int ex = (int) Math.floor(x1);
        int ey = (int) Math.floor(y1);
        int ez = (int) Math.floor(z1);
        if (cx == ex && cy == ey && cz == ez) {
            return 0;
        }

        double dx = x1 - x0;
        double dy = y1 - y0;
        double dz = z1 - z0;

        int stepX = dx > 0.0 ? 1 : (dx < 0.0 ? -1 : 0);
        int stepY = dy > 0.0 ? 1 : (dy < 0.0 ? -1 : 0);
        int stepZ = dz > 0.0 ? 1 : (dz < 0.0 ? -1 : 0);

        double tDeltaX = stepX != 0 ? Math.abs(1.0 / dx) : Double.POSITIVE_INFINITY;
        double tDeltaY = stepY != 0 ? Math.abs(1.0 / dy) : Double.POSITIVE_INFINITY;
        double tDeltaZ = stepZ != 0 ? Math.abs(1.0 / dz) : Double.POSITIVE_INFINITY;

        double tMaxX = stepX > 0 ? ((cx + 1.0 - x0) / dx) : (stepX < 0 ? ((x0 - cx) / -dx) : Double.POSITIVE_INFINITY);
        double tMaxY = stepY > 0 ? ((cy + 1.0 - y0) / dy) : (stepY < 0 ? ((y0 - cy) / -dy) : Double.POSITIVE_INFINITY);
        double tMaxZ = stepZ > 0 ? ((cz + 1.0 - z0) / dz) : (stepZ < 0 ? ((z0 - cz) / -dz) : Double.POSITIVE_INFINITY);

        int accumulated = 0;
        final double eps = 1e-6;
        for (int iter = 0; iter < 64; iter++) {
            double minT = Math.min(tMaxX, Math.min(tMaxY, tMaxZ));
            if (minT >= 1.0) {
                break;
            }
            boolean advX = stepX != 0 && tMaxX <= minT + eps;
            boolean advY = stepY != 0 && tMaxY <= minT + eps;
            boolean advZ = stepZ != 0 && tMaxZ <= minT + eps;

            if (advX && advZ
                    && getVoxelOpacityWorld(cx + stepX, cy, cz) >= SOLID_OPACITY
                    && getVoxelOpacityWorld(cx, cy, cz + stepZ) >= SOLID_OPACITY) {
                return SOLID_OPACITY;
            }
            if (advX && advY
                    && getVoxelOpacityWorld(cx + stepX, cy, cz) >= SOLID_OPACITY
                    && getVoxelOpacityWorld(cx, cy + stepY, cz) >= SOLID_OPACITY) {
                return SOLID_OPACITY;
            }
            if (advY && advZ
                    && getVoxelOpacityWorld(cx, cy + stepY, cz) >= SOLID_OPACITY
                    && getVoxelOpacityWorld(cx, cy, cz + stepZ) >= SOLID_OPACITY) {
                return SOLID_OPACITY;
            }

            if (advX) {
                cx += stepX;
                tMaxX += tDeltaX;
            }
            if (advY) {
                cy += stepY;
                tMaxY += tDeltaY;
            }
            if (advZ) {
                cz += stepZ;
                tMaxZ += tDeltaZ;
            }

            if (cx == ex && cy == ey && cz == ez) {
                break;
            }

            int op = getVoxelOpacityWorld(cx, cy, cz);
            if (op >= SOLID_OPACITY) {
                return SOLID_OPACITY;
            }
            if (op > 0) {
                accumulated += op;
                if (accumulated >= SOLID_OPACITY) {
                    return SOLID_OPACITY;
                }
            }
        }
        return accumulated;
    }

    void shiftOverlap(int dx, int dy, int dz) {
        System.arraycopy(opacity, 0, shiftScratch, 0, VOXEL_COUNT);
        int overlapX0 = Math.max(0, -dx);
        int overlapX1 = Math.min(SIZE_X, SIZE_X - dx);
        int copyLen = overlapX1 - overlapX0;

        if (copyLen > 0) {
            for (int y = 0; y < SIZE_Y; y++) {
                int srcY = y + dy;
                if (srcY < 0 || srcY >= SIZE_Y) {
                    continue;
                }
                for (int z = 0; z < SIZE_Z; z++) {
                    int srcZ = z + dz;
                    if (srcZ < 0 || srcZ >= SIZE_Z) {
                        continue;
                    }
                    int dstIdx = index(overlapX0, y, z);
                    int srcIdx = index(overlapX0 + dx, srcY, srcZ);
                    System.arraycopy(shiftScratch, srcIdx, opacity, dstIdx, copyLen);
                }
            }
        }
    }

    private void fillShiftedEdges(WorldClient world, int dx, int dy, int dz) {
        if (dx > 0) {
            rebuildBox(world, SIZE_X - dx, 0, 0, SIZE_X, SIZE_Y, SIZE_Z);
        } else if (dx < 0) {
            rebuildBox(world, 0, 0, 0, -dx, SIZE_Y, SIZE_Z);
        }
        int xStart = Math.max(0, -dx);
        int xEnd = Math.min(SIZE_X, SIZE_X - dx);
        if (xStart < xEnd) {
            if (dy > 0) {
                rebuildBox(world, xStart, SIZE_Y - dy, 0, xEnd, SIZE_Y, SIZE_Z);
            } else if (dy < 0) {
                rebuildBox(world, xStart, 0, 0, xEnd, -dy, SIZE_Z);
            }
            int yStart = Math.max(0, -dy);
            int yEnd = Math.min(SIZE_Y, SIZE_Y - dy);
            if (yStart < yEnd) {
                if (dz > 0) {
                    rebuildBox(world, xStart, yStart, SIZE_Z - dz, xEnd, yEnd, SIZE_Z);
                } else if (dz < 0) {
                    rebuildBox(world, xStart, yStart, 0, xEnd, yEnd, -dz);
                }
            }
        }
    }

    private void rebuildBox(WorldClient world, int lx0, int ly0, int lz0, int lx1, int ly1, int lz1) {
        var provider = world.getChunkProvider();
        for (int lz = lz0; lz < lz1; lz++) {
            int wz = originZ + lz;
            int cz = wz >> 4;
            for (int lx = lx0; lx < lx1; lx++) {
                int wx = originX + lx;
                Chunk chunk = provider.getLoadedChunk(wx >> 4, cz);
                boolean emptyChunk = chunk == null || chunk.isEmpty();
                for (int ly = ly0; ly < ly1; ly++) {
                    int wy = originY + ly;
                    int op = 0;
                    if (!emptyChunk && wy >= 0 && wy < 256) {
                        scratchPos.setPos(wx, wy, wz);
                        IBlockState state = chunk.getBlockState(scratchPos);
                        op = Math.min(SOLID_OPACITY, Math.max(0, state.getLightOpacity(world, scratchPos)));
                    }
                    opacity[index(lx, ly, lz)] = (byte) op;
                }
            }
        }
    }

    private static int index(int lx, int ly, int lz) {
        return (lz * SIZE_Y + ly) * SIZE_X + lx;
    }

    public int getTextureId() {
        return textureId;
    }

    public int getOriginX() {
        return originX;
    }

    public int getOriginY() {
        return originY;
    }

    public int getOriginZ() {
        return originZ;
    }

    public boolean isValid() {
        return valid;
    }

    public void invalidate() {
        valid = false;
        gpuDirty = true;
        hasPendingDirtyBox = false;
    }

    public void destroy() {
        if (textureId != 0) {
            GL11.glDeleteTextures(textureId);
            textureId = 0;
        }
        if (uploadBuffer != null) {
            MemoryUtil.memFree(uploadBuffer);
            uploadBuffer = null;
        }
        valid = false;
        gpuDirty = true;
        hasPendingDirtyBox = false;
    }
}
