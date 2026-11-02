package com.aureum.features.entitymodels.cem.adapter;

import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelRenderer;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class CemReflectionPartLookup {
    private static final Map<Class<?>, Field[]> SINGLE_CACHE = new ConcurrentHashMap<>();
    private static final Map<Class<?>, Field[]> ARRAY_CACHE = new ConcurrentHashMap<>();

    private CemReflectionPartLookup() {
    }

    public static ModelRenderer getSingle(ModelBase model, Class<?> ownerClass, int index) {
        Field[] fields = SINGLE_CACHE.computeIfAbsent(ownerClass, cls -> collectFields(cls, ModelRenderer.class));
        if (index < 0 || index >= fields.length) {
            return null;
        }
        try {
            return (ModelRenderer) fields[index].get(model);
        } catch (IllegalAccessException ignored) {
            return null;
        }
    }

    public static ModelRenderer getFromArray(
            ModelBase model,
            Class<?> ownerClass,
            int arrayFieldIndex,
            String partName,
            String prefix
    ) {
        if (!partName.startsWith(prefix)) {
            return null;
        }
        int oneBased;
        try {
            oneBased = Integer.parseInt(partName.substring(prefix.length()));
        } catch (NumberFormatException ignored) {
            return null;
        }
        Field[] arrayFields = ARRAY_CACHE.computeIfAbsent(ownerClass, cls -> collectFields(cls, ModelRenderer[].class));
        if (arrayFieldIndex < 0 || arrayFieldIndex >= arrayFields.length) {
            return null;
        }
        try {
            ModelRenderer[] arr = (ModelRenderer[]) arrayFields[arrayFieldIndex].get(model);
            int idx = oneBased - 1;
            return (arr != null && idx >= 0 && idx < arr.length) ? arr[idx] : null;
        } catch (IllegalAccessException ignored) {
            return null;
        }
    }

    public static Map<String, Integer> indexMap(String[] names) {
        Map<String, Integer> map = new HashMap<>(names.length * 2);
        for (int i = 0; i < names.length; i++) {
            map.put(names[i], i);
        }
        return map;
    }

    public static String[] numbered(String prefix, int count) {
        String[] arr = new String[count];
        for (int i = 0; i < count; i++) {
            arr[i] = prefix + (i + 1);
        }
        return arr;
    }

    public static String[] concat(String[] a, String[] b) {
        String[] out = new String[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    private static Field[] collectFields(Class<?> cls, Class<?> targetType) {
        List<Field> found = new ArrayList<>();
        for (Field f : cls.getDeclaredFields()) {
            if (f.getType() == targetType) {
                f.setAccessible(true);
                found.add(f);
            }
        }
        return found.toArray(new Field[0]);
    }
}
