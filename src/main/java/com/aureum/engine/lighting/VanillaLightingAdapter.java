package com.aureum.engine.lighting;

import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

public final class VanillaLightingAdapter implements LightingEngineBridge {
    public static final VanillaLightingAdapter INSTANCE = new VanillaLightingAdapter();

    private VanillaLightingAdapter() {
    }

    @Override
    public String name() {
        return "Vanilla";
    }

    @Override
    public String statusSummary() {
        return "Vanilla";
    }

    @Override
    public boolean handlesClientRelight() {
        return false;
    }

    @Override
    public byte[] resolveSectionLightData(
            Chunk chunk,
            ExtendedBlockStorage storage,
            int sectionY,
            EnumSkyBlock type,
            boolean hasSky
    ) {
        if (storage == null) {
            return null;
        }
        NibbleArray array;
        if (type == EnumSkyBlock.SKY) {
            array = hasSky ? storage.getSkyLight() : null;
        } else {
            array = storage.getBlockLight();
        }
        byte[] raw = array != null ? array.getData() : null;
        return raw != null && raw.length == 2048 ? raw : null;
    }
}
