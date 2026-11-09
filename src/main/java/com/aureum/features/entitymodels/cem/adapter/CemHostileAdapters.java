package com.aureum.features.entitymodels.cem.adapter;

import net.minecraft.client.model.ModelBlaze;
import net.minecraft.client.model.ModelCreeper;
import net.minecraft.client.model.ModelDragon;
import net.minecraft.client.model.ModelEnderMite;
import net.minecraft.client.model.ModelEnderman;
import net.minecraft.client.model.ModelGhast;
import net.minecraft.client.model.ModelGuardian;
import net.minecraft.client.model.ModelIllager;
import net.minecraft.client.model.ModelMagmaCube;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.ModelShulker;
import net.minecraft.client.model.ModelSilverfish;
import net.minecraft.client.model.ModelSkeleton;
import net.minecraft.client.model.ModelSlime;
import net.minecraft.client.model.ModelSpider;
import net.minecraft.client.model.ModelVex;
import net.minecraft.client.model.ModelWitch;
import net.minecraft.client.model.ModelWither;
import net.minecraft.client.model.ModelZombie;
import net.minecraft.client.model.ModelZombieVillager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.boss.EntityDragon;
import net.minecraft.entity.boss.EntityWither;
import net.minecraft.entity.monster.EntityBlaze;
import net.minecraft.entity.monster.EntityCaveSpider;
import net.minecraft.entity.monster.EntityCreeper;
import net.minecraft.entity.monster.EntityEnderman;
import net.minecraft.entity.monster.EntityEndermite;
import net.minecraft.entity.monster.EntityEvoker;
import net.minecraft.entity.monster.EntityGhast;
import net.minecraft.entity.monster.EntityGiantZombie;
import net.minecraft.entity.monster.EntityGuardian;
import net.minecraft.entity.monster.EntityHusk;
import net.minecraft.entity.monster.EntityMagmaCube;
import net.minecraft.entity.monster.EntityPigZombie;
import net.minecraft.entity.monster.EntityShulker;
import net.minecraft.entity.monster.EntitySilverfish;
import net.minecraft.entity.monster.EntitySkeleton;
import net.minecraft.entity.monster.EntitySlime;
import net.minecraft.entity.monster.EntitySpider;
import net.minecraft.entity.monster.EntityStray;
import net.minecraft.entity.monster.EntityVex;
import net.minecraft.entity.monster.EntityVindicator;
import net.minecraft.entity.monster.EntityWitch;
import net.minecraft.entity.monster.EntityWitherSkeleton;
import net.minecraft.entity.monster.EntityZombie;
import net.minecraft.entity.monster.EntityZombieVillager;

import java.util.Map;
import java.util.function.Consumer;

final class CemHostileAdapters {
    private static final String[] SPIDER_PARTS = {
            "head", "neck", "body", "leg1", "leg2", "leg3", "leg4", "leg5", "leg6", "leg7", "leg8"
    };
    private static final String[] ILLAGER_PARTS = {
            "head", "body", "arms", "right_leg", "left_leg", "nose", "right_arm", "left_arm"
    };
    private static final String[] SLIME_PARTS = {"body", "right_eye", "left_eye", "mouth"};
    private static final String[] DRAGON_PARTS = {
            "head", "spine", "jaw", "body", "rear_leg", "front_leg",
            "rear_leg_tip", "front_leg_tip", "rear_foot", "front_foot", "wing", "wing_tip"
    };

    private static final Map<String, Integer> SLIME_IDX = CemReflectionPartLookup.indexMap(SLIME_PARTS);
    private static final Map<String, Integer> DRAGON_IDX = CemReflectionPartLookup.indexMap(DRAGON_PARTS);

    private CemHostileAdapters() {
    }

