package com.aureum.features.entitymodels.cem.render;

import com.aureum.AureumMod;
import com.aureum.features.entitymodels.cem.adapter.CemModelAdapter;
import com.aureum.features.entitymodels.cem.expr.CemBindException;
import com.aureum.features.entitymodels.cem.model.CemModelDefinition;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class CemModelBuilder {
    public record BuiltModel(
            ModelBase model,
            List<CemModelRenderer> rootRenderers,
            List<CemModelUpdater> updaters,
            CemModelUpdater.SharedState sharedState
    ) {
        public void dispose() {
            for (int i = 0, n = rootRenderers.size(); i < n; i++) {
                rootRenderers.get(i).disposeDisplayLists();
            }
            sharedState.clear();
        }
    }

    private CemModelBuilder() {
    }

    public static BuiltModel build(ModelBase model, CemModelAdapter adapter, CemModelDefinition def) {
        List<CemModelDefinition.PartDef> rootDefs = def.getRootParts();
        if (rootDefs.isEmpty()) {
            return null;
        }

        List<ModelRenderer> attachedVanillaParts = new ArrayList<>(rootDefs.size());
        for (int i = 0, n = rootDefs.size(); i < n; i++) {
            String partName = rootDefs.get(i).partName();
            ModelRenderer vanillaPart = adapter.getPart(model, partName);
            if (vanillaPart == null) {
                AureumMod.LOGGER.warn("CEM '{}': model part not found '{}', rejecting model atomically",
                        def.getEntityName(), partName);
                return null;
            }
            attachedVanillaParts.add(vanillaPart);
        }

        model.textureWidth = def.getTextureWidth();
        model.textureHeight = def.getTextureHeight();

        Set<ModelRenderer> adapterNamedParts = Collections.newSetFromMap(new IdentityHashMap<>());
        for (ModelRenderer part : adapter.getAllParts(model)) {
            if (part != null) {
                adapterNamedParts.add(part);
            }
        }

        Set<ModelRenderer> clearedParts = Collections.newSetFromMap(new IdentityHashMap<>());
        List<CemModelRenderer> allRootCmrs = new ArrayList<>(rootDefs.size());
        for (int i = 0, n = rootDefs.size(); i < n; i++) {
            CemModelDefinition.PartDef partDef = rootDefs.get(i);
            CemModelRenderer rootCmr = buildRenderer(model, partDef);
            allRootCmrs.add(rootCmr);

            ModelRenderer vanillaPart = attachedVanillaParts.get(i);
            if (!partDef.attach() && clearedParts.add(vanillaPart)) {
                vanillaPart.cubeList.clear();
                if (vanillaPart.childModels != null) {
                    vanillaPart.childModels.removeIf(child -> !adapterNamedParts.contains(child));
                }
            }
            vanillaPart.addChild(rootCmr);
        }

        CemModelUpdater.SharedState sharedState = new CemModelUpdater.SharedState();
        Map<String, Integer> localVarSlots = new LinkedHashMap<>();
        List<CemModelUpdater> updaters = new ArrayList<>();

        CemModelUpdater combinedUpdater = null;
        for (int i = 0, n = rootDefs.size(); i < n; i++) {
            List<CemModelDefinition.AnimationDef> collected = new ArrayList<>();
            collectAnimations(rootDefs.get(i), collected);
            if (collected.isEmpty()) {
                continue;
            }
            CemModelRenderer rootCmr = allRootCmrs.get(i);
            ModelRenderer vanillaPart = attachedVanillaParts.get(i);
            CemPartResolver resolver = new CemPartResolver(model, adapter, rootCmr, vanillaPart, allRootCmrs);
            try {
                CemModelUpdater updater = CemModelUpdater.bind(resolver, collected, localVarSlots, sharedState);
                combinedUpdater = combinedUpdater != null ? CemModelUpdater.chain(combinedUpdater, updater) : updater;
                updaters.add(updater);
            } catch (CemBindException e) {
                AureumMod.LOGGER.warn("CEM '{}': animation bind failed ({}), rejecting model atomically",
                        def.getEntityName(), e.getMessage());
                return null;
            }
        }

        if (combinedUpdater != null) {
            for (ModelRenderer part : adapterNamedParts) {
                if (part instanceof CemModelRendererHook hook) {
                    hook.aureum$setModelUpdater(combinedUpdater);
                }
            }
            for (int i = 0, n = attachedVanillaParts.size(); i < n; i++) {
                ModelRenderer vp = attachedVanillaParts.get(i);
                if (vp instanceof CemModelRendererHook hook) {
                    hook.aureum$setModelUpdater(combinedUpdater);
                }
            }
        }

        sharedState.setVarCount(localVarSlots.size());
        return new BuiltModel(model, allRootCmrs, updaters, sharedState);
    }

    private static void collectAnimations(
            CemModelDefinition.PartDef partDef,
            List<CemModelDefinition.AnimationDef> out
    ) {
        if (!partDef.animations().isEmpty()) {
            out.addAll(partDef.animations());
        }
        for (CemModelDefinition.PartDef sub : partDef.submodels()) {
            collectAnimations(sub, out);
        }
    }

    private static CemModelRenderer buildRenderer(ModelBase model, CemModelDefinition.PartDef def) {
        CemModelRenderer cmr = new CemModelRenderer(model, def.id());
        cmr.setTextureSize(def.textureWidth(), def.textureHeight());
        cmr.setUniformScale(def.scale());
        cmr.setTextureLocation(def.textureLocation());
        cmr.setRotationPoint(def.tx(), def.ty(), def.tz());
        cmr.rotateAngleX = def.rx();
        cmr.rotateAngleY = def.ry();
        cmr.rotateAngleZ = def.rz();
        cmr.mirror = def.mirrorU();

        for (CemModelDefinition.BoxDef b : def.boxes()) {
            if (b.usePerFaceUv()) {
                cmr.cubeList.add(new CemUvModelBox(
                        cmr, b.x(), b.y(), b.z(), b.dx(), b.dy(), b.dz(), b.sizeAdd(),
                        def.textureWidth(), def.textureHeight(),
                        b.uvNorth(), b.uvSouth(), b.uvEast(), b.uvWest(), b.uvUp(), b.uvDown(),
                        b.mirrorU(), b.mirrorV()
                ));
            } else {
                float u = b.texU();
                float v = b.texV();
                float dx = b.dx();
                float dy = b.dy();
                float dz = b.dz();
                CemModelDefinition.FaceUv uvWest = new CemModelDefinition.FaceUv(u + dz + dx, v + dz, u + dz + dx + dz, v + dz + dy);
                CemModelDefinition.FaceUv uvEast = new CemModelDefinition.FaceUv(u, v + dz, u + dz, v + dz + dy);
                CemModelDefinition.FaceUv uvUp = new CemModelDefinition.FaceUv(u + dz + dx, v + dz, u + dz, v);
                CemModelDefinition.FaceUv uvDown = new CemModelDefinition.FaceUv(u + dz + dx + dx, v, u + dz + dx, v + dz);
                CemModelDefinition.FaceUv uvNorth = new CemModelDefinition.FaceUv(u + dz, v + dz, u + dz + dx, v + dz + dy);
                CemModelDefinition.FaceUv uvSouth = new CemModelDefinition.FaceUv(u + dz + dx + dz, v + dz, u + dz + dx + dz + dx, v + dz + dy);
                cmr.cubeList.add(new CemUvModelBox(
                        cmr, b.x(), b.y(), b.z(), dx, dy, dz, b.sizeAdd(),
                        def.textureWidth(), def.textureHeight(),
                        uvNorth, uvSouth, uvEast, uvWest, uvUp, uvDown,
                        b.mirrorU(), b.mirrorV()
                ));
            }
        }

        for (CemModelDefinition.SpriteDef s : def.sprites()) {
            cmr.addSprite(new CemModelSprite(
                    def.textureWidth(), def.textureHeight(),
                    s.texU(), s.texV(), s.posX(), s.posY(), s.posZ(),
                    s.sizeX(), s.sizeY(), s.sizeZ(), s.sizeAdd()
            ));
        }

        for (CemModelDefinition.PartDef sub : def.submodels()) {
            cmr.addChild(buildRenderer(model, sub));
        }
        return cmr;
    }
}
