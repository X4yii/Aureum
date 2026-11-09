package com.aureum.features.entitymodels.cem.adapter;

import net.minecraft.client.model.ModelArmorStand;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelBat;
import net.minecraft.client.model.ModelBiped;
import net.minecraft.client.model.ModelChicken;
import net.minecraft.client.model.ModelCow;
import net.minecraft.client.model.ModelHorse;
import net.minecraft.client.model.ModelIronGolem;
import net.minecraft.client.model.ModelLlama;
import net.minecraft.client.model.ModelOcelot;
import net.minecraft.client.model.ModelParrot;
import net.minecraft.client.model.ModelPig;
import net.minecraft.client.model.ModelPolarBear;
import net.minecraft.client.model.ModelQuadruped;
import net.minecraft.client.model.ModelRabbit;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.ModelSheep2;
import net.minecraft.client.model.ModelSnowMan;
import net.minecraft.client.model.ModelSquid;
import net.minecraft.client.model.ModelVillager;
import net.minecraft.client.model.ModelWolf;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityArmorStand;
import net.minecraft.entity.monster.EntityIronGolem;
import net.minecraft.entity.monster.EntityPolarBear;
import net.minecraft.entity.monster.EntitySnowman;
import net.minecraft.entity.passive.EntityBat;
import net.minecraft.entity.passive.EntityChicken;
import net.minecraft.entity.passive.EntityCow;
import net.minecraft.entity.passive.EntityDonkey;
import net.minecraft.entity.passive.EntityHorse;
import net.minecraft.entity.passive.EntityLlama;
import net.minecraft.entity.passive.EntityMooshroom;
import net.minecraft.entity.passive.EntityMule;
import net.minecraft.entity.passive.EntityOcelot;
import net.minecraft.entity.passive.EntityParrot;
import net.minecraft.entity.passive.EntityPig;
import net.minecraft.entity.passive.EntityRabbit;
import net.minecraft.entity.passive.EntitySheep;
import net.minecraft.entity.passive.EntitySkeletonHorse;
import net.minecraft.entity.passive.EntitySquid;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.entity.passive.EntityWolf;
import net.minecraft.entity.passive.EntityZombieHorse;

import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

final class CemPassiveAdapters {
    static final String[] QUADRUPED_PARTS = {"head", "body", "leg1", "leg2", "leg3", "leg4"};
    static final String[] BIPED_PARTS = {"head", "headwear", "body", "left_arm", "right_arm", "left_leg", "right_leg"};
    static final String[] VILLAGER_PARTS = {"head", "body", "arms", "right_leg", "left_leg", "nose"};

    private static final String[] HORSE_PARTS = {
            "head", "upper_mouth", "lower_mouth", "horse_left_ear", "horse_right_ear",
            "mule_left_ear", "mule_right_ear", "neck", "horse_face_ropes", "mane",
            "body", "tail_base", "tail_middle", "tail_tip",
            "back_left_leg", "back_left_shin", "back_left_hoof",
            "back_right_leg", "back_right_shin", "back_right_hoof",
            "front_left_leg", "front_left_shin", "front_left_hoof",
            "front_right_leg", "front_right_shin", "front_right_hoof",
            "mule_left_chest", "mule_right_chest",
            "horse_saddle_bottom", "horse_saddle_front", "horse_saddle_back",
            "horse_left_saddle_rope", "horse_left_saddle_metal",
            "horse_right_saddle_rope", "horse_right_saddle_metal",
            "horse_left_face_metal", "horse_right_face_metal",
            "horse_left_rein", "horse_right_rein"
    };
    private static final String[] RABBIT_PARTS = {
            "left_foot", "right_foot", "left_thigh", "right_thigh", "body",
            "left_arm", "right_arm", "head", "right_ear", "left_ear", "tail", "nose"
    };
    private static final String[] OCELOT_PARTS = {
            "back_left_leg", "back_right_leg", "front_left_leg", "front_right_leg",
            "tail", "tail2", "head", "body"
    };
    private static final String[] BAT_PARTS = {
            "head", "body", "right_wing", "left_wing", "outer_right_wing", "outer_left_wing"
    };

    private static final Map<String, Integer> HORSE_IDX = CemReflectionPartLookup.indexMap(HORSE_PARTS);
    private static final Map<String, Integer> RABBIT_IDX = CemReflectionPartLookup.indexMap(RABBIT_PARTS);
    private static final Map<String, Integer> OCELOT_IDX = CemReflectionPartLookup.indexMap(OCELOT_PARTS);
    private static final Map<String, Integer> BAT_IDX = CemReflectionPartLookup.indexMap(BAT_PARTS);

    private CemPassiveAdapters() {
    }