    static void registerAll(Consumer<CemModelAdapter> sink) {
        sink.accept(CemPassiveAdapters.biped(EntityZombie.class, "zombie", ModelZombie::new));
        sink.accept(CemPassiveAdapters.biped(EntityHusk.class, "husk", ModelZombie::new));
        sink.accept(CemPassiveAdapters.biped(EntityZombieVillager.class, "zombie_villager", ModelZombieVillager::new));
        sink.accept(CemPassiveAdapters.biped(EntityPigZombie.class, "zombie_pigman", ModelZombie::new));
        sink.accept(CemPassiveAdapters.biped(EntityGiantZombie.class, "giant", ModelZombie::new));
        sink.accept(CemPassiveAdapters.biped(EntitySkeleton.class, "skeleton", ModelSkeleton::new));
        sink.accept(CemPassiveAdapters.biped(EntityStray.class, "stray", ModelSkeleton::new));
        sink.accept(CemPassiveAdapters.biped(EntityWitherSkeleton.class, "wither_skeleton", ModelSkeleton::new));
        sink.accept(CemPassiveAdapters.biped(EntityEnderman.class, "enderman", () -> new ModelEnderman(0.0f)));

        sink.accept(new CemLivingAdapter(EntityVex.class, "vex", ModelVex::new,
                CemReflectionPartLookup.concat(CemPassiveAdapters.BIPED_PARTS, new String[]{"left_wing", "right_wing"}),
                (m, p) -> {
                    if (!(m instanceof ModelVex)) return null;
                    ModelRenderer biped = CemPassiveAdapters.bipedPart(m, p);
                    if (biped != null) return biped;
                    return switch (p) {
                        case "left_wing" -> CemReflectionPartLookup.getSingle(m, ModelVex.class, 0);
                        case "right_wing" -> CemReflectionPartLookup.getSingle(m, ModelVex.class, 1);
                        default -> null;
                    };
                }));

        sink.accept(new CemLivingAdapter(EntityCreeper.class, "creeper", ModelCreeper::new,
                new String[]{"head", "armor", "body", "leg1", "leg2", "leg3", "leg4"},
                (m, p) -> {
                    if (!(m instanceof ModelCreeper c)) return null;
                    return switch (p) {
                        case "head" -> c.head;
                        case "armor" -> c.creeperArmor;
                        case "body" -> c.body;
                        case "leg1" -> c.leg1;
                        case "leg2" -> c.leg2;
                        case "leg3" -> c.leg3;
                        case "leg4" -> c.leg4;
                        default -> null;
                    };
                }));

        sink.accept(spider(EntitySpider.class, "spider"));
        sink.accept(spider(EntityCaveSpider.class, "cave_spider"));

        sink.accept(new CemLivingAdapter(EntityWitch.class, "witch", () -> new ModelWitch(0.0f),
                CemReflectionPartLookup.concat(CemPassiveAdapters.VILLAGER_PARTS, new String[]{"mole", "hat"}),
                (m, p) -> {
                    if (!(m instanceof ModelWitch)) return null;
                    ModelRenderer base = CemPassiveAdapters.villagerPart(m, p);
                    if (base != null) return base;
                    return switch (p) {
                        case "mole" -> CemReflectionPartLookup.getSingle(m, ModelWitch.class, 0);
                        case "hat" -> CemReflectionPartLookup.getSingle(m, ModelWitch.class, 1);
                        default -> null;
                    };
                }));

        sink.accept(illager(EntityEvoker.class, "evocation_illager"));
        sink.accept(illager(EntityVindicator.class, "vindication_illager"));

        sink.accept(new CemLivingAdapter(EntityBlaze.class, "blaze", ModelBlaze::new,
                CemReflectionPartLookup.concat(new String[]{"head"}, CemReflectionPartLookup.numbered("stick", 12)),
                (m, p) -> {
                    if (!(m instanceof ModelBlaze)) return null;
                    if ("head".equals(p)) return CemReflectionPartLookup.getSingle(m, ModelBlaze.class, 0);
                    return CemReflectionPartLookup.getFromArray(m, ModelBlaze.class, 0, p, "stick");
                }));

        sink.accept(new CemLivingAdapter(EntityGhast.class, "ghast", ModelGhast::new,
                CemReflectionPartLookup.concat(new String[]{"body"}, CemReflectionPartLookup.numbered("tentacle", 9)),
                (m, p) -> {
                    if (!(m instanceof ModelGhast)) return null;
                    if ("body".equals(p)) return CemReflectionPartLookup.getSingle(m, ModelGhast.class, 0);
                    return CemReflectionPartLookup.getFromArray(m, ModelGhast.class, 0, p, "tentacle");
                }));

        sink.accept(new CemLivingAdapter(EntityGuardian.class, "guardian", ModelGuardian::new,
                CemReflectionPartLookup.concat(new String[]{"body", "eye"},
                        CemReflectionPartLookup.concat(CemReflectionPartLookup.numbered("spine", 12),
                                CemReflectionPartLookup.numbered("tail", 3))),
                (m, p) -> {
                    if (!(m instanceof ModelGuardian)) return null;
                    if ("body".equals(p)) return CemReflectionPartLookup.getSingle(m, ModelGuardian.class, 0);
                    if ("eye".equals(p)) return CemReflectionPartLookup.getSingle(m, ModelGuardian.class, 1);
                    ModelRenderer sp = CemReflectionPartLookup.getFromArray(m, ModelGuardian.class, 0, p, "spine");
                    return sp != null ? sp : CemReflectionPartLookup.getFromArray(m, ModelGuardian.class, 1, p, "tail");
                }));

        sink.accept(CemPassiveAdapters.indexed(EntitySlime.class, "slime",
                () -> new ModelSlime(16), ModelSlime.class, SLIME_PARTS, SLIME_IDX));

        sink.accept(new CemLivingAdapter(EntityMagmaCube.class, "magma_cube", ModelMagmaCube::new,
                CemReflectionPartLookup.concat(new String[]{"core"}, CemReflectionPartLookup.numbered("segment", 8)),
                (m, p) -> {
                    if (!(m instanceof ModelMagmaCube)) return null;
                    if ("core".equals(p)) return CemReflectionPartLookup.getSingle(m, ModelMagmaCube.class, 0);
                    return CemReflectionPartLookup.getFromArray(m, ModelMagmaCube.class, 0, p, "segment");
                }));

        sink.accept(new CemLivingAdapter(EntitySilverfish.class, "silverfish", ModelSilverfish::new,
                CemReflectionPartLookup.concat(CemReflectionPartLookup.numbered("body", 7),
                        CemReflectionPartLookup.numbered("wing", 3)),
                (m, p) -> {
                    if (!(m instanceof ModelSilverfish)) return null;
                    ModelRenderer b = CemReflectionPartLookup.getFromArray(m, ModelSilverfish.class, 0, p, "body");
                    return b != null ? b : CemReflectionPartLookup.getFromArray(m, ModelSilverfish.class, 1, p, "wing");
                }));

        sink.accept(new CemLivingAdapter(EntityEndermite.class, "endermite", ModelEnderMite::new,
                CemReflectionPartLookup.numbered("body", 4),
                (m, p) -> m instanceof ModelEnderMite ? CemReflectionPartLookup.getFromArray(m, ModelEnderMite.class, 0, p, "body") : null));

        sink.accept(new CemLivingAdapter(EntityShulker.class, "shulker", ModelShulker::new,
                new String[]{"base", "lid", "head"},
                (m, p) -> {
                    if (!(m instanceof ModelShulker s)) return null;
                    return switch (p) {
                        case "base" -> s.base;
                        case "lid" -> s.lid;
                        case "head" -> s.head;
                        default -> null;
                    };
                }));

        sink.accept(new CemLivingAdapter(EntityWither.class, "wither", () -> new ModelWither(0.0f),
                CemReflectionPartLookup.concat(CemReflectionPartLookup.numbered("body", 3),
                        CemReflectionPartLookup.numbered("head", 3)),
                (m, p) -> {
                    if (!(m instanceof ModelWither)) return null;
                    ModelRenderer b = CemReflectionPartLookup.getFromArray(m, ModelWither.class, 0, p, "body");
                    return b != null ? b : CemReflectionPartLookup.getFromArray(m, ModelWither.class, 1, p, "head");
                }));

        sink.accept(CemPassiveAdapters.indexed(EntityDragon.class, "dragon",
                () -> new ModelDragon(0.0f), ModelDragon.class, DRAGON_PARTS, DRAGON_IDX));
    }

