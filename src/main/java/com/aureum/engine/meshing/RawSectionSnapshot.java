package com.aureum.engine.meshing;

import com.aureum.mixin.client.BlockStateContainerAccessor;
import com.aureum.mixin.client.BlockStatePaletteHashMapAccessor;
import com.aureum.mixin.client.BlockStatePaletteLinearAccessor;
import com.aureum.mixin.client.IntIdentityHashBiMapAccessor;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.BitArray;
import net.minecraft.util.IntIdentityHashBiMap;
import net.minecraft.world.chunk.BlockStateContainer;
import net.minecraft.world.chunk.BlockStatePaletteRegistry;
import net.minecraft.world.chunk.IBlockStatePalette;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import java.util.Arrays;

final class RawSectionSnapshot {
    boolean present;
    boolean emptyBlocks;
    boolean useGlobalPalette;
    int bits;
    long[] rawLongs = new long[256];
    int rawLongLen;
    IBlockState[] paletteStates = new IBlockState[256];
    boolean[] paletteHasTe = new boolean[256];
    int paletteLen;
    boolean hasBlockLight;
    final byte[] rawBlockLight = new byte[2048];
    boolean hasSkyLight;
    final byte[] rawSkyLight = new byte[2048];

    void clearReferences() {
        if (paletteStates.length > 512) {
            paletteStates = new IBlockState[256];
            paletteHasTe = new boolean[256];
            paletteLen = 0;
        } else if (paletteLen > 0) {
            Arrays.fill(paletteStates, 0, Math.min(paletteLen, paletteStates.length), null);
            paletteLen = 0;
        }
        if (rawLongs.length > 512) {
            rawLongs = new long[256];
        }
        present = false;
        emptyBlocks = true;
        useGlobalPalette = false;
        rawLongLen = 0;
        hasBlockLight = false;
        hasSkyLight = false;
    }

    void preparePaletteTileEntityFlags() {
        if (useGlobalPalette) {
            return;
        }
        for (int i = 0; i < paletteLen; i++) {
            IBlockState st = paletteStates[i];
            paletteHasTe[i] = st != null && st.getBlock() != Blocks.AIR && st.getBlock().hasTileEntity(st);
        }
    }

    boolean hasValidBitStorage() {
        if (bits <= 0 || bits > 32) {
            return false;
        }
        int expectedLongs = (4096 * bits + 63) >>> 6;
        return rawLongLen >= expectedLongs && rawLongs.length >= expectedLongs;
    }

    static boolean isSupportedBitArrayStorage(BitArray storage, int bits) {
        if (storage == null || storage.getClass() != BitArray.class || bits <= 0 || bits > 32) {
            return false;
        }
        long[] backing = storage.getBackingLongArray();
        int expectedLongs = (4096 * bits + 63) >>> 6;
        return backing != null && backing.length >= expectedLongs;
    }

    void snapshotEmptyLightOnly(byte[] blRaw, byte[] slRaw, boolean hasSky) {
        present = true;
        emptyBlocks = true;
        useGlobalPalette = false;
        paletteLen = 0;
        rawLongLen = 0;
        if (blRaw != null && blRaw.length == 2048) {
            System.arraycopy(blRaw, 0, rawBlockLight, 0, 2048);
            hasBlockLight = true;
        } else {
            hasBlockLight = false;
        }
        if (hasSky && slRaw != null && slRaw.length == 2048) {
            System.arraycopy(slRaw, 0, rawSkyLight, 0, 2048);
            hasSkyLight = true;
        } else {
            hasSkyLight = false;
        }
    }

