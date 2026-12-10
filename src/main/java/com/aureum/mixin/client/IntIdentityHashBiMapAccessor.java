package com.aureum.mixin.client;

import net.minecraft.util.IntIdentityHashBiMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(IntIdentityHashBiMap.class)
public interface IntIdentityHashBiMapAccessor {
    @Accessor("byId")
    Object[] aureum$getById();

    @Accessor("mapSize")
    int aureum$getMapSize();
}
