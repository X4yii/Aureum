package com.aureum.mixin.client;

import net.minecraft.util.BitArray;
import net.minecraft.world.chunk.BlockStateContainer;
import net.minecraft.world.chunk.IBlockStatePalette;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(BlockStateContainer.class)
public interface BlockStateContainerAccessor {
    @Accessor("storage")
    BitArray aureum$getStorage();

    @Accessor("palette")
    IBlockStatePalette aureum$getPalette();

    @Accessor("bits")
    int aureum$getBits();
}