    static void registerAll(Consumer<CemModelAdapter> sink) {
        sink.accept(quadruped(EntityPig.class, "pig", ModelPig::new));
        sink.accept(quadruped(EntityCow.class, "cow", ModelCow::new));
        sink.accept(quadruped(EntityMooshroom.class, "mooshroom", ModelCow::new));
        sink.accept(quadruped(EntitySheep.class, "sheep", ModelSheep2::new));
        sink.accept(new CemSheepWoolAdapter());
        sink.accept(quadruped(EntityPolarBear.class, "polar_bear", ModelPolarBear::new));
        sink.accept(quadruped(EntityLlama.class, "llama", () -> new ModelLlama(0.0f)));

        sink.accept(new CemLivingAdapter(EntityChicken.class, "chicken", ModelChicken::new,
                new String[]{"head", "body", "right_leg", "left_leg", "right_wing", "left_wing", "bill", "chin"},
                (m, p) -> {
                    if (!(m instanceof ModelChicken c)) return null;
                    return switch (p) {
                        case "head" -> c.head;
                        case "body" -> c.body;
                        case "right_leg" -> c.rightLeg;
                        case "left_leg" -> c.leftLeg;
                        case "right_wing" -> c.rightWing;
                        case "left_wing" -> c.leftWing;
                        case "bill" -> c.bill;
                        case "chin" -> c.chin;
                        default -> null;
                    };
                }));

        sink.accept(new CemLivingAdapter(EntityWolf.class, "wolf", ModelWolf::new,
                new String[]{"head", "body", "leg1", "leg2", "leg3", "leg4", "tail", "mane"},
                (m, p) -> {
                    if (!(m instanceof ModelWolf w)) return null;
                    return switch (p) {
                        case "head" -> w.wolfHeadMain;
                        case "body" -> w.wolfBody;
                        case "leg1" -> w.wolfLeg1;
                        case "leg2" -> w.wolfLeg2;
                        case "leg3" -> w.wolfLeg3;
                        case "leg4" -> w.wolfLeg4;
                        case "tail" -> CemReflectionPartLookup.getSingle(m, ModelWolf.class, 6);
                        case "mane" -> CemReflectionPartLookup.getSingle(m, ModelWolf.class, 7);
                        default -> null;
                    };
                }));

        sink.accept(indexed(EntityOcelot.class, "ocelot", ModelOcelot::new, ModelOcelot.class, OCELOT_PARTS, OCELOT_IDX));
        sink.accept(indexed(EntityRabbit.class, "rabbit", ModelRabbit::new, ModelRabbit.class, RABBIT_PARTS, RABBIT_IDX));
        sink.accept(indexed(EntityBat.class, "bat", ModelBat::new, ModelBat.class, BAT_PARTS, BAT_IDX));

        sink.accept(new CemLivingAdapter(EntityParrot.class, "parrot", ModelParrot::new,
                new String[]{"body", "tail", "left_wing", "right_wing", "head", "left_leg", "right_leg"},
                (m, p) -> {
                    if (!(m instanceof ModelParrot)) return null;
                    return switch (p) {
                        case "body" -> CemReflectionPartLookup.getSingle(m, ModelParrot.class, 0);
                        case "tail" -> CemReflectionPartLookup.getSingle(m, ModelParrot.class, 1);
                        case "left_wing" -> CemReflectionPartLookup.getSingle(m, ModelParrot.class, 2);
                        case "right_wing" -> CemReflectionPartLookup.getSingle(m, ModelParrot.class, 3);
                        case "head" -> CemReflectionPartLookup.getSingle(m, ModelParrot.class, 4);
                        case "left_leg" -> CemReflectionPartLookup.getSingle(m, ModelParrot.class, 9);
                        case "right_leg" -> CemReflectionPartLookup.getSingle(m, ModelParrot.class, 10);
                        default -> null;
                    };
                }));

        sink.accept(new CemLivingAdapter(EntitySquid.class, "squid", ModelSquid::new,
                CemReflectionPartLookup.concat(new String[]{"body"}, CemReflectionPartLookup.numbered("tentacle", 8)),
                (m, p) -> {
                    if (!(m instanceof ModelSquid)) return null;
                    if ("body".equals(p)) return CemReflectionPartLookup.getSingle(m, ModelSquid.class, 0);
                    return CemReflectionPartLookup.getFromArray(m, ModelSquid.class, 0, p, "tentacle");
                }));

        sink.accept(new CemLivingAdapter(EntityVillager.class, "villager", () -> new ModelVillager(0.0f),
                VILLAGER_PARTS, CemPassiveAdapters::villagerPart));

        sink.accept(new CemLivingAdapter(EntityIronGolem.class, "iron_golem", ModelIronGolem::new,
                new String[]{"head", "body", "right_arm", "left_arm", "left_leg", "right_leg"},
                (m, p) -> {
                    if (!(m instanceof ModelIronGolem g)) return null;
                    return switch (p) {
                        case "head" -> g.ironGolemHead;
                        case "body" -> g.ironGolemBody;
                        case "right_arm" -> g.ironGolemRightArm;
                        case "left_arm" -> g.ironGolemLeftArm;
                        case "left_leg" -> g.ironGolemLeftLeg;
                        case "right_leg" -> g.ironGolemRightLeg;
                        default -> null;
                    };
                }));

        sink.accept(new CemLivingAdapter(EntitySnowman.class, "snow_golem", ModelSnowMan::new,
                new String[]{"body", "body_bottom", "head", "right_hand", "left_hand"},
                (m, p) -> {
                    if (!(m instanceof ModelSnowMan s)) return null;
                    return switch (p) {
                        case "body" -> s.body;
                        case "body_bottom" -> s.bottomBody;
                        case "head" -> s.head;
                        case "right_hand" -> s.rightHand;
                        case "left_hand" -> s.leftHand;
                        default -> null;
                    };
                }));

        sink.accept(new CemLivingAdapter(EntityArmorStand.class, "armor_stand", ModelArmorStand::new,
                CemReflectionPartLookup.concat(BIPED_PARTS, new String[]{"right", "left", "waist", "base"}),
                (m, p) -> {
                    if (!(m instanceof ModelArmorStand a)) return null;
                    ModelRenderer biped = bipedPart(m, p);
                    if (biped != null) return biped;
                    return switch (p) {
                        case "right" -> a.standRightSide;
                        case "left" -> a.standLeftSide;
                        case "waist" -> a.standWaist;
                        case "base" -> a.standBase;
                        default -> null;
                    };
                }));

        sink.accept(horse(EntityHorse.class, "horse"));
        sink.accept(horse(EntityDonkey.class, "donkey"));
        sink.accept(horse(EntityMule.class, "mule"));
        sink.accept(horse(EntitySkeletonHorse.class, "skeleton_horse"));
        sink.accept(horse(EntityZombieHorse.class, "zombie_horse"));
    }

