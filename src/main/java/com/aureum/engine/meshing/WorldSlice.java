package com.aureum.engine.meshing;

import com.aureum.engine.EngineConstants;
import com.aureum.engine.pipeline.CompatibilityFallback;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockRendererDispatcher;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.color.BlockColors;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.BlockStateContainer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import net.minecraftforge.client.ForgeHooksClient;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicInteger;

public final class WorldSlice implements IBlockAccess {
    public static final int SIDE = 18;
    public static final int AREA = SIDE * SIDE;
    public static final int VOLUME = SIDE * SIDE * SIDE;
    private static final EnumFacing[] FACINGS = EnumFacing.values();
    private static final BlockRenderLayer[] LAYERS = BlockRenderLayer.values();

    public record PreCapturedBlock(
            IBlockState actualState,
            boolean ambientOcclusion,
            int layerMask,
            List<BakedQuad>[][] faceQuadsByLayer,
            List<BakedQuad>[] generalQuadsByLayer,
            it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap[] tintColorsByLayer
    ) {
        public int resolveTint(int layerIdx, int tintIndex) {
            if (tintIndex < 0 || tintColorsByLayer == null || layerIdx < 0 || layerIdx >= tintColorsByLayer.length) {
                return 0xFFFFFF;
            }
            var map = tintColorsByLayer[layerIdx];
            if (map == null || !map.containsKey(tintIndex)) {
                return 0xFFFFFF;
            }
            return map.get(tintIndex);
        }
    }

    private final IBlockState[] blockStates = new IBlockState[VOLUME];
    private final byte[] blockLight = new byte[VOLUME];
    private final byte[] skyLight = new byte[VOLUME];
    private final boolean[] tileEntityFlags = new boolean[VOLUME];
    private final Biome[] biomes = new Biome[AREA];
    private final Int2ObjectOpenHashMap<PreCapturedBlock> preCapturedBlocks = new Int2ObjectOpenHashMap<>(16);
    private final BlockPos.MutableBlockPos capturePos = new BlockPos.MutableBlockPos();
    private final Chunk[] neighborChunks = new Chunk[9];
    private final ExtendedBlockStorage[] neighborEbs = new ExtendedBlockStorage[27];
    private final byte[][] neighborBlData = new byte[27][];
    private final byte[][] neighborSlData = new byte[27][];

    private int chunkX;
    private int sectionY;
    private int chunkZ;
    private int baseX;
    private int baseY;
    private int baseZ;
    private WorldType worldType = WorldType.DEFAULT;
    private byte defaultSky = 15;
    private boolean empty;

    public static boolean inBounds(int lx, int ly, int lz) {
        return lx >= -1 && lx <= 16 && ly >= -1 && ly <= 16 && lz >= -1 && lz <= 16;
    }

    public static int index(int localX, int localY, int localZ) {
        return (localY + 1) * AREA + (localZ + 1) * SIDE + (localX + 1);
    }

    public static int biomeIndex(int localX, int localZ) {
        return (localZ + 1) * SIDE + (localX + 1);
    }

    public void capture(World world, int chunkX, int sectionY, int chunkZ) {
        capture(world, chunkX, sectionY, chunkZ, null);
    }

