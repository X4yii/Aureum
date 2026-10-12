package com.aureum.features.entitymodels.random;

import com.aureum.features.common.OptiFineParserUtils;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;

import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

public final class RandomEntityRule {
    public final int[] skins;
    public final int[] weights;
    public final int totalWeight;
    public final Set<String> biomes;
    public final int minHeight;
    public final int maxHeight;
    public final int[][] heightRanges;
    public final Pattern namePattern;
    public final Boolean baby;
    public final int moonPhaseMask;
    public final int minDayTime;
    public final int maxDayTime;
    public final int[][] dayTimeRanges;
    public final int weatherMask;
    public final float minHealth;
    public final float maxHealth;
    public final float[][] healthRanges;
    public final boolean healthPercent;

    public RandomEntityRule(
            int[] skins,
            int[] weights,
            Set<String> biomes,
            int minHeight,
            int maxHeight,
            Pattern namePattern,
            Boolean baby,
            int moonPhaseMask,
            int minDayTime,
            int maxDayTime,
            int weatherMask,
            float minHealth,
            float maxHealth
    ) {
        this(skins, weights, biomes, minHeight, maxHeight, null, namePattern, baby,
                moonPhaseMask, minDayTime, maxDayTime, null, weatherMask, minHealth, maxHealth, null, false);
    }

    public RandomEntityRule(
            int[] skins,
            int[] weights,
            Set<String> biomes,
            int minHeight,
            int maxHeight,
            int[][] heightRanges,
            Pattern namePattern,
            Boolean baby,
            int moonPhaseMask,
            int minDayTime,
            int maxDayTime,
            int weatherMask,
            float minHealth,
            float maxHealth,
            boolean healthPercent
    ) {
        this(skins, weights, biomes, minHeight, maxHeight, heightRanges, namePattern, baby,
                moonPhaseMask, minDayTime, maxDayTime, null, weatherMask, minHealth, maxHealth, null, healthPercent);
    }

    public RandomEntityRule(
            int[] skins,
            int[] weights,
            Set<String> biomes,
            int minHeight,
            int maxHeight,
            int[][] heightRanges,
            Pattern namePattern,
            Boolean baby,
            int moonPhaseMask,
            int minDayTime,
            int maxDayTime,
            int[][] dayTimeRanges,
            int weatherMask,
            float minHealth,
            float maxHealth,
            float[][] healthRanges,
            boolean healthPercent
    ) {
        this.skins = skins != null ? skins : new int[0];
        this.weights = weights;
        int sum = 0;
        if (weights != null) {
            for (int w : weights) {
                sum += Math.max(0, w);
            }
        }
        this.totalWeight = sum;
        this.biomes = biomes != null ? Collections.unmodifiableSet(biomes) : Collections.emptySet();
        this.minHeight = minHeight;
        this.maxHeight = maxHeight;
        this.heightRanges = heightRanges;
        this.namePattern = namePattern;
        this.baby = baby;
        this.moonPhaseMask = moonPhaseMask;
        this.minDayTime = minDayTime;
        this.maxDayTime = maxDayTime;
        this.dayTimeRanges = dayTimeRanges;
        this.weatherMask = weatherMask;
        this.minHealth = minHealth;
        this.maxHealth = maxHealth;
        this.healthRanges = healthRanges;
        this.healthPercent = healthPercent;
    }

    public boolean isDynamic() {
        return namePattern != null
                || baby != null
                || (healthRanges != null && healthRanges.length > 0)
                || (minHealth >= 0.0f && maxHealth >= 0.0f)
                || moonPhaseMask != 0
                || (dayTimeRanges != null && dayTimeRanges.length > 0)
                || (minDayTime >= 0 && maxDayTime >= 0)
                || weatherMask != 0;
    }