    static CemModelAdapter quadruped(Class<? extends Entity> cls, String name, Supplier<ModelBase> factory) {
        return new CemLivingAdapter(cls, name, factory, QUADRUPED_PARTS, CemPassiveAdapters::quadrupedPart);
    }

    static CemModelAdapter biped(Class<? extends Entity> cls, String name, Supplier<ModelBase> factory) {
        return new CemLivingAdapter(cls, name, factory, BIPED_PARTS, CemPassiveAdapters::bipedPart);
    }

    static CemModelAdapter indexed(
            Class<? extends Entity> cls,
            String name,
            Supplier<ModelBase> factory,
            Class<?> modelClass,
            String[] parts,
            Map<String, Integer> indexMap
    ) {
        return new CemLivingAdapter(cls, name, factory, parts, (m, p) -> {
            if (!modelClass.isInstance(m)) return null;
            Integer idx = indexMap.get(p);
            return idx != null ? CemReflectionPartLookup.getSingle(m, modelClass, idx) : null;
        });
    }

    private static CemModelAdapter horse(Class<? extends Entity> cls, String name) {
        return indexed(cls, name, ModelHorse::new, ModelHorse.class, HORSE_PARTS, HORSE_IDX);
    }

    static ModelRenderer quadrupedPart(ModelBase m, String p) {
        if (!(m instanceof ModelQuadruped q)) return null;
        return switch (p) {
            case "head" -> q.head;
            case "body" -> q.body;
            case "leg1" -> q.leg1;
            case "leg2" -> q.leg2;
            case "leg3" -> q.leg3;
            case "leg4" -> q.leg4;
            default -> null;
        };
    }

    static ModelRenderer bipedPart(ModelBase m, String p) {
        if (!(m instanceof ModelBiped b)) return null;
        return switch (p) {
            case "head" -> b.bipedHead;
            case "headwear" -> b.bipedHeadwear;
            case "body" -> b.bipedBody;
            case "left_arm" -> b.bipedLeftArm;
            case "right_arm" -> b.bipedRightArm;
            case "left_leg" -> b.bipedLeftLeg;
            case "right_leg" -> b.bipedRightLeg;
            default -> null;
        };
    }

    static ModelRenderer villagerPart(ModelBase m, String p) {
        if (!(m instanceof ModelVillager v)) return null;
        return switch (p) {
            case "head" -> v.villagerHead;
            case "body" -> v.villagerBody;
            case "arms" -> v.villagerArms;
            case "right_leg" -> v.rightVillagerLeg;
            case "left_leg" -> v.leftVillagerLeg;
            case "nose" -> v.villagerNose;
            default -> null;
        };
    }
}
