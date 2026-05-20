package com.aureum.features.dynamiclights;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityTNTPrimed;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.monster.EntityBlaze;
import net.minecraft.entity.monster.EntityCreeper;
import net.minecraft.entity.monster.EntityMagmaCube;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidUtil;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.ToIntFunction;

/**
 * Extensible registry for entity and item dynamic light levels (OCP).
 * Resolves entity class hierarchies via ClassValue so modded subclasses inherit light providers automatically.
 */
public final class DynamicLightRegistry {
    private static final ToIntFunction<Entity> NO_LIGHT = e -> 0;
    private static final Map<Class<? extends Entity>, ToIntFunction<Entity>> ENTITY_PROVIDERS = new ConcurrentHashMap<>();
    private static final ClassValue<ToIntFunction<Entity>> RESOLVED_ENTITY_PROVIDERS = new ClassValue<>() {
        @Override
        protected ToIntFunction<Entity> computeValue(Class<?> type) {
            Class<?> cur = type;
            while (cur != null && Entity.class.isAssignableFrom(cur)) {
                ToIntFunction<Entity> direct = ENTITY_PROVIDERS.get(cur);
                if (direct != null) {
                    return direct;
                }
                cur = cur.getSuperclass();
            }
            return NO_LIGHT;
        }
    };

    private static final IdentityHashMap<Item, Integer> STATIC_ITEM_LIGHTS = new IdentityHashMap<>(16);
    private static final IdentityHashMap<Item, Int2IntOpenHashMap> ITEM_LIGHT_CACHE = new IdentityHashMap<>(64);
    private static volatile boolean defaultsRegistered = false;

    static {
        registerEntityProvider(EntityBlaze.class, e -> 10);
        registerEntityProvider(EntityMagmaCube.class, e -> 8);
        registerEntityProvider(EntityTNTPrimed.class, e -> 10);
        registerEntityProvider(EntityCreeper.class, e -> ((EntityCreeper) e).getCreeperState() > 0 ? 8 : 0);
        registerEntityProvider(EntityXPOrb.class, e -> 4);
    }

    private static void ensureItemDefaults() {
        if (!defaultsRegistered) {
            synchronized (STATIC_ITEM_LIGHTS) {
                if (!defaultsRegistered) {
                    registerItemLight(Items.LAVA_BUCKET, 15);
                    registerItemLight(Items.BLAZE_ROD, 10);
                    registerItemLight(Items.BLAZE_POWDER, 10);
                    registerItemLight(Items.GLOWSTONE_DUST, 8);
                    registerItemLight(Items.PRISMARINE_CRYSTALS, 8);
                    registerItemLight(Items.NETHER_STAR, 8);
                    defaultsRegistered = true;
                }
            }
        }
    }

    private DynamicLightRegistry() {
    }

    public static <T extends Entity> void registerEntityProvider(Class<T> entityClass, ToIntFunction<T> provider) {
        if (entityClass != null && provider != null) {
            ENTITY_PROVIDERS.put(entityClass, e -> provider.applyAsInt(entityClass.cast(e)));
            RESOLVED_ENTITY_PROVIDERS.remove(entityClass);
        }
    }

    public static void registerItemLight(Item item, int lightLevel) {
        if (item != null) {
            synchronized (STATIC_ITEM_LIGHTS) {
                STATIC_ITEM_LIGHTS.put(item, Math.max(0, Math.min(15, lightLevel)));
            }
        }
    }

    public static int getEntityLightLevel(Entity entity) {
        int level = entity.isBurning() ? 15 : 0;

        if (entity instanceof EntityLivingBase living) {
            level = Math.max(level, getItemLightLevel(living.getHeldItemMainhand()));
            level = Math.max(level, getItemLightLevel(living.getHeldItemOffhand()));
        } else if (entity instanceof EntityItem itemEntity) {
            level = Math.max(level, getItemLightLevel(itemEntity.getItem()));
        }

        ToIntFunction<Entity> provider = RESOLVED_ENTITY_PROVIDERS.get(entity.getClass());
        if (provider != NO_LIGHT) {
            level = Math.max(level, provider.applyAsInt(entity));
        }
        return level;
    }

    public static boolean hasEntityLightProvider(Class<?> entityClass) {
        return entityClass != null && RESOLVED_ENTITY_PROVIDERS.get(entityClass) != NO_LIGHT;
    }

    @SuppressWarnings("deprecation")
    public static int getItemLightLevel(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return 0;
        }
        ensureItemDefaults();
        Item item = stack.getItem();
        if (!stack.hasTagCompound()) {
            int meta = stack.getMetadata();
            synchronized (ITEM_LIGHT_CACHE) {
                Int2IntOpenHashMap byMeta = ITEM_LIGHT_CACHE.get(item);
                if (byMeta != null && byMeta.containsKey(meta)) {
                    return byMeta.get(meta);
                }
            }
            int computed = computeItemLightLevel(stack, item);
            synchronized (ITEM_LIGHT_CACHE) {
                Int2IntOpenHashMap byMeta = ITEM_LIGHT_CACHE.computeIfAbsent(item, k -> new Int2IntOpenHashMap(4));
                byMeta.put(meta, computed);
            }
            return computed;
        }
        if (stack.hasCapability(CapabilityFluidHandler.FLUID_HANDLER_ITEM_CAPABILITY, null)) {
            int fluidLum = getFluidLuminosity(stack);
            if (fluidLum > 0) {
                return fluidLum;
            }
        }
        Integer staticLum;
        synchronized (STATIC_ITEM_LIGHTS) {
            staticLum = STATIC_ITEM_LIGHTS.get(item);
        }
        if (staticLum != null) {
            return staticLum;
        }
        if (item instanceof ItemBlock itemBlock && itemBlock.getBlock() != null) {
            return itemBlock.getBlock().getStateFromMeta(stack.getMetadata()).getLightValue();
        }
        return 0;
    }

    @SuppressWarnings("deprecation")
    private static int computeItemLightLevel(ItemStack stack, Item item) {
        if (item instanceof ItemBlock itemBlock) {
            Block block = itemBlock.getBlock();
            if (block != null) {
                return block.getStateFromMeta(stack.getMetadata()).getLightValue();
            }
        }
        int fluidLum = getFluidLuminosity(stack);
        if (fluidLum > 0) {
            return fluidLum;
        }
        synchronized (STATIC_ITEM_LIGHTS) {
            Integer staticLum = STATIC_ITEM_LIGHTS.get(item);
            return staticLum != null ? staticLum : 0;
        }
    }

    private static int getFluidLuminosity(ItemStack stack) {
        try {
            FluidStack fluid = FluidUtil.getFluidContained(stack);
            if (fluid != null && fluid.getFluid() != null) {
                int lum = fluid.getFluid().getLuminosity(fluid);
                if (lum > 0) {
                    return Math.min(15, lum);
                }
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }
}
