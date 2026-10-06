package com.aureum.features.ctm;

import com.aureum.config.AureumConfig;
import com.aureum.engine.meshing.WorldSlice;
import net.minecraft.block.Block;
import net.minecraft.block.BlockBush;
import net.minecraft.block.BlockDirt;
import net.minecraft.block.BlockFence;
import net.minecraft.block.BlockGrass;
import net.minecraft.block.BlockLever;
import net.minecraft.block.BlockMycelium;
import net.minecraft.block.BlockPane;
import net.minecraft.block.BlockRedstoneTorch;
import net.minecraft.block.BlockTorch;
import net.minecraft.block.BlockWall;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.EnumFacing;

public final class BetterGrassSnowEvaluator {
    private BetterGrassSnowEvaluator() {
    }

    public static IBlockState resolveBetterGrassOverride(
            WorldSlice slice,
            IBlockState state,
            int lx, int ly, int lz,
            EnumFacing face,
            AureumConfig.BetterGrassMode mode
    ) {
        if (mode == null || mode == AureumConfig.BetterGrassMode.OFF || face == null || face.getAxis().isVertical()) {
            return null;
        }
        Block block = state.getBlock();
        boolean isGrass = block instanceof BlockGrass;
        boolean isMycelium = block instanceof BlockMycelium;
        boolean isPodzol = block == Blocks.DIRT && state.getValue(BlockDirt.VARIANT) == BlockDirt.DirtType.PODZOL;
        if (!isGrass && !isMycelium && !isPodzol) {
            return null;
        }

        boolean selfSnowy = isSnowAbove(slice, lx, ly, lz);
        if (mode == AureumConfig.BetterGrassMode.FAST) {
            return selfSnowy ? Blocks.SNOW.getDefaultState() : state;
        }

        int nx = lx + face.getXOffset();
        int ny = ly - 1;
        int nz = lz + face.getZOffset();
        if (!WorldSlice.inBounds(nx, ny, nz)) {
            return null;
        }
        IBlockState diagDown = slice.getBlockStateRaw(WorldSlice.index(nx, ny, nz));
        if (diagDown == null) {
            return null;
        }
        if (selfSnowy && isSnowyNeighbor(slice, nx, ny, nz, diagDown)) {
            return Blocks.SNOW.getDefaultState();
        }
        if (isSameGrassType(state, diagDown)) {
            return state;
        }
        return null;
    }

    public static boolean shouldRenderBetterSnow(
            WorldSlice slice,
            IBlockState state,
            int lx, int ly, int lz,
            boolean enabled
    ) {
        if (!enabled || state == null) {
            return false;
        }
        Block block = state.getBlock();
        if (!isBetterSnowEligible(block)) {
            return false;
        }
        if (!WorldSlice.inBounds(lx, ly - 1, lz)) {
            return false;
        }
        IBlockState below = slice.getBlockStateRaw(WorldSlice.index(lx, ly - 1, lz));
        if (below == null || !below.isOpaqueCube() || !below.isFullCube()) {
            return false;
        }
        return isSnowBlock(slice, lx + 1, ly, lz)
                || isSnowBlock(slice, lx - 1, ly, lz)
                || isSnowBlock(slice, lx, ly, lz + 1)
                || isSnowBlock(slice, lx, ly, lz - 1);
    }

    public static boolean isBetterSnowEligible(Block block) {
        return block instanceof BlockBush
                || block instanceof BlockFence
                || block instanceof BlockWall
                || block instanceof BlockPane
                || block instanceof BlockTorch
                || block instanceof BlockRedstoneTorch
                || block instanceof BlockLever;
    }

    private static boolean isSnowAbove(WorldSlice slice, int lx, int ly, int lz) {
        if (ly + 1 > 16) {
            return false;
        }
        IBlockState above = slice.getBlockStateRaw(WorldSlice.index(lx, ly + 1, lz));
        return above != null && (above.getBlock() == Blocks.SNOW_LAYER || above.getBlock() == Blocks.SNOW);
    }

    private static boolean isSnowyNeighbor(WorldSlice slice, int nx, int ny, int nz, IBlockState diagDown) {
        if (diagDown.getBlock() == Blocks.SNOW || diagDown.getBlock() == Blocks.SNOW_LAYER) {
            return true;
        }
        return isSnowAbove(slice, nx, ny, nz);
    }

    private static boolean isSnowBlock(WorldSlice slice, int lx, int ly, int lz) {
        if (!WorldSlice.inBounds(lx, ly, lz)) {
            return false;
        }
        IBlockState st = slice.getBlockStateRaw(WorldSlice.index(lx, ly, lz));
        return st != null && (st.getBlock() == Blocks.SNOW_LAYER || st.getBlock() == Blocks.SNOW);
    }

    private static boolean isSameGrassType(IBlockState a, IBlockState b) {
        if (a.getBlock() != b.getBlock()) {
            return false;
        }
        if (a.getBlock() == Blocks.DIRT) {
            return a.getValue(BlockDirt.VARIANT) == b.getValue(BlockDirt.VARIANT);
        }
        return true;
    }
}
