package com.aureum.engine.meshing;

import com.aureum.compat.ecosystem.DynamicModelCompatBridge;
import com.aureum.engine.EngineConstants;
import com.aureum.engine.lighting.LightingEngineBridge;
import com.aureum.engine.lighting.LightingEngineRegistry;
import com.aureum.engine.pipeline.CompatibilityFallback;
import com.aureum.mixin.client.BlockStateContainerAccessor;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockModelShapes;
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
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeProvider;
import net.minecraft.world.chunk.BlockStateContainer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;

public final class WorldSlice implements IBlockAccess {
    public static final int SIDE = 18;
    public static final int AREA = SIDE * SIDE;
    public static final int VOLUME = SIDE * SIDE * SIDE;
    private static final int LAYER_COUNT = BlockRenderLayer.values().length;
    private static final int[] PRIMARY_S_IDX = {13, 4, 22, 10, 16, 12, 14};
    private static final int[] PRIMARY_C_IDX = {4, 4, 4, 1, 7, 3, 5};
    private static final EnumFacing[] ALL_FACINGS = EnumFacing.values();

    public record PreCapturedBlock(
            IBlockState actualState,
            boolean ambientOcclusion,
            boolean externalCtm,
            int layerMask,
            int visibleFaceMask,
            int blockEmitLight,
            float offsetX,
            float offsetY,
            float offsetZ,
            List<BakedQuad>[][] faceQuadsByLayer,
            List<BakedQuad>[] generalQuadsByLayer,
            int[] tint0ByLayer,
            Int2IntOpenHashMap[] extraTintsByLayer
    ) {
        public int resolveTint(int layerIdx, int tintIndex) {
            if (tintIndex < 0 || layerIdx < 0 || layerIdx >= LAYER_COUNT) {
                return 0xFFFFFF;
            }
            if (tintIndex == 0) {
                if (tint0ByLayer != null && layerIdx < tint0ByLayer.length) {
                    int t0 = tint0ByLayer[layerIdx];
                    if (t0 >= 0) {
                        return t0;
                    }
                }
                return 0xFFFFFF;
            }
            if (extraTintsByLayer == null || layerIdx >= extraTintsByLayer.length) {
                return 0xFFFFFF;
            }
            var map = extraTintsByLayer[layerIdx];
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
    private final int[] rawBiomeIds = new int[AREA];
    private final RawSectionSnapshot[] rawSections = new RawSectionSnapshot[] {
            new RawSectionSnapshot(),
            new RawSectionSnapshot(),
            new RawSectionSnapshot(),
            new RawSectionSnapshot(),
            new RawSectionSnapshot(),
            new RawSectionSnapshot(),
            new RawSectionSnapshot()
    };
    private final int[] centerHeightMap = new int[256];
    private final int[] northEdgeHeights = new int[16];
    private final int[] southEdgeHeights = new int[16];
    private final int[] westEdgeHeights = new int[16];
    private final int[] eastEdgeHeights = new int[16];
    private final boolean[] faceChunkPresent = new boolean[7];
    private final Int2ObjectOpenHashMap<PreCapturedBlock> preCapturedBlocks = new Int2ObjectOpenHashMap<>(16);
    private IdentityHashMap<IBlockState, IBakedModel> prewarmedModels = new IdentityHashMap<>(32);
    private final BlockPos.MutableBlockPos capturePos = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos lightQueryPos = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos lightNeighborPos = new BlockPos.MutableBlockPos();
    private final ArrayList<BlockPos> teCaptureScratch = new ArrayList<>(16);
    private final Chunk[] neighborChunks = new Chunk[9];
    private final ExtendedBlockStorage[] neighborEbs = new ExtendedBlockStorage[27];
    private final byte[][] neighborBlData = new byte[27][];
    private final byte[][] neighborSlData = new byte[27][];

    private World sourceWorld;
    private int chunkX;
    private int sectionY;
    private int chunkZ;
    private int baseX;
    private int baseY;
    private int baseZ;
    private WorldType worldType = WorldType.DEFAULT;
    private byte defaultSky = 15;
    private boolean hasSkyLightFlag = true;
    private boolean empty;
    private boolean populated;
    private boolean needsUnpack;
    private boolean rawBiomesResolved;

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
        this.sourceWorld = world;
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
        this.populated = true;
        this.needsUnpack = false;
        this.rawBiomesResolved = false;
        this.preCapturedBlocks.clear();
        this.prewarmedModels.clear();

        IBlockState air = Blocks.AIR.getDefaultState();
        boolean hasSky = world.provider.hasSkyLight();
        byte defaultSky = (byte) (hasSky ? 15 : 0);
        this.defaultSky = defaultSky;
        this.hasSkyLightFlag = hasSky;
        LightingEngineBridge lighting = LightingEngineRegistry.active();

        try {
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
                    if (c != null) {
                        neighborBlData[sIdx] = lighting.resolveSectionLightData(c, ebs, sy, EnumSkyBlock.BLOCK, hasSky);
                        neighborSlData[sIdx] = hasSky
                                ? lighting.resolveSectionLightData(c, ebs, sy, EnumSkyBlock.SKY, true)
                                : null;
                    } else {
                        neighborBlData[sIdx] = null;
                        neighborSlData[sIdx] = null;
                    }
                }
            }

            BlockStateContainer centerData = centerStorage.getData();
            if (centerData instanceof BlockStateContainerAccessor && tryCaptureRaw(world, center, centerStorage, fallback, hasSky, defaultSky, air)) {
                this.needsUnpack = true;
                return;
            }

            captureDirect(world, centerStorage, centerData, fallback, hasSky, defaultSky, air);
        } finally {
            clearCaptureScratch();
        }
    }

    private void clearCaptureScratch() {
        clearTeCaptureScratch();
        Arrays.fill(this.neighborChunks, null);
        Arrays.fill(this.neighborEbs, null);
        Arrays.fill(this.neighborBlData, null);
        Arrays.fill(this.neighborSlData, null);
    }

    private void clearTeCaptureScratch() {
        boolean shrinkTe = this.teCaptureScratch.size() > 256;
        this.teCaptureScratch.clear();
        if (shrinkTe) {
            this.teCaptureScratch.trimToSize();
        }
    }

    private void captureBiomes(World world) {
        BiomeProvider provider = world.getBiomeProvider();
        BlockPos.MutableBlockPos pos = this.capturePos;
        for (int lz = -1; lz <= 16; lz++) {
            int czIdx = (lz < 0 ? 0 : (lz >= 16 ? 2 : 1));
            int wz = baseZ + lz;
            int inZ = wz & 15;
            int rowBase = (lz + 1) * SIDE;
            for (int lx = -1; lx <= 16; lx++) {
                int cxIdx = (lx < 0 ? 0 : (lx >= 16 ? 2 : 1));
                Chunk c = neighborChunks[czIdx * 3 + cxIdx];
                biomes[rowBase + (lx + 1)] = resolveChunkBiome(c, provider, pos, baseX + lx, wz, inZ);
            }
        }
        this.rawBiomesResolved = true;
    }

    private static Biome resolveChunkBiome(
            Chunk chunk,
            BiomeProvider provider,
            BlockPos.MutableBlockPos pos,
            int wx,
            int wz,
            int inZ
    ) {
        if (chunk == null) {
            return Biomes.PLAINS;
        }
        if (provider != null) {
            try {
                Biome resolved = chunk.getBiome(pos.setPos(wx, 0, wz), provider);
                if (resolved != null) {
                    return resolved;
                }
            } catch (RuntimeException | LinkageError ignored) {
            }
        }
        byte[] arr = chunk.getBiomeArray();
        if (arr != null && arr.length >= 256) {
            int id = arr[(inZ << 4) | (wx & 15)] & 0xFF;
            if (id != 255) {
                Biome resolved = Biome.getBiomeForId(id);
                if (resolved != null) {
                    return resolved;
                }
            }
        }
        return Biomes.PLAINS;
    }

    private void captureDirect(
            World world,
            ExtendedBlockStorage centerStorage,
            BlockStateContainer centerData,
            CompatibilityFallback fallback,
            boolean hasSky,
            byte defaultSky,
            IBlockState air
    ) {
        captureBiomes(world);

        byte[] centerBlRaw = neighborBlData[13];
        byte[] centerSlRaw = neighborSlData[13];
        NibbleArray centerBlFallback = centerBlRaw == null ? centerStorage.getBlockLight() : null;
        NibbleArray centerSlFallback = (hasSky && centerSlRaw == null) ? centerStorage.getSkyLight() : null;
        Minecraft mc = Minecraft.getMinecraft();
        BlockRendererDispatcher dispatcher = mc != null ? mc.getBlockRendererDispatcher() : null;
        BlockModelShapes shapes = dispatcher != null ? dispatcher.getBlockModelShapes() : null;
        boolean prewarmModels = shapes != null && DynamicModelCompatBridge.shouldPrewarmPalettes();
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
                        if (prewarmModels && state.getRenderType() == EnumBlockRenderType.MODEL && !prewarmedModels.containsKey(state)) {
                            IBakedModel m = DynamicModelCompatBridge.getCachedModelFast(state);
                            if (m == null) {
                                try {
                                    m = shapes.getModelForState(state);
                                } catch (Throwable ignored) {
                                }
                            }
                            if (m != null) {
                                prewarmedModels.put(state, m);
                            }
                        }
                        boolean hasTe = block.hasTileEntity(state);
                        tileEntityFlags[idx] = hasTe;
                        if ((hasTe || (fallback != null && fallback.requiresMainThreadCapture(block)))
                                && dispatcher != null && state.getRenderType() == EnumBlockRenderType.MODEL) {
                            pos.setPos(baseX + lx, baseY + ly, baseZ + lz);
                            PreCapturedBlock captured = PreCapturedBlockCapture.captureOnClientThread(world, dispatcher, blockColors, state, pos);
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
                    int nibIdx = inYZNib | inX;
                    byte[] blRaw = neighborBlData[sIdx];
                    byte[] slRaw = neighborSlData[sIdx];
                    if (ebs == null) {
                        blockStates[idx] = air;
                        tileEntityFlags[idx] = false;
                        blockLight[idx] = blRaw != null ? RawSectionSnapshot.readNibble(blRaw, nibIdx) : 0;
                        if (slRaw != null) {
                            skyLight[idx] = RawSectionSnapshot.readNibble(slRaw, nibIdx);
                        } else {
                            boolean aboveHeight = hasSky && wy >= c.getHeightValue(inX, inZ);
                            skyLight[idx] = aboveHeight ? (byte) 15 : (byte) 0;
                        }
                    } else {
                        if (ebs.isEmpty()) {
                            blockStates[idx] = air;
                            tileEntityFlags[idx] = false;
                        } else {
                            IBlockState state = ebs.getData().get(inX, inY, inZ);
                            blockStates[idx] = state;
                            tileEntityFlags[idx] = state.getBlock() != Blocks.AIR && state.getBlock().hasTileEntity(state);
                        }
                        if (blRaw != null) {
                            blockLight[idx] = RawSectionSnapshot.readNibble(blRaw, nibIdx);
                        } else {
                            NibbleArray blArr = ebs.getBlockLight();
                            blockLight[idx] = blArr != null ? (byte) blArr.get(inX, inY, inZ) : 0;
                        }
                        if (slRaw != null) {
                            skyLight[idx] = RawSectionSnapshot.readNibble(slRaw, nibIdx);
                        } else {
                            NibbleArray slArr = hasSky ? ebs.getSkyLight() : null;
                            skyLight[idx] = slArr != null ? (byte) slArr.get(inX, inY, inZ) : defaultSky;
                        }
                    }
                }
            }
        }
    }

    @Nullable
    public PreCapturedBlock getPreCapturedBlock(int sliceIdx) {
        return preCapturedBlocks.isEmpty() ? null : preCapturedBlocks.get(sliceIdx);
    }

    @Nullable
    public IBakedModel getPrewarmedModel(IBlockState state) {
        return prewarmedModels.isEmpty() || state == null ? null : prewarmedModels.get(state);
    }

    @Nullable
    public World getSourceWorld() {
        return sourceWorld;
    }

    public int getBaseX() {
        return baseX;
    }

    public int getBaseY() {
        return baseY;
    }

    public int getBaseZ() {
        return baseZ;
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

    public void setLightForTest(int lx, int ly, int lz, int blockLightVal, int skyLightVal) {
        int idx = index(lx, ly, lz);
        blockLight[idx] = (byte) Math.max(0, Math.min(15, blockLightVal));
        skyLight[idx] = (byte) Math.max(0, Math.min(15, skyLightVal));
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
        int base = blockLight[index(localX, localY, localZ)] & 0xF;
        if (base < 15 && sourceWorld != null) {
            int dyn = LightingEngineRegistry.active().sampleDynamicBlockLight(
                    sourceWorld, baseX + localX, baseY + localY, baseZ + localZ);
            if (dyn > base) {
                return Math.min(15, dyn);
            }
        }
        return base;
    }

    public int getSkyLight(int localX, int localY, int localZ) {
        if (!inBounds(localX, localY, localZ)) {
            return defaultSky & 0xF;
        }
        return skyLight[index(localX, localY, localZ)] & 0xF;
    }

    public int getResolvedBlockLight(int localX, int localY, int localZ) {
        if (!inBounds(localX, localY, localZ)) {
            return 0;
        }
        int idx = index(localX, localY, localZ);
        int self = getBlockLight(localX, localY, localZ);
        if (self >= 15) {
            return 15;
        }
        IBlockState state = blockStates[idx];
        if (state == null || !state.useNeighborBrightness()) {
            return self;
        }
        LightingEngineBridge lighting = LightingEngineRegistry.active();
        if (lighting.hasDirectionalLighting()) {
            return resolveDirectionalNeighborLight(lighting, EnumSkyBlock.BLOCK, state, localX, localY, localZ, self);
        }
        int best = self;
        if (localY < 16) {
            int v = getBlockLight(localX, localY + 1, localZ);
            if (v > best) best = v;
        }
        if (localX < 16) {
            int v = getBlockLight(localX + 1, localY, localZ);
            if (v > best) best = v;
        }
        if (localX > -1) {
            int v = getBlockLight(localX - 1, localY, localZ);
            if (v > best) best = v;
        }
        if (localZ < 16) {
            int v = getBlockLight(localX, localY, localZ + 1);
            if (v > best) best = v;
        }
        if (localZ > -1) {
            int v = getBlockLight(localX, localY, localZ - 1);
            if (v > best) best = v;
        }
        return best;
    }

    public int getResolvedSkyLight(int localX, int localY, int localZ) {
        if (!inBounds(localX, localY, localZ)) {
            return defaultSky & 0xF;
        }
        int idx = index(localX, localY, localZ);
        int self = skyLight[idx] & 0xF;
        if (self >= 15) {
            return 15;
        }
        IBlockState state = blockStates[idx];
        if (state == null || !state.useNeighborBrightness()) {
            return self;
        }
        LightingEngineBridge lighting = LightingEngineRegistry.active();
        if (lighting.hasDirectionalLighting()) {
            return resolveDirectionalNeighborLight(lighting, EnumSkyBlock.SKY, state, localX, localY, localZ, self);
        }
        int best = self;
        if (localY < 16) {
            int v = skyLight[idx + AREA] & 0xF;
            if (v > best) best = v;
        }
        if (localX < 16) {
            int v = skyLight[idx + 1] & 0xF;
            if (v > best) best = v;
        }
        if (localX > -1) {
            int v = skyLight[idx - 1] & 0xF;
            if (v > best) best = v;
        }
        if (localZ < 16) {
            int v = skyLight[idx + SIDE] & 0xF;
            if (v > best) best = v;
        }
        if (localZ > -1) {
            int v = skyLight[idx - SIDE] & 0xF;
            if (v > best) best = v;
        }
        return best;
    }

    private int resolveDirectionalNeighborLight(
            LightingEngineBridge lighting,
            EnumSkyBlock lightType,
            IBlockState state,
            int lx, int ly, int lz,
            int initialLight
    ) {
        int lightLevel = initialLight;
        BlockPos.MutableBlockPos pos = this.lightQueryPos.setPos(baseX + lx, baseY + ly, baseZ + lz);
        for (int i = 0; i < ALL_FACINGS.length; i++) {
            EnumFacing facing = ALL_FACINGS[i];
            if (!lighting.useDirectionalNeighborBrightness(state, facing, this, pos)) {
                continue;
            }
            int nlx = lx + facing.getXOffset();
            int nly = ly + facing.getYOffset();
            int nlz = lz + facing.getZOffset();
            if (!inBounds(nlx, nly, nlz)) {
                continue;
            }
            int neighborLight = lightType == EnumSkyBlock.BLOCK
                    ? getBlockLight(nlx, nly, nlz)
                    : (skyLight[index(nlx, nly, nlz)] & 0xF);
            if (neighborLight <= lightLevel) {
                continue;
            }
            BlockPos.MutableBlockPos nPos = this.lightNeighborPos.setPos(baseX + nlx, baseY + nly, baseZ + nlz);
            IBlockState neighborState = blockStates[index(nlx, nly, nlz)];
            if (lighting.blocksNeighborCavityLight(neighborState, this, nPos, facing.getOpposite())) {
                neighborLight = lightType == EnumSkyBlock.BLOCK ? neighborState.getLightValue(this, nPos) : 0;
            }
            int opacity = lighting.getDirectionalLightOpacity(state, facing, this, pos);
            if (opacity == 0 && (lightType != EnumSkyBlock.SKY || neighborLight != EnumSkyBlock.SKY.defaultLightValue)) {
                opacity = 1;
            }
            int candidate = neighborLight - opacity;
            if (candidate > lightLevel) {
                lightLevel = candidate;
                if (lightLevel >= 15) {
                    return 15;
                }
            }
        }
        return lightLevel;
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
        int bl = Math.max(lightValue, getResolvedBlockLight(lx, ly, lz));
        int sl = getResolvedSkyLight(lx, ly, lz);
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
        this.sourceWorld = null;
        if (!this.populated) {
            clearTeCaptureScratch();
            return;
        }
        this.populated = false;
        this.needsUnpack = false;
        this.rawBiomesResolved = false;
        boolean shrinkPreCaptured = this.preCapturedBlocks.size() > 256;
        this.preCapturedBlocks.clear();
        if (shrinkPreCaptured) {
            this.preCapturedBlocks.trim(64);
        }
        if (this.prewarmedModels.size() > 256) {
            this.prewarmedModels = new IdentityHashMap<>(32);
        } else {
            this.prewarmedModels.clear();
        }
        clearTeCaptureScratch();
        for (int i = 0; i < rawSections.length; i++) {
            rawSections[i].clearReferences();
        }
        Arrays.fill(this.neighborChunks, null);
        Arrays.fill(this.neighborEbs, null);
        Arrays.fill(this.neighborBlData, null);
        Arrays.fill(this.neighborSlData, null);
        Arrays.fill(this.blockStates, null);
        Arrays.fill(this.biomes, null);
    }

    private boolean tryCaptureRaw(
            World world,
            Chunk center,
            ExtendedBlockStorage centerStorage,
            CompatibilityFallback fallback,
            boolean hasSky,
            byte defaultSky,
            IBlockState air
    ) {
        if (!rawSections[0].snapshotFrom(centerStorage, neighborBlData[13], neighborSlData[13], hasSky)) {
            rawSections[0].clearReferences();
            return false;
        }
        faceChunkPresent[0] = true;
        boolean centerHeightsCopied = false;
        for (int i = 1; i < 7; i++) {
            int sIdx = PRIMARY_S_IDX[i];
            Chunk c = neighborChunks[PRIMARY_C_IDX[i]];
            faceChunkPresent[i] = c != null;
            ExtendedBlockStorage ebs = neighborEbs[sIdx];
            if (ebs == null) {
                byte[] blRaw = neighborBlData[sIdx];
                byte[] slRaw = neighborSlData[sIdx];
                if (blRaw != null || slRaw != null) {
                    rawSections[i].snapshotEmptyLightOnly(blRaw, slRaw, hasSky);
                } else {
                    rawSections[i].present = false;
                    rawSections[i].emptyBlocks = true;
                }
                if (c != null) {
                    if (i == 1 || i == 2) {
                        if (!centerHeightsCopied) {
                            captureFaceHeightMap(i, c);
                            centerHeightsCopied = true;
                        }
                    } else {
                        captureFaceHeightMap(i, c);
                    }
                }
            } else if (!rawSections[i].snapshotFrom(ebs, neighborBlData[sIdx], neighborSlData[sIdx], hasSky)) {
                for (int k = 0; k <= i; k++) {
                    rawSections[k].clearReferences();
                }
                return false;
            }
        }

        captureBiomes(world);
        prewarmCenterPaletteModels(rawSections[0], centerStorage.getData());
        preCaptureRawCenterBlocks(world, center, centerStorage.getData(), rawSections[0], fallback);
        captureEdgesAndCorners(hasSky, defaultSky, air);
        return true;
    }

    private void prewarmCenterPaletteModels(RawSectionSnapshot centerSnap, BlockStateContainer centerData) {
        if (!DynamicModelCompatBridge.shouldPrewarmPalettes()) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        BlockRendererDispatcher dispatcher = mc != null ? mc.getBlockRendererDispatcher() : null;
        if (dispatcher == null) {
            return;
        }
        BlockModelShapes shapes = dispatcher.getBlockModelShapes();
        if (shapes == null) {
            return;
        }
        if (!centerSnap.useGlobalPalette && centerSnap.paletteLen > 0) {
            IBakedModel[] models = DynamicModelCompatBridge.prewarmPalette(
                    shapes, centerSnap.paletteStates, centerSnap.paletteLen);
            if (models != null) {
                for (int i = 0; i < models.length; i++) {
                    IBakedModel m = models[i];
                    IBlockState st = centerSnap.paletteStates[i];
                    if (m != null && st != null) {
                        prewarmedModels.put(st, m);
                    }
                }
            }
            return;
        }
        for (int ly = 0; ly < 16; ly++) {
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx++) {
                    IBlockState state = centerData.get(lx, ly, lz);
                    if (state.getBlock() == Blocks.AIR
                            || state.getRenderType() != EnumBlockRenderType.MODEL
                            || prewarmedModels.containsKey(state)) {
                        continue;
                    }
                    IBakedModel m = DynamicModelCompatBridge.getCachedModelFast(state);
                    if (m == null) {
                        try {
                            m = shapes.getModelForState(state);
                        } catch (Throwable ignored) {
                        }
                    }
                    if (m != null) {
                        prewarmedModels.put(state, m);
                    }
                }
            }
        }
    }

    private void captureFaceHeightMap(int faceSlot, Chunk c) {
        switch (faceSlot) {
            case 1, 2 -> {
                for (int lz = 0; lz < 16; lz++) {
                    int row = lz << 4;
                    for (int lx = 0; lx < 16; lx++) {
                        centerHeightMap[row | lx] = c.getHeightValue(lx, lz);
                    }
                }
            }
            case 3 -> {
                for (int lx = 0; lx < 16; lx++) {
                    northEdgeHeights[lx] = c.getHeightValue(lx, 15);
                }
            }
            case 4 -> {
                for (int lx = 0; lx < 16; lx++) {
                    southEdgeHeights[lx] = c.getHeightValue(lx, 0);
                }
            }
            case 5 -> {
                for (int lz = 0; lz < 16; lz++) {
                    westEdgeHeights[lz] = c.getHeightValue(15, lz);
                }
            }
            case 6 -> {
                for (int lz = 0; lz < 16; lz++) {
                    eastEdgeHeights[lz] = c.getHeightValue(0, lz);
                }
            }
            default -> {
            }
        }
    }

    private void preCaptureRawCenterBlocks(
            World world,
            Chunk center,
            BlockStateContainer centerData,
            RawSectionSnapshot centerSnap,
            CompatibilityFallback fallback
    ) {
        Minecraft mc = Minecraft.getMinecraft();
        BlockRendererDispatcher dispatcher = mc != null ? mc.getBlockRendererDispatcher() : null;
        if (dispatcher == null) {
            return;
        }
        BlockColors blockColors = mc.getBlockColors();
        boolean needsFullScan = centerSnap.useGlobalPalette;
        boolean paletteHasTe = false;
        if (!needsFullScan) {
            for (int i = 0; i < centerSnap.paletteLen; i++) {
                IBlockState st = centerSnap.paletteStates[i];
                if (st == null) {
                    continue;
                }
                Block b = st.getBlock();
                if (b == Blocks.AIR) {
                    continue;
                }
                if (fallback != null && fallback.requiresMainThreadCapture(b)) {
                    needsFullScan = true;
                    break;
                }
                if (b.hasTileEntity(st)) {
                    paletteHasTe = true;
                }
            }
        }
        if (!needsFullScan && !paletteHasTe) {
            return;
        }
        BlockPos.MutableBlockPos pos = this.capturePos;
        if (!needsFullScan) {
            var teMap = center.getTileEntityMap();
            if (teMap != null && !teMap.isEmpty()) {
                teCaptureScratch.clear();
                for (BlockPos tePos : teMap.keySet()) {
                    if (tePos != null && (tePos.getY() >> 4) == sectionY) {
                        teCaptureScratch.add(tePos.toImmutable());
                    }
                }
                for (int i = 0, n = teCaptureScratch.size(); i < n; i++) {
                    BlockPos tePos = teCaptureScratch.get(i);
                    int lx = tePos.getX() & 15;
                    int ly = tePos.getY() & 15;
                    int lz = tePos.getZ() & 15;
                    IBlockState state = centerData.get(lx, ly, lz);
                    if (state.getBlock() != Blocks.AIR && state.getRenderType() == EnumBlockRenderType.MODEL) {
                        pos.setPos(baseX + lx, baseY + ly, baseZ + lz);
                        PreCapturedBlock captured = PreCapturedBlockCapture.captureOnClientThread(world, dispatcher, blockColors, state, pos);
                        if (captured != null) {
                            preCapturedBlocks.put(index(lx, ly, lz), captured);
                        }
                    }
                }
                clearTeCaptureScratch();
            }
            return;
        }

        for (int ly = 0; ly < 16; ly++) {
            int yBase = (ly + 1) * AREA;
            for (int lz = 0; lz < 16; lz++) {
                int zBase = yBase + (lz + 1) * SIDE;
                for (int lx = 0; lx < 16; lx++) {
                    IBlockState state = centerData.get(lx, ly, lz);
                    Block block = state.getBlock();
                    if (block == Blocks.AIR) {
                        continue;
                    }
                    if ((block.hasTileEntity(state) || (fallback != null && fallback.requiresMainThreadCapture(block)))
                            && state.getRenderType() == EnumBlockRenderType.MODEL) {
                        pos.setPos(baseX + lx, baseY + ly, baseZ + lz);
                        PreCapturedBlock captured = PreCapturedBlockCapture.captureOnClientThread(world, dispatcher, blockColors, state, pos);
                        if (captured != null) {
                            preCapturedBlocks.put(zBase + (lx + 1), captured);
                        }
                    }
                }
            }
        }
    }

    private void captureEdgesAndCorners(boolean hasSky, byte defaultSky, IBlockState air) {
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
                    boolean xBorder = (lx == -1 || lx == 16);
                    int borderAxes = (xBorder ? 1 : 0) + (yBorder ? 1 : 0) + (zBorder ? 1 : 0);
                    if (borderAxes < 2) {
                        if (!yBorder && !zBorder && lx >= 0 && lx < 16) {
                            lx = 15;
                        }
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
                    int nibIdx = inYZNib | inX;
                    byte[] blRaw = neighborBlData[sIdx];
                    byte[] slRaw = neighborSlData[sIdx];
                    if (ebs == null) {
                        blockStates[idx] = air;
                        tileEntityFlags[idx] = false;
                        blockLight[idx] = blRaw != null ? RawSectionSnapshot.readNibble(blRaw, nibIdx) : 0;
                        if (slRaw != null) {
                            skyLight[idx] = RawSectionSnapshot.readNibble(slRaw, nibIdx);
                        } else {
                            boolean aboveHeight = hasSky && wy >= c.getHeightValue(inX, inZ);
                            skyLight[idx] = aboveHeight ? (byte) 15 : (byte) 0;
                        }
                    } else {
                        if (ebs.isEmpty()) {
                            blockStates[idx] = air;
                            tileEntityFlags[idx] = false;
                        } else {
                            IBlockState state = ebs.getData().get(inX, inY, inZ);
                            blockStates[idx] = state;
                            tileEntityFlags[idx] = state.getBlock() != Blocks.AIR && state.getBlock().hasTileEntity(state);
                        }
                        if (blRaw != null) {
                            blockLight[idx] = RawSectionSnapshot.readNibble(blRaw, nibIdx);
                        } else {
                            NibbleArray blArr = ebs.getBlockLight();
                            blockLight[idx] = blArr != null ? (byte) blArr.get(inX, inY, inZ) : 0;
                        }
                        if (slRaw != null) {
                            skyLight[idx] = RawSectionSnapshot.readNibble(slRaw, nibIdx);
                        } else {
                            NibbleArray slArr = hasSky ? ebs.getSkyLight() : null;
                            skyLight[idx] = slArr != null ? (byte) slArr.get(inX, inY, inZ) : defaultSky;
                        }
                    }
                }
            }
        }
    }

    public void unpackIfNeeded() {
        if (!needsUnpack) {
            return;
        }
        needsUnpack = false;
        IBlockState air = Blocks.AIR.getDefaultState();

        if (!rawBiomesResolved) {
            for (int i = 0; i < AREA; i++) {
                int id = rawBiomeIds[i];
                Biome resolved = id >= 0 ? Biome.getBiomeForId(id) : null;
                biomes[i] = resolved != null ? resolved : Biomes.PLAINS;
            }
            rawBiomesResolved = true;
        }

        unpackCenterSection(rawSections[0], air);
        for (int faceSlot = 1; faceSlot <= 6; faceSlot++) {
            unpackFaceSection(faceSlot, rawSections[faceSlot], air);
        }

        if (!preCapturedBlocks.isEmpty()) {
            var it = preCapturedBlocks.int2ObjectEntrySet().fastIterator();
            while (it.hasNext()) {
                var entry = it.next();
                blockStates[entry.getIntKey()] = entry.getValue().actualState();
            }
        }
    }

    private void unpackCenterSection(RawSectionSnapshot snap, IBlockState air) {
        snap.preparePaletteTileEntityFlags();
        long[] longs = snap.rawLongs;
        int bits = snap.bits;
        boolean validStorage = snap.hasValidBitStorage();
        long maxVal = validStorage ? ((1L << bits) - 1L) : 0L;
        IBlockState[] pal = snap.paletteStates;
        boolean[] palTe = snap.paletteHasTe;
        int palLen = snap.paletteLen;
        boolean globalPal = snap.useGlobalPalette;
        boolean hasBl = snap.hasBlockLight;
        boolean hasSl = snap.hasSkyLight;
        byte[] blRaw = snap.rawBlockLight;
        byte[] slRaw = snap.rawSkyLight;
        byte defSky = this.defaultSky;

        for (int ly = 0; ly < 16; ly++) {
            int yBase = (ly + 1) * AREA;
            int yNib = ly << 8;
            for (int lz = 0; lz < 16; lz++) {
                int zBase = yBase + (lz + 1) * SIDE;
                int yzNib = yNib | (lz << 4);
                for (int lx = 0; lx < 16; lx++) {
                    int idx = zBase + (lx + 1);
                    if (!validStorage) {
                        blockStates[idx] = air;
                        tileEntityFlags[idx] = false;
                        continue;
                    }
                    int palId = RawSectionSnapshot.unpackBitValue(longs, bits, maxVal, yzNib | lx);
                    if (globalPal) {
                        IBlockState st = Block.BLOCK_STATE_IDS.getByValue(palId);
                        if (st == null) {
                            st = air;
                        }
                        blockStates[idx] = st;
                        tileEntityFlags[idx] = st.getBlock() != Blocks.AIR && st.getBlock().hasTileEntity(st);
                    } else if (palId >= 0 && palId < palLen && pal[palId] != null) {
                        blockStates[idx] = pal[palId];
                        tileEntityFlags[idx] = palTe[palId];
                    } else {
                        blockStates[idx] = air;
                        tileEntityFlags[idx] = false;
                    }
                }
                if (hasBl) {
                    int byteBase = yzNib >>> 1;
                    for (int p = 0; p < 8; p++) {
                        int b = blRaw[byteBase + p] & 0xFF;
                        int idx0 = zBase + (p << 1) + 1;
                        blockLight[idx0] = (byte) (b & 0xF);
                        blockLight[idx0 + 1] = (byte) (b >>> 4);
                    }
                } else {
                    for (int lx = 0; lx < 16; lx++) {
                        blockLight[zBase + lx + 1] = 0;
                    }
                }
                if (hasSl) {
                    int byteBase = yzNib >>> 1;
                    for (int p = 0; p < 8; p++) {
                        int b = slRaw[byteBase + p] & 0xFF;
                        int idx0 = zBase + (p << 1) + 1;
                        skyLight[idx0] = (byte) (b & 0xF);
                        skyLight[idx0 + 1] = (byte) (b >>> 4);
                    }
                } else {
                    for (int lx = 0; lx < 16; lx++) {
                        skyLight[zBase + lx + 1] = defSky;
                    }
                }
            }
        }
    }

    private void unpackFaceSection(int faceSlot, RawSectionSnapshot snap, IBlockState air) {
        if (snap.present && !snap.emptyBlocks) {
            snap.preparePaletteTileEntityFlags();
        }
        boolean chunkExists = faceChunkPresent[faceSlot];
        boolean hasSky = this.hasSkyLightFlag;
        byte defSky = this.defaultSky;

        switch (faceSlot) {
            case 1 -> {
                int wy = baseY - 1;
                boolean validY = wy >= 0;
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        unpackFaceCell(index(lx, -1, lz), snap, validY, wy < 0, chunkExists, lx, 15, lz,
                                hasSky, defSky, air, wy, centerHeightMap[(lz << 4) | lx]);
                    }
                }
            }
            case 2 -> {
                int wy = baseY + 16;
                boolean validY = wy < EngineConstants.WORLD_SECTIONS_Y * 16;
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        unpackFaceCell(index(lx, 16, lz), snap, validY, false, chunkExists, lx, 0, lz,
                                hasSky, defSky, air, wy, centerHeightMap[(lz << 4) | lx]);
                    }
                }
            }
            case 3 -> {
                for (int ly = 0; ly < 16; ly++) {
                    int wy = baseY + ly;
                    for (int lx = 0; lx < 16; lx++) {
                        unpackFaceCell(index(lx, ly, -1), snap, true, false, chunkExists, lx, ly, 15,
                                hasSky, defSky, air, wy, northEdgeHeights[lx]);
                    }
                }
            }
            case 4 -> {
                for (int ly = 0; ly < 16; ly++) {
                    int wy = baseY + ly;
                    for (int lx = 0; lx < 16; lx++) {
                        unpackFaceCell(index(lx, ly, 16), snap, true, false, chunkExists, lx, ly, 0,
                                hasSky, defSky, air, wy, southEdgeHeights[lx]);
                    }
                }
            }
            case 5 -> {
                for (int ly = 0; ly < 16; ly++) {
                    int wy = baseY + ly;
                    for (int lz = 0; lz < 16; lz++) {
                        unpackFaceCell(index(-1, ly, lz), snap, true, false, chunkExists, 15, ly, lz,
                                hasSky, defSky, air, wy, westEdgeHeights[lz]);
                    }
                }
            }
            case 6 -> {
                for (int ly = 0; ly < 16; ly++) {
                    int wy = baseY + ly;
                    for (int lz = 0; lz < 16; lz++) {
                        unpackFaceCell(index(16, ly, lz), snap, true, false, chunkExists, 0, ly, lz,
                                hasSky, defSky, air, wy, eastEdgeHeights[lz]);
                    }
                }
            }
            default -> {
            }
        }
    }

    private void unpackFaceCell(
            int idx,
            RawSectionSnapshot snap,
            boolean validY,
            boolean belowZero,
            boolean chunkExists,
            int inX, int inY, int inZ,
            boolean hasSky,
            byte defSky,
            IBlockState air,
            int wy,
            int colHeight
    ) {
        if (!validY) {
            blockStates[idx] = air;
            tileEntityFlags[idx] = false;
            blockLight[idx] = 0;
            skyLight[idx] = belowZero ? 0 : defSky;
            return;
        }
        if (!chunkExists) {
            blockStates[idx] = air;
            tileEntityFlags[idx] = false;
            blockLight[idx] = 0;
            skyLight[idx] = defSky;
            return;
        }
        if (!snap.present) {
            blockStates[idx] = air;
            tileEntityFlags[idx] = false;
            blockLight[idx] = 0;
            skyLight[idx] = (hasSky && wy >= colHeight) ? (byte) 15 : (byte) 0;
            return;
        }
        int cellIdx = (inY << 8) | (inZ << 4) | inX;
        if (snap.emptyBlocks || !snap.hasValidBitStorage()) {
            blockStates[idx] = air;
            tileEntityFlags[idx] = false;
        } else {
            long maxVal = (1L << snap.bits) - 1L;
            int palId = RawSectionSnapshot.unpackBitValue(snap.rawLongs, snap.bits, maxVal, cellIdx);
            if (snap.useGlobalPalette) {
                IBlockState st = Block.BLOCK_STATE_IDS.getByValue(palId);
                if (st == null) {
                    st = air;
                }
                blockStates[idx] = st;
                tileEntityFlags[idx] = st.getBlock() != Blocks.AIR && st.getBlock().hasTileEntity(st);
            } else if (palId >= 0 && palId < snap.paletteLen && snap.paletteStates[palId] != null) {
                blockStates[idx] = snap.paletteStates[palId];
                tileEntityFlags[idx] = snap.paletteHasTe[palId];
            } else {
                blockStates[idx] = air;
                tileEntityFlags[idx] = false;
            }
        }
        blockLight[idx] = snap.hasBlockLight ? RawSectionSnapshot.readNibble(snap.rawBlockLight, cellIdx) : 0;
        if (snap.hasSkyLight) {
            skyLight[idx] = RawSectionSnapshot.readNibble(snap.rawSkyLight, cellIdx);
        } else if (snap.emptyBlocks) {
            skyLight[idx] = (hasSky && wy >= colHeight) ? (byte) 15 : (byte) 0;
        } else {
            skyLight[idx] = defSky;
        }
    }

    boolean isPendingUnpackForTest() {
        return needsUnpack;
    }

    void populateRawCenterForTest(
            long[] backingLongs,
            int bits,
            IBlockState[] palette,
            boolean useGlobalPalette,
            byte[] blData,
            byte[] slData,
            int[] biomeIds,
            boolean hasSky
    ) {
        this.empty = false;
        this.populated = true;
        this.hasSkyLightFlag = hasSky;
        this.defaultSky = (byte) (hasSky ? 15 : 0);
        this.rawBiomesResolved = false;
        this.preCapturedBlocks.clear();
        this.prewarmedModels.clear();
        for (int i = 0; i < rawSections.length; i++) {
            rawSections[i].clearReferences();
            faceChunkPresent[i] = false;
        }
        rawSections[0].populateForTest(backingLongs, bits, palette, useGlobalPalette, blData, slData, hasSky);
        if (biomeIds != null && biomeIds.length == AREA) {
            System.arraycopy(biomeIds, 0, this.rawBiomeIds, 0, AREA);
        } else {
            Arrays.fill(this.rawBiomeIds, -1);
        }
        this.needsUnpack = true;
    }
}
