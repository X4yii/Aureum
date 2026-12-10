package com.aureum.engine.lighting;

import net.minecraft.block.state.IBlockState;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import java.util.Arrays;

public interface LightingEngineBridge {
    byte[] FULL_LIGHT_BYTES = createFilledNibbleBytes((byte) 0xFF);
    byte[] ZERO_LIGHT_BYTES = new byte[2048];

    private static byte[] createFilledNibbleBytes(byte value) {
        byte[] data = new byte[2048];
        Arrays.fill(data, value);
        return data;
    }

    String name();

    String statusSummary();

    boolean handlesClientRelight();

    byte[] resolveSectionLightData(
            Chunk chunk,
            ExtendedBlockStorage storage,
            int sectionY,
            EnumSkyBlock type,
            boolean hasSky
    );

    default boolean hasDirectionalLighting() {
        return false;
    }

    default boolean useDirectionalNeighborBrightness(
            IBlockState state,
            EnumFacing facing,
            IBlockAccess access,
            BlockPos pos
    ) {
        return state != null && state.useNeighborBrightness();
    }

    default int getDirectionalLightOpacity(
            IBlockState state,
            EnumFacing facing,
            IBlockAccess access,
            BlockPos pos
    ) {
        return state != null ? state.getLightOpacity(access, pos) : 0;
    }

    default boolean blocksNeighborCavityLight(
            IBlockState neighborState,
            IBlockAccess access,
            BlockPos neighborPos,
            EnumFacing towardSelf
    ) {
        return false;
    }

    default int ambientOcclusionEmission(int lightValue) {
        return Math.max(0, Math.min(15, lightValue));
    }

    default boolean hasSmoothLightOcclusion() {
        return false;
    }

    default int hiddenSmoothLightSamples(
            IBlockAccess access,
            int worldX,
            int worldY,
            int worldZ,
            EnumFacing normal,
            int cornerIndex,
            int emissiveMask,
            BlockPos.MutableBlockPos scratch
    ) {
        return 0;
    }

    default int limitSmoothLight(int sample, int center) {
        return sample;
    }

    default int sampleDynamicBlockLight(World world, int worldX, int worldY, int worldZ) {
        return 0;
    }

    default boolean isExternalDynamicLightingActive() {
        return false;
    }

    default boolean isColoredLightingActive() {
        return false;
    }

    default MeshLightContext beginMeshScope(World world, int baseX, int baseY, int baseZ) {
        return MeshLightContext.NO_OP;
    }

    default void flushLightingOnDemand(World world, int baseX, int baseY, int baseZ) {
    }
}
