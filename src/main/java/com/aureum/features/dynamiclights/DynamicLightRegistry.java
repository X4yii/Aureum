package com.aureum.features.dynamiclights;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityTNTPrimed;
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
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.ToIntFunction;

public final class DynamicLightRegistry {
    private static final ToIntFunction<Entity> NO_LIGHT = e -> 0;
    private static final Map<Class<? extends Entity>, ToIntFunction<Entity>> ENTITY_PROVIDERS = new ConcurrentHashMap<>();
    private static volatile ClassValue<ToIntFunction<Entity>> resolvedEntityProviders = createEntityClassValue();

    private static final IdentityHashMap<Item, Integer> STATIC_ITEM_LIGHTS = new IdentityHashMap<>(16);
    private static final AtomicLong STATIC_REGISTRATION_VERSION = new AtomicLong(0L);
    private static final Map<Item, Int2IntOpenHashMap> ITEM_LIGHT_CACHE = new ConcurrentHashMap<>(64);
    private static final java.util.Set<Item> NO_FLUID_CAP_ITEMS = ConcurrentHashMap.newKeySet(128);
    private static volatile boolean defaultsRegistered = false;

    static {
        registerEntityProvider(EntityBlaze.class, e -> 10);
        registerEntityProvider(EntityMagmaCube.class, e -> 8);
        registerEntityProvider(EntityTNTPrimed.class, e -> 10);
        registerEntityProvider(EntityCreeper.class, e -> ((EntityCreeper) e).getCreeperState() > 0 ? 8 : 0);
        registerEntityProvider(net.minecraft.entity.projectile.EntityFireball.class, e -> 15);
        registerEntityProvider(net.minecraft.entity.item.EntityFireworkRocket.class, e -> 10);
        registerEntityProvider(net.minecraft.entity.projectile.EntitySpectralArrow.class, e -> 10);
        registerEntityProvider(net.minecraft.entity.projectile.EntityShulkerBullet.class, e -> 8);
        registerEntityProvider(net.minecraft.entity.monster.EntityEnderman.class, e -> {
            var held = e.getHeldBlockState();
            return held != null ? Math.max(0, Math.min(15, held.getLightValue())) : 0;
        });
        registerEntityProvider(net.minecraft.entity.item.EntityFallingBlock.class, e -> {
            var blockState = e.getBlock();
            return blockState != null ? Math.max(0, Math.min(15, blockState.getLightValue())) : 0;
        });
    }

    private static ClassValue<ToIntFunction<Entity>> createEntityClassValue() {
        return new ClassValue<>() {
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
            resolvedEntityProviders = createEntityClassValue();
        }
    }

    public static void registerItemLight(Item item, int lightLevel) {
        if (item != null) {
            synchronized (STATIC_ITEM_LIGHTS) {
                STATIC_ITEM_LIGHTS.put(item, Math.max(0, Math.min(15, lightLevel)));
                STATIC_REGISTRATION_VERSION.incrementAndGet();
                ITEM_LIGHT_CACHE.remove(item);
            }
        }
    }

    public static int getEntityLightLevel(Entity entity) {
        return getEntityLightLevel(entity, false);
    }

    public static int getEntityLightLevel(Entity entity, boolean submergedInLiquid) {
        if (entity == null) {
            return 0;
        }
        int level = entity.isBurning() ? 15 : 0;

        if (entity instanceof EntityLivingBase living) {
            level = Math.max(level, getHeldItemLight(living.getHeldItemMainhand(), submergedInLiquid));
            level = Math.max(level, getHeldItemLight(living.getHeldItemOffhand(), submergedInLiquid));
        } else if (entity instanceof EntityItem itemEntity) {
            level = Math.max(level, getHeldItemLight(itemEntity.getItem(), submergedInLiquid));
        }

        ToIntFunction<Entity> provider = resolvedEntityProviders.get(entity.getClass());
        if (provider != NO_LIGHT) {
            level = Math.max(level, provider.applyAsInt(entity));
        }
        return level;
    }

    private static int getHeldItemLight(ItemStack stack, boolean submerged) {
        if (stack == null || stack.isEmpty()) {
            return 0;
        }
        if (submerged && isExtinguishedInLiquid(stack.getItem())) {
            return 0;
        }
        return getItemLightLevel(stack);
    }

    public static boolean isExtinguishedInLiquid(Item item) {
        if (item == null) {
            return false;
        }
        if (item == Items.BLAZE_ROD || item == Items.BLAZE_POWDER) {
            return true;
        }
        if (item instanceof ItemBlock ib) {
            Block b = ib.getBlock();
            if (b == null) {
                return false;
            }
            return b == net.minecraft.init.Blocks.TORCH
                    || b == net.minecraft.init.Blocks.REDSTONE_TORCH
                    || b == net.minecraft.init.Blocks.LIT_PUMPKIN;
        }
        return false;
    }

    public static int getItemLightLevel(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return 0;
        }
        ensureItemDefaults();
        Item item = stack.getItem();
        boolean checkFluid = !(item instanceof ItemBlock)
                && !(item instanceof net.minecraft.item.ItemSword)
                && !(item instanceof net.minecraft.item.ItemTool)
                && !(item instanceof net.minecraft.item.ItemBow)
                && !(item instanceof net.minecraft.item.ItemArmor)
                && !NO_FLUID_CAP_ITEMS.contains(item);
        if (!checkFluid) {
            return lookupOrComputeStaticItemLight(stack, item);
        }
        boolean hasFluidCap;
        try {
            hasFluidCap = stack.hasCapability(CapabilityFluidHandler.FLUID_HANDLER_ITEM_CAPABILITY, null);
        } catch (Throwable ignored) {
            return lookupOrComputeStaticItemLight(stack, item);
        }
        if (!hasFluidCap) {
            if (!stack.hasTagCompound()) {
                NO_FLUID_CAP_ITEMS.add(item);
            }
            return lookupOrComputeStaticItemLight(stack, item);
        }
        return computeItemLightLevel(stack, item, true);
    }

    private static int lookupOrComputeStaticItemLight(ItemStack stack, Item item) {
        int meta = item.isDamageable() ? 0 : stack.getMetadata();
        Int2IntOpenHashMap byMeta = ITEM_LIGHT_CACHE.get(item);
        if (byMeta != null) {
            synchronized (byMeta) {
                int cached = byMeta.getOrDefault(meta, -1);
                if (cached >= 0) {
                    return cached;
                }
            }
        }
        long versionBefore = STATIC_REGISTRATION_VERSION.get();
        int computed = computeItemLightLevel(stack, item, false);
        synchronized (STATIC_ITEM_LIGHTS) {
            if (STATIC_REGISTRATION_VERSION.get() == versionBefore) {
                Int2IntOpenHashMap map = ITEM_LIGHT_CACHE.computeIfAbsent(item, k -> new Int2IntOpenHashMap(4));
                synchronized (map) {
                    map.put(meta, computed);
                }
            }
        }
        return computed;
    }

    @SuppressWarnings("deprecation")
    private static int computeItemLightLevel(ItemStack stack, Item item, boolean hasFluidCap) {
        if (hasFluidCap) {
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
        if (item instanceof ItemBlock itemBlock) {
            Block block = itemBlock.getBlock();
            if (block != null) {
                try {
                    int blockMeta = itemBlock.getMetadata(stack.getMetadata());
                    return Math.max(0, Math.min(15, block.getStateFromMeta(blockMeta).getLightValue()));
                } catch (RuntimeException ignored) {
                    return Math.max(0, Math.min(15, block.getDefaultState().getLightValue()));
                }
            }
        }
        return 0;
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