    public boolean matches(Entity entity, Biome spawnBiome, int spawnY) {
        if (skins.length == 0 || entity == null) {
            return false;
        }
        if (heightRanges != null && heightRanges.length > 0) {
            if (!OptiFineParserUtils.matchesIntRanges(heightRanges, spawnY)) {
                return false;
            }
        } else if (spawnY < minHeight || spawnY > maxHeight) {
            return false;
        }
        if (!biomes.isEmpty()) {
            if (spawnBiome == null || spawnBiome.getRegistryName() == null) {
                return false;
            }
            String full = spawnBiome.getRegistryName().toString().toLowerCase(Locale.ROOT);
            String path = spawnBiome.getRegistryName().getPath().toLowerCase(Locale.ROOT);
            String compact = path.replace("_", "");
            if (!biomes.contains(full) && !biomes.contains(path) && !biomes.contains(compact)) {
                return false;
            }
        }
        if (namePattern != null) {
            String rawName = entity.hasCustomName() ? entity.getCustomNameTag() : "";
            String cleanName = TextFormatting.getTextWithoutFormattingCodes(rawName);
            if (cleanName == null || cleanName.isEmpty()
                    || (!namePattern.matcher(cleanName).matches() && !namePattern.matcher(rawName).matches())) {
                return false;
            }
        }
        if (baby != null) {
            boolean isChild = entity instanceof EntityLivingBase living && living.isChild();
            if (isChild != baby) {
                return false;
            }
        }
        if (((healthRanges != null && healthRanges.length > 0) || (minHealth >= 0.0f && maxHealth >= 0.0f))
                && entity instanceof EntityLivingBase living) {
            float hp = living.getHealth();
            if (healthPercent) {
                float maxHp = living.getMaxHealth();
                hp = maxHp > 0.0f ? (hp / maxHp) * 100.0f : 0.0f;
            }
            if (healthRanges != null && healthRanges.length > 0) {
                boolean matchedHp = false;
                for (float[] range : healthRanges) {
                    if (hp >= range[0] && hp <= range[1]) {
                        matchedHp = true;
                        break;
                    }
                }
                if (!matchedHp) {
                    return false;
                }
            } else if (hp < minHealth || hp > maxHealth) {
                return false;
            }
        }
        World world = entity.world;
        if (world != null) {
            if (moonPhaseMask != 0 && (moonPhaseMask & (1 << (world.getMoonPhase() & 7))) == 0) {
                return false;
            }
            if (dayTimeRanges != null && dayTimeRanges.length > 0) {
                int tod = (int) Math.floorMod(world.getWorldTime(), 24000L);
                boolean inTime = false;
                for (int[] range : dayTimeRanges) {
                    int s = range[0];
                    int e = range[1];
                    if (s <= e ? (tod >= s && tod <= e) : (tod >= s || tod <= e)) {
                        inTime = true;
                        break;
                    }
                }
                if (!inTime) {
                    return false;
                }
            } else if (minDayTime >= 0 && maxDayTime >= 0) {
                int tod = (int) Math.floorMod(world.getWorldTime(), 24000L);
                boolean inTime = minDayTime <= maxDayTime
                        ? (tod >= minDayTime && tod <= maxDayTime)
                        : (tod >= minDayTime || tod <= maxDayTime);
                if (!inTime) {
                    return false;
                }
            }
            if (weatherMask != 0) {
                int wBit = world.isThundering() ? 4 : (world.isRaining() ? 2 : 1);
                if ((weatherMask & wBit) == 0) {
                    return false;
                }
            }
        }
        return true;
    }

    public int selectSkinIndex(long randomSeed) {
        if (skins.length == 0) {
            return 1;
        }
        if (skins.length == 1) {
            return skins[0];
        }
        int positive = (int) (mix64(randomSeed) & 0x7FFFFFFFL);
        if (weights != null && totalWeight > 0) {
            int pick = positive % totalWeight;
            int acc = 0;
            for (int i = 0; i < weights.length && i < skins.length; i++) {
                int w = Math.max(0, weights[i]);
                if (w == 0) {
                    continue;
                }
                acc += w;
                if (pick < acc) {
                    return skins[i];
                }
            }
        }
        return skins[positive % skins.length];
    }

    public static ResourceLocation resolveSkinLocation(ResourceLocation baseLoc, int skinIndex, String prefixRoot) {
        if (skinIndex <= 1) {
            return baseLoc;
        }
        String path = baseLoc.getPath();
        String rel = path.startsWith("textures/entity/")
                ? path.substring("textures/entity/".length())
                : path;
        int dot = rel.lastIndexOf('.');
        String numbered = dot > 0
                ? rel.substring(0, dot) + skinIndex + rel.substring(dot)
                : rel + skinIndex + ".png";
        return new ResourceLocation(baseLoc.getNamespace(), prefixRoot + numbered);
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
}