    public void capture(World world, int chunkX, int sectionY, int chunkZ, CompatibilityFallback fallback) {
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

        ExtendedBlockStorage centerStorage = (sectionY >= 0 && sectionY < EngineConstants.WORLD_SECTIONS_Y)
                ? center.getBlockStorageArray()[sectionY]
                : null;
        if (centerStorage == null || centerStorage.isEmpty()) {
            this.empty = true;
            return;
        }
        this.empty = false;
        this.preCapturedBlocks.clear();

        IBlockState air = Blocks.AIR.getDefaultState();
        boolean hasSky = world.provider.hasSkyLight();
        byte defaultSky = (byte) (hasSky ? 15 : 0);
        this.defaultSky = defaultSky;

        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                neighborChunks[(dz + 1) * 3 + (dx + 1)] =
                        (dx == 0 && dz == 0)
                                ? center
                                : world.getChunkProvider().getLoadedChunk(chunkX + dx, chunkZ + dz);
            }
        }

        for (int dy = -1; dy <= 1; dy++) {
            int sy = sectionY + dy;
            boolean validSy = sy >= 0 && sy < EngineConstants.WORLD_SECTIONS_Y;
            int yOff = (dy + 1) * 9;
            for (int cIdx = 0; cIdx < 9; cIdx++) {
                int sIdx = yOff + cIdx;
                Chunk c = validSy ? neighborChunks[cIdx] : null;
                ExtendedBlockStorage ebs = (c != null) ? c.getBlockStorageArray()[sy] : null;
                neighborEbs[sIdx] = ebs;
                if (ebs != null) {
                    NibbleArray bl = ebs.getBlockLight();
                    NibbleArray sl = hasSky ? ebs.getSkyLight() : null;
                    byte[] blRaw = bl != null ? bl.getData() : null;
                    byte[] slRaw = sl != null ? sl.getData() : null;
                    neighborBlData[sIdx] = (blRaw != null && blRaw.length == 2048) ? blRaw : null;
                    neighborSlData[sIdx] = (slRaw != null && slRaw.length == 2048) ? slRaw : null;
                } else {
                    neighborBlData[sIdx] = null;
                    neighborSlData[sIdx] = null;
                }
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
        byte[] centerBlRaw = neighborBlData[13];
        byte[] centerSlRaw = neighborSlData[13];
        NibbleArray centerBlFallback = centerBlRaw == null ? centerStorage.getBlockLight() : null;
        NibbleArray centerSlFallback = (hasSky && centerSlRaw == null) ? centerStorage.getSkyLight() : null;
        Minecraft mc = Minecraft.getMinecraft();
        BlockRendererDispatcher dispatcher = mc != null ? mc.getBlockRendererDispatcher() : null;
        BlockColors blockColors = mc != null ? mc.getBlockColors() : null;
        BlockPos.MutableBlockPos pos = this.capturePos;

        for (int ly = 0; ly < 16; ly++) {
            int yBase = (ly + 1) * AREA;
            int yNib = ly << 8;
            for (int lz = 0; lz < 16; lz++) {
                int zBase = yBase + (lz + 1) * SIDE;
                int yzNib = yNib | (lz << 4);
                for (int lx = 0; lx < 16; lx++) {
                    int idx = zBase + (lx + 1);
                    IBlockState state = centerData.get(lx, ly, lz);
                    blockStates[idx] = state;
                    Block block = state.getBlock();
                    if (block == Blocks.AIR) {
                        tileEntityFlags[idx] = false;
                    } else {
                        boolean hasTe = block.hasTileEntity(state);
                        tileEntityFlags[idx] = hasTe;
                        if ((hasTe || (fallback != null && fallback.requiresMainThreadCapture(block)))
                                && dispatcher != null && state.getRenderType() == EnumBlockRenderType.MODEL) {
                            pos.setPos(baseX + lx, baseY + ly, baseZ + lz);
                            PreCapturedBlock captured = preCaptureBlockOnClientThread(world, dispatcher, blockColors, state, pos);
                            if (captured != null) {
                                blockStates[idx] = captured.actualState();
                                preCapturedBlocks.put(idx, captured);
                            }
                        }
                    }
                }
                if (centerBlRaw != null) {
                    int byteBase = yzNib >>> 1;
                    for (int p = 0; p < 8; p++) {
                        int b = centerBlRaw[byteBase + p] & 0xFF;
                        int idx0 = zBase + (p << 1) + 1;
                        blockLight[idx0] = (byte) (b & 0xF);
                        blockLight[idx0 + 1] = (byte) (b >>> 4);
                    }
                } else {
                    for (int lx = 0; lx < 16; lx++) {
                        blockLight[zBase + lx + 1] = centerBlFallback != null ? (byte) centerBlFallback.get(lx, ly, lz) : 0;
                    }
                }
                if (centerSlRaw != null) {
                    int byteBase = yzNib >>> 1;
                    for (int p = 0; p < 8; p++) {
                        int b = centerSlRaw[byteBase + p] & 0xFF;
                        int idx0 = zBase + (p << 1) + 1;
                        skyLight[idx0] = (byte) (b & 0xF);
                        skyLight[idx0 + 1] = (byte) (b >>> 4);
                    }
                } else {
                    for (int lx = 0; lx < 16; lx++) {
                        skyLight[zBase + lx + 1] = centerSlFallback != null ? (byte) centerSlFallback.get(lx, ly, lz) : defaultSky;
                    }
                }
            }
        }

        for (int ly = -1; ly <= 16; ly++) {
            int wy = baseY + ly;
            boolean yBorder = (ly == -1 || ly == 16);
            boolean validY = (wy >= 0 && wy < EngineConstants.WORLD_SECTIONS_Y * 16);
            int syIdx = (ly < 0 ? 0 : (ly >= 16 ? 2 : 1)) * 9;
            int inY = wy & 15;
            int inYNib = inY << 8;

            for (int lz = -1; lz <= 16; lz++) {
                int wz = baseZ + lz;
                boolean zBorder = (lz == -1 || lz == 16);
                int czIdx = (lz < 0 ? 0 : (lz >= 16 ? 2 : 1)) * 3;
                int inZ = wz & 15;
                int inYZNib = inYNib | (inZ << 4);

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
                        skyLight[idx] = wy < 0 ? 0 : defaultSky;
                        continue;
                    }
                    int wx = baseX + lx;
                    int cxIdx = (lx < 0 ? 0 : (lx >= 16 ? 2 : 1));
                    int cIdx = czIdx + cxIdx;
                    Chunk c = neighborChunks[cIdx];
                    if (c == null) {
                        blockStates[idx] = air;
                        tileEntityFlags[idx] = false;
                        blockLight[idx] = 0;
                        skyLight[idx] = defaultSky;
                        continue;
                    }
                    int sIdx = syIdx + cIdx;
                    ExtendedBlockStorage ebs = neighborEbs[sIdx];
                    int inX = wx & 15;
                    if (ebs == null) {
                        blockStates[idx] = air;
                        tileEntityFlags[idx] = false;
                        blockLight[idx] = 0;
                        boolean aboveHeight = hasSky && wy >= c.getHeightValue(inX, inZ);
                        skyLight[idx] = aboveHeight ? (byte) 15 : (byte) 0;
                    } else {
                        if (ebs.isEmpty()) {
                            blockStates[idx] = air;
                            tileEntityFlags[idx] = false;
                        } else {
                            IBlockState state = ebs.getData().get(inX, inY, inZ);
                            blockStates[idx] = state;
                            tileEntityFlags[idx] = state.getBlock() != Blocks.AIR && state.getBlock().hasTileEntity(state);
                        }
                        int nibIdx = inYZNib | inX;
                        byte[] blRaw = neighborBlData[sIdx];
                        if (blRaw != null) {
                            blockLight[idx] = readNibble(blRaw, nibIdx);
                        } else {
                            NibbleArray blArr = ebs.getBlockLight();
                            blockLight[idx] = blArr != null ? (byte) blArr.get(inX, inY, inZ) : 0;
                        }
                        byte[] slRaw = neighborSlData[sIdx];
                        if (slRaw != null) {
                            skyLight[idx] = readNibble(slRaw, nibIdx);
                        } else {
                            NibbleArray slArr = hasSky ? ebs.getSkyLight() : null;
                            skyLight[idx] = slArr != null ? (byte) slArr.get(inX, inY, inZ) : defaultSky;
                        }
                    }
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static PreCapturedBlock preCaptureBlockOnClientThread(
            World world,
            BlockRendererDispatcher dispatcher,
            BlockColors blockColors,
            IBlockState rawState,
            BlockPos pos
    ) {
        try {
            IBlockState actualState = rawState.getActualState(world, pos);
            EnumBlockRenderType renderType = actualState.getRenderType();
            if (renderType != EnumBlockRenderType.MODEL) {
                return null;
            }
            Block block = actualState.getBlock();
            int layerMask = 0;
            for (int li = 0; li < LAYERS.length; li++) {
                if (block.canRenderInLayer(actualState, LAYERS[li])) {
                    layerMask |= (1 << li);
                }
            }
            if (layerMask == 0) {
                return null;
            }
            IBakedModel model = dispatcher.getModelForState(actualState);
            boolean ao = model.isAmbientOcclusion(actualState);
            long rand = MathHelper.getPositionRandom(pos);

            List<BakedQuad>[][] faceQuads = new List[LAYERS.length][FACINGS.length];
            List<BakedQuad>[] genQuads = new List[LAYERS.length];
            it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap[] tints = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap[LAYERS.length];
            Biome biome = world.getBiome(pos);

            for (int li = 0; li < LAYERS.length; li++) {
                if ((layerMask & (1 << li)) == 0) {
                    continue;
                }
                ForgeHooksClient.setRenderLayer(LAYERS[li]);
                try {
                    IBlockState extState = block.getExtendedState(actualState, world, pos);
                    it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap layerTints = null;
                    int visibleFaceMask = 0;
                    for (int fi = 0; fi < FACINGS.length; fi++) {
                        if (actualState.shouldSideBeRendered(world, pos, FACINGS[fi])) {
                            visibleFaceMask |= (1 << fi);
                        }
                    }
                    for (int fi = 0; fi < FACINGS.length; fi++) {
                        if ((visibleFaceMask & (1 << fi)) == 0) {
                            continue;
                        }
                        List<BakedQuad> q = model.getQuads(extState, FACINGS[fi], rand);
                        if (q != null && !q.isEmpty()) {
                            List<BakedQuad> copy = List.copyOf(q);
                            faceQuads[li][fi] = copy;
                            layerTints = captureQuadTints(layerTints, copy, world, blockColors, extState, biome, pos);
                        }
                    }
                    List<BakedQuad> gq = model.getQuads(extState, null, rand);
                    if (gq != null && !gq.isEmpty()) {
                        List<BakedQuad> copy = List.copyOf(gq);
                        genQuads[li] = copy;
                        layerTints = captureQuadTints(layerTints, copy, world, blockColors, extState, biome, pos);
                    }
                    tints[li] = layerTints;
                } finally {
                    ForgeHooksClient.setRenderLayer(null);
                }
            }
            return new PreCapturedBlock(actualState, ao, layerMask, faceQuads, genQuads, tints);
        } catch (RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    private static it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap captureQuadTints(
            it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap map,
            List<BakedQuad> quads,
            World world,
            BlockColors blockColors,
            IBlockState extState,
            Biome biome,
            BlockPos pos
    ) {
        for (int i = 0, n = quads.size(); i < n; i++) {
            BakedQuad quad = quads.get(i);
            if (!quad.hasTintIndex()) {
                continue;
            }
            int ti = quad.getTintIndex();
            if (map != null && map.containsKey(ti)) {
                continue;
            }
            if (map == null) {
                map = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap(4);
            }
            int custom = ti == 0
                    ? com.aureum.features.colormaps.CustomColormapManager.getInstance()
                            .resolveBlockColor(extState, biome, pos.getX(), pos.getY(), pos.getZ())
                    : -1;
            if (custom >= 0) {
                map.put(ti, custom & 0xFFFFFF);
            } else if (blockColors != null) {
                int c = blockColors.colorMultiplier(extState, world, pos, ti);
                map.put(ti, c == -1 ? 0xFFFFFF : (c & 0xFFFFFF));
            } else {
                map.put(ti, 0xFFFFFF);
            }
        }
        return map;
    }

    @Nullable
    public PreCapturedBlock getPreCapturedBlock(int sliceIdx) {
        return preCapturedBlocks.isEmpty() ? null : preCapturedBlocks.get(sliceIdx);
    }

    private static byte readNibble(byte[] data, int index) {
        int b = data[index >>> 1] & 0xFF;
        return (byte) ((index & 1) == 0 ? (b & 0xF) : (b >>> 4));
    }

    public IBlockState getBlockStateRaw(int idx) {
        return blockStates[idx];
    }

    public Biome getBiomeRaw(int biomeIdx) {
        return biomes[biomeIdx];
    }

    public void setBlockStateForTest(int lx, int ly, int lz, IBlockState state) {
        blockStates[index(lx, ly, lz)] = state;
    }

    public boolean hasTileEntityRaw(int idx) {
        return tileEntityFlags[idx];
    }

    public IBlockState getBlockState(int localX, int localY, int localZ) {
        if (!inBounds(localX, localY, localZ)) {
            return Blocks.AIR.getDefaultState();
        }
        return blockStates[index(localX, localY, localZ)];
    }

    public int getBlockLight(int localX, int localY, int localZ) {
        if (!inBounds(localX, localY, localZ)) {
            return 0;
        }
        return blockLight[index(localX, localY, localZ)] & 0xF;
    }

    public int getSkyLight(int localX, int localY, int localZ) {
        if (!inBounds(localX, localY, localZ)) {
            return defaultSky & 0xF;
        }
        return skyLight[index(localX, localY, localZ)] & 0xF;
    }

    public boolean hasTileEntity(int localX, int localY, int localZ) {
        if (!inBounds(localX, localY, localZ)) {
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
        if (!inBounds(lx, ly, lz)) {
            return _default;
        }
        return getBlockState(lx, ly, lz).isSideSolid(this, pos, side);
    }

    public void clearReferences() {
        this.preCapturedBlocks.clear();
        Arrays.fill(this.neighborChunks, null);
        Arrays.fill(this.neighborEbs, null);
        Arrays.fill(this.neighborBlData, null);
        Arrays.fill(this.neighborSlData, null);
        Arrays.fill(this.blockStates, null);
        Arrays.fill(this.biomes, null);
    }

    public static final class Pool {
        private final ConcurrentLinkedDeque<WorldSlice> pool = new ConcurrentLinkedDeque<>();
        private final AtomicInteger size = new AtomicInteger(0);
        private final int maxPooled;

        public Pool(int maxPooled) {
            this.maxPooled = Math.max(8, maxPooled);
        }

        public WorldSlice acquire() {
            WorldSlice slice = pool.pollFirst();
            if (slice != null) {
                size.decrementAndGet();
                return slice;
            }
            return new WorldSlice();
        }

        public void release(WorldSlice slice) {
            if (slice != null) {
                slice.clearReferences();
                if (size.incrementAndGet() <= maxPooled) {
                    pool.offerFirst(slice);
                } else {
                    size.decrementAndGet();
                }
            }
        }
    }
}
