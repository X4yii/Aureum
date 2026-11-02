package com.aureum.features.entitymodels.cem.render;

import com.aureum.features.entitymodels.cem.adapter.CemModelAdapter;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelRenderer;

import java.util.List;

final class CemPartResolver {
    private final ModelBase model;
    private final CemModelAdapter adapter;
    private final CemModelRenderer thisPart;
    private final ModelRenderer attachedVanillaPart;
    private final List<CemModelRenderer> allRootRenderers;

    CemPartResolver(
            ModelBase model,
            CemModelAdapter adapter,
            CemModelRenderer thisPart,
            ModelRenderer attachedVanillaPart,
            List<CemModelRenderer> allRootRenderers
    ) {
        this.model = model;
        this.adapter = adapter;
        this.thisPart = thisPart;
        this.attachedVanillaPart = attachedVanillaPart;
        this.allRootRenderers = allRootRenderers;
    }

    ModelRenderer resolve(String path) {
        if (path == null || path.isEmpty()) {
            return null;
        }
        if (path.indexOf(':') >= 0) {
            String[] segs = path.split(":");
            if (segs.length == 0) {
                return null;
            }
            ModelRenderer cur = resolveSingle(segs[0]);
            for (int i = 1; i < segs.length && cur != null; i++) {
                cur = findChildDeepAny(cur, segs[i]);
            }
            return cur;
        }
        return resolveSingle(path);
    }

    private ModelRenderer resolveSingle(String seg) {
        if ("this".equals(seg)) {
            return thisPart;
        }
        if ("part".equals(seg)) {
            return attachedVanillaPart;
        }
        ModelRenderer vanilla = adapter.getPart(model, seg);
        if (vanilla != null) {
            return vanilla;
        }
        for (int i = 0, n = allRootRenderers.size(); i < n; i++) {
            CemModelRenderer root = allRootRenderers.get(i);
            if (seg.equals(root.getCemId())) {
                return root;
            }
            CemModelRenderer deep = root.findChildDeep(seg);
            if (deep != null) {
                return deep;
            }
        }
        return null;
    }

    private static ModelRenderer findChildDeepAny(ModelRenderer parent, String id) {
        if (parent instanceof CemModelRenderer cmr) {
            return cmr.findChildDeep(id);
        }
        if (parent.childModels == null || id == null) {
            return null;
        }
        for (int i = 0, n = parent.childModels.size(); i < n; i++) {
            ModelRenderer child = parent.childModels.get(i);
            if (child instanceof CemModelRenderer cmr && id.equals(cmr.getCemId())) {
                return cmr;
            }
        }
        for (int i = 0, n = parent.childModels.size(); i < n; i++) {
            ModelRenderer found = findChildDeepAny(parent.childModels.get(i), id);
            if (found != null) {
                return found;
            }
        }
        return null;
    }
}
