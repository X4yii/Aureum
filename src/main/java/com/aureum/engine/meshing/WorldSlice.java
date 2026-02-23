package com.aureum.engine.meshing;

import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.BlockStateContainer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.concurrent.ConcurrentLinkedDeque;

public final class WorldSlice implements IBlockAccess {
    public static final int SIDE = 18;
    public static final int AREA = SIDE * SIDE;
    public static final int VOLUME = SIDE * SIDE * SIDE;

    private final IBlockState[] blockStates = new IBlockState[VOLUME];
    private final byte[] blockLight = new byte[VOLUME];
    private final byte[] skyLight = new byte[VOLUME];
    private final boolean[] tileEntityFlags = new boolean[VOLUME];
    private final Biome[] biomes = new Biome[AREA];

    private int chunkX;
    private int sectionY;
    private int chunkZ;
    private int baseX;
    private int baseY;
    private int baseZ;
    private WorldType worldType = WorldType.DEFAULT;
    private boolean empty;

    public static int index(int localX, int localY, int localZ) {
        return (localY + 1) * AREA + (localZ + 1) * SIDE + (localX + 1);
    }

    public static int biomeIndex(int localX, int localZ) {
        return (localZ + 1) * SIDE + (localX + 1);
    }

    public void capture(World world, int chunkX, int sectionY, int chunkZ) {
        this.chunkX = chunkX;
        this.sectionY = sectionY;
        this.chunkZ = chunkZ;
        this.baseX = chunkX << 4;
        this.baseY = sectionY << 4;
        this.baseZ = chunkZ << 4;
        this.worldType = world.getWorldType();

        Chunk center = world.getChunkProvider().getLoadedChunk(chunkX, chunkZ);
        if (center == null || center.isEmpty()) {
            this.empty = true;
            return;
        }

        ExtendedBlockStorage centerStorage = (sectionY >= 0 && sectionY < 16)
                ? center.getBlockStorageArray()[sectionY]
                : null;
        if (centerStorage == null || centerStorage.isEmpty()) {
            this.empty = true;
            return;
        }
        this.empty = false;

        IBlockState air = Blocks.AIR.getDefaultState();
        boolean hasSky = world.provider.hasSkyLight();
        byte defaultSky = (byte) (hasSky ? 15 : 0);

        Chunk[] neighborChunks = new Chunk[9];
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                neighborChunks[(dz + 1) * 3 + (dx + 1)] =
                        (dx == 0 && dz == 0)
                                ? center
                                : world.getChunkProvider().getLoadedChunk(chunkX + dx, chunkZ + dz);
            }
        }

        for (int lz = -1; lz <= 16; lz++) {
            int czIdx = (lz < 0 ? 0 : (lz >= 16 ? 2 : 1));
            int inZ = (baseZ + lz) & 15;
            int rowBase = (lz + 1) * SIDE;
            for (int lx = -1; lx <= 16; lx++) {
                int cxIdx = (lx < 0 ? 0 : (lx >= 16 ? 2 : 1));
                Chunk c = neighborChunks[czIdx * 3 + cxIdx];
                Biome biome = Biomes.PLAINS;
                if (c != null) {
                    byte[] arr = c.getBiomeArray();
                    int id = arr[(inZ << 4) | ((baseX + lx) & 15)] & 0xFF;
                    Biome resolved = id != 255 ? Biome.getBiomeForId(id) : null;
                    if (resolved != null) {
                        biome = resolved;
                    }
                }
                biomes[rowBase + (lx + 1)] = biome;
            }
        }

        BlockStateContainer centerData = centerStorage.getData();
        NibbleArray centerBl = centerStorage.getBlockLight();
        NibbleArray centerSl = hasSky ? centerStorage.getSkyLight() : null;

        for (int ly = 0; ly < 16; ly++) {
            int yBase = (ly + 1) * AREA;
            for (int lz = 0; lz < 16; lz++) {
                int zBase = yBase + (lz + 1) * SIDE;
                for (int lx = 0; lx < 16; lx++) {
                    int idx = zBase + (lx + 1);
                    IBlockState state = centerData.get(lx, ly, lz);
                    blockStates[idx] = state;
                    tileEntityFlags[idx] = state.getBlock() != Blocks.AIR && state.getBlock().hasTileEntity(state);
                    blockLight[idx] = centerBl != null ? (byte) centerBl.get(lx, ly, lz) : 0;
                    skyLight[idx] = centerSl != null ? (byte) centerSl.get(lx, ly, lz) : defaultSky;
                }
            }
        }

        for (int ly = -1; ly <= 16; ly++) {
            int wy = baseY + ly;
            boolean yBorder = (ly == -1 || ly == 16);
            boolean validY = (wy >= 0 && wy < 256);
            int sy = wy >> 4;
            int inY = wy & 15;

            for (int lz = -1; lz <= 16; lz++) {
                int wz = baseZ + lz;
                boolean zBorder = (lz == -1 || lz == 16);
                int czIdx = (lz < 0 ? 0 : (lz >= 16 ? 2 : 1));
                int inZ = wz & 15;

                for (int lx = -1; lx <= 16; lx++) {
                    if (!yBorder && !zBorder && lx >= 0 && lx < 16) {
                        lx = 15;
                        continue;
                    }
                    int idx = index(lx, ly, lz);
                    if (!validY) {
                        blockStates[idx] = air;
                        tileEntityFlags[idx] = false;
                        blockLight[idx] = 0;
                        skyLight[idx] = defaultSky;
                        continue;
                    }
                    int wx = baseX + lx;
                    int cxIdx = (lx < 0 ? 0 : (lx >= 16 ? 2 : 1));
                    Chunk c = neighborChunks[czIdx * 3 + cxIdx];
                    if (c == null) {
                        blockStates[idx] = air;
                        tileEntityFlags[idx] = false;
                        blockLight[idx] = 0;
                        skyLight[idx] = defaultSky;
                        continue;
                    }
                    ExtendedBlockStorage ebs = c.getBlockStorageArray()[sy];
                    if (ebs == null) {
                        blockStates[idx] = air;
                        tileEntityFlags[idx] = false;
                        blockLight[idx] = 0;
                        skyLight[idx] = defaultSky;
                    } else {
                        int inX = wx & 15;
                        if (ebs.isEmpty()) {
                            blockStates[idx] = air;
                            tileEntityFlags[idx] = false;
                        } else {
                            IBlockState state = ebs.getData().get(inX, inY, inZ);
                            blockStates[idx] = state;
                            tileEntityFlags[idx] = state.getBlock() != Blocks.AIR && state.getBlock().hasTileEntity(state);
                        }
                        NibbleArray blArr = ebs.getBlockLight();
                        NibbleArray slArr = hasSky ? ebs.getSkyLight() : null;
                        blockLight[idx] = blArr != null ? (byte) blArr.get(inX, inY, inZ) : 0;
                        skyLight[idx] = slArr != null ? (byte) slArr.get(inX, inY, inZ) : defaultSky;
                    }
                }
            }
        }
    }

    public IBlockState getBlockState(int localX, int localY, int localZ) {
        if (localX < -1 || localX > 16 || localY < -1 || localY > 16 || localZ < -1 || localZ > 16) {
            return Blocks.AIR.getDefaultState();
        }
        return blockStates[index(localX, localY, localZ)];
    }

    public int getBlockLight(int localX, int localY, int localZ) {
        if (localX < -1 || localX > 16 || localY < -1 || localY > 16 || localZ < -1 || localZ > 16) {
            return 0;
        }
        return blockLight[index(localX, localY, localZ)] & 0xF;
    }

    public int getSkyLight(int localX, int localY, int localZ) {
        if (localX < -1 || localX > 16 || localY < -1 || localY > 16 || localZ < -1 || localZ > 16) {
            return 15;
        }
        return skyLight[index(localX, localY, localZ)] & 0xF;
    }

    public boolean hasTileEntity(int localX, int localY, int localZ) {
        if (localX < -1 || localX > 16 || localY < -1 || localY > 16 || localZ < -1 || localZ > 16) {
            return false;
        }
        return tileEntityFlags[index(localX, localY, localZ)];
    }

    public int getChunkX() {
        return chunkX;
    }

    public int getSectionY() {
        return sectionY;
    }

    public int getChunkZ() {
        return chunkZ;
    }

    public boolean isEmpty() {
        return empty;
    }

    @Nullable
    @Override
    public TileEntity getTileEntity(BlockPos pos) {
        return null;
    }

    @Override
    public int getCombinedLight(BlockPos pos, int lightValue) {
        int lx = pos.getX() - baseX;
        int ly = pos.getY() - baseY;
        int lz = pos.getZ() - baseZ;
        int bl = Math.max(lightValue, getBlockLight(lx, ly, lz));
        int sl = getSkyLight(lx, ly, lz);
        return (sl << 20) | (bl << 4);
    }

    @Override
    public IBlockState getBlockState(BlockPos pos) {
        return getBlockState(pos.getX() - baseX, pos.getY() - baseY, pos.getZ() - baseZ);
    }

    @Override
    public boolean isAirBlock(BlockPos pos) {
        IBlockState state = getBlockState(pos);
        return state.getBlock().isAir(state, this, pos);
    }

    @Override
    public Biome getBiome(BlockPos pos) {
        int lx = Math.max(-1, Math.min(16, pos.getX() - baseX));
        int lz = Math.max(-1, Math.min(16, pos.getZ() - baseZ));
        return biomes[biomeIndex(lx, lz)];
    }

    @Override
    public int getStrongPower(BlockPos pos, EnumFacing direction) {
        return getBlockState(pos).getStrongPower(this, pos, direction);
    }

    @Override
    public WorldType getWorldType() {
        return worldType;
    }

    @Override
    public boolean isSideSolid(BlockPos pos, EnumFacing side, boolean _default) {
        int lx = pos.getX() - baseX;
        int ly = pos.getY() - baseY;
        int lz = pos.getZ() - baseZ;
        if (lx < -1 || lx > 16 || ly < -1 || ly > 16 || lz < -1 || lz > 16) {
            return _default;
        }
        return getBlockState(lx, ly, lz).isSideSolid(this, pos, side);
    }

    public static final class Pool {
        private final ConcurrentLinkedDeque<WorldSlice> pool = new ConcurrentLinkedDeque<>();
        private final int maxPooled;

        public Pool(int maxPooled) {
            this.maxPooled = Math.max(8, maxPooled);
        }

        public WorldSlice acquire() {
            WorldSlice slice = pool.pollFirst();
            return slice != null ? slice : new WorldSlice();
        }

        public void release(WorldSlice slice) {
            if (slice != null && pool.size() < maxPooled) {
                pool.offerFirst(slice);
            }
        }
    }
}