    private static CemModelAdapter spider(Class<? extends Entity> cls, String name) {
        return new CemLivingAdapter(cls, name, ModelSpider::new, SPIDER_PARTS, (m, p) -> {
            if (!(m instanceof ModelSpider s)) return null;
            return switch (p) {
                case "head" -> s.spiderHead;
                case "neck" -> s.spiderNeck;
                case "body" -> s.spiderBody;
                case "leg1" -> s.spiderLeg1;
                case "leg2" -> s.spiderLeg2;
                case "leg3" -> s.spiderLeg3;
                case "leg4" -> s.spiderLeg4;
                case "leg5" -> s.spiderLeg5;
                case "leg6" -> s.spiderLeg6;
                case "leg7" -> s.spiderLeg7;
                case "leg8" -> s.spiderLeg8;
                default -> null;
            };
        });
    }

    private static CemModelAdapter illager(Class<? extends Entity> cls, String name) {
        return new CemLivingAdapter(cls, name, () -> new ModelIllager(0.0f, 0.0f, 64, 64), ILLAGER_PARTS, (m, p) -> {
            if (!(m instanceof ModelIllager il)) return null;
            return switch (p) {
                case "head" -> il.head;
                case "body" -> il.body;
                case "arms" -> il.arms;
                case "right_leg" -> il.leg0;
                case "left_leg" -> il.leg1;
                case "nose" -> il.nose;
                case "right_arm" -> il.rightArm;
                case "left_arm" -> il.leftArm;
                default -> null;
            };
        });
    }
}