    boolean snapshotFrom(
            ExtendedBlockStorage ebs,
            byte[] blRaw,
            byte[] slRaw,
            boolean hasSky
    ) {
        present = true;
        emptyBlocks = ebs.isEmpty();
        if (!emptyBlocks) {
            BlockStateContainer data = ebs.getData();
            if (!(data instanceof BlockStateContainerAccessor acc)) {
                return false;
            }
            BitArray storage = acc.aureum$getStorage();
            IBlockStatePalette palette = acc.aureum$getPalette();
            int b = acc.aureum$getBits();
            if (palette == null || !isSupportedBitArrayStorage(storage, b)) {
                return false;
            }
            long[] backing = storage.getBackingLongArray();
            if (rawLongs.length < backing.length) {
                rawLongs = new long[backing.length];
            }
            System.arraycopy(backing, 0, rawLongs, 0, backing.length);
            rawLongLen = backing.length;
            bits = b;

            if (palette instanceof BlockStatePaletteLinearAccessor lin) {
                IBlockState[] states = lin.aureum$getStates();
                int len = Math.min(lin.aureum$getArraySize(), states != null ? states.length : 0);
                if (paletteStates.length < len) {
                    paletteStates = new IBlockState[len];
                    paletteHasTe = new boolean[len];
                }
                if (len > 0) {
                    System.arraycopy(states, 0, paletteStates, 0, len);
                }
                paletteLen = len;
                useGlobalPalette = false;
            } else if (palette instanceof BlockStatePaletteHashMapAccessor mapAcc) {
                IntIdentityHashBiMap<IBlockState> biMap = mapAcc.aureum$getStatePaletteMap();
                if (!(biMap instanceof IntIdentityHashBiMapAccessor biAcc)) {
                    return false;
                }
                Object[] byId = biAcc.aureum$getById();
                int len = byId != null ? byId.length : 0;
                if (paletteStates.length < len) {
                    paletteStates = new IBlockState[len];
                    paletteHasTe = new boolean[len];
                }
                for (int i = 0; i < len; i++) {
                    Object obj = byId[i];
                    paletteStates[i] = (obj instanceof IBlockState st) ? st : null;
                }
                paletteLen = len;
                useGlobalPalette = false;
            } else if (palette instanceof BlockStatePaletteRegistry) {
                paletteLen = 0;
                useGlobalPalette = true;
            } else {
                return false;
            }
        } else {
            paletteLen = 0;
            rawLongLen = 0;
            useGlobalPalette = false;
        }

        if (blRaw != null && blRaw.length == 2048) {
            System.arraycopy(blRaw, 0, rawBlockLight, 0, 2048);
            hasBlockLight = true;
        } else {
            NibbleArray blArr = ebs.getBlockLight();
            byte[] arr = blArr != null ? blArr.getData() : null;
            if (arr != null && arr.length == 2048) {
                System.arraycopy(arr, 0, rawBlockLight, 0, 2048);
                hasBlockLight = true;
            } else {
                hasBlockLight = false;
            }
        }

        if (hasSky) {
            if (slRaw != null && slRaw.length == 2048) {
                System.arraycopy(slRaw, 0, rawSkyLight, 0, 2048);
                hasSkyLight = true;
            } else {
                NibbleArray slArr = ebs.getSkyLight();
                byte[] arr = slArr != null ? slArr.getData() : null;
                if (arr != null && arr.length == 2048) {
                    System.arraycopy(arr, 0, rawSkyLight, 0, 2048);
                    hasSkyLight = true;
                } else {
                    hasSkyLight = false;
                }
            }
        } else {
            hasSkyLight = false;
        }
        return true;
    }

    void populateForTest(
            long[] backingLongs,
            int bitsPerEntry,
            IBlockState[] palette,
            boolean globalPalette,
            byte[] blData,
            byte[] slData,
            boolean hasSky
    ) {
        present = true;
        emptyBlocks = false;
        useGlobalPalette = globalPalette;
        bits = bitsPerEntry;
        if (backingLongs != null) {
            if (rawLongs.length < backingLongs.length) {
                rawLongs = new long[backingLongs.length];
            }
            System.arraycopy(backingLongs, 0, rawLongs, 0, backingLongs.length);
            rawLongLen = backingLongs.length;
        } else {
            rawLongLen = 0;
        }
        if (!globalPalette && palette != null) {
            if (paletteStates.length < palette.length) {
                paletteStates = new IBlockState[palette.length];
                paletteHasTe = new boolean[palette.length];
            }
            System.arraycopy(palette, 0, paletteStates, 0, palette.length);
            paletteLen = palette.length;
        } else {
            paletteLen = 0;
        }
        if (blData != null && blData.length == 2048) {
            System.arraycopy(blData, 0, rawBlockLight, 0, 2048);
            hasBlockLight = true;
        } else {
            hasBlockLight = false;
        }
        if (hasSky && slData != null && slData.length == 2048) {
            System.arraycopy(slData, 0, rawSkyLight, 0, 2048);
            hasSkyLight = true;
        } else {
            hasSkyLight = false;
        }
    }

    static int unpackBitValue(long[] longs, int bitsPerEntry, long maxEntryValue, int index) {
        if (longs == null || bitsPerEntry <= 0 || bitsPerEntry > 32 || index < 0) {
            return 0;
        }
        long bitIndex = (long) index * (long) bitsPerEntry;
        long startLong = bitIndex >>> 6;
        long endLong = (bitIndex + (long) bitsPerEntry - 1L) >>> 6;
        if (endLong >= longs.length) {
            return 0;
        }
        int startIdx = (int) startLong;
        int endIdx = (int) endLong;
        int startOffset = (int) (bitIndex & 63L);
        if (startIdx == endIdx) {
            return (int) ((longs[startIdx] >>> startOffset) & maxEntryValue);
        }
        int endOffset = 64 - startOffset;
        return (int) (((longs[startIdx] >>> startOffset) | (longs[endIdx] << endOffset)) & maxEntryValue);
    }

    static byte readNibble(byte[] data, int index) {
        if (data == null || index < 0) {
            return 0;
        }
        int byteIndex = index >>> 1;
        if (byteIndex >= data.length) {
            return 0;
        }
        int b = data[byteIndex] & 0xFF;
        return (byte) ((index & 1) == 0 ? (b & 0xF) : (b >>> 4));
    }
}
