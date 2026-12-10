package com.aureum.compat.ecosystem;

import com.aureum.AureumMod;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;

public final class ExternalSpriteSyncBridge {
    private static final String[][] CANDIDATES = {
            {"Chibi/LoliASM", "zone.rong.loliasm.client.sprite.ondemand.IAnimatedSpriteActivator", "setActive"},
            {"NormalASM", "mirror.normalasm.client.sprite.ondemand.IAnimatedSpriteActivator", "setActive"},
            {"FermiumASM", "fermiumasm.client.sprite.ondemand.IAnimatedSpriteActivator", "setActive"},
            {"VintageFix", "org.embeddedt.vintagefix.render.ExtendedTextureAtlasSprite", "vfix$setActive"}
    };

    private static volatile SpriteActivator[] activators;

    private ExternalSpriteSyncBridge() {
    }

    public static void init() {
        resolveActivators();
    }

    public static boolean isActive() {
        return resolveActivators().length > 0;
    }

    public static String statusSummary() {
        SpriteActivator[] list = resolveActivators();
        if (list.length == 0) {
            return "None";
        }
        StringJoiner joiner = new StringJoiner(", ");
        for (SpriteActivator act : list) {
            joiner.add(act.label);
        }
        boolean enabled = AureumMod.getConfig().enableExternalSpriteSync;
        return joiner + (enabled ? " (Active)" : " (Paused)");
    }

    public static void activate(TextureAtlasSprite sprite) {
        if (sprite == null) {
            return;
        }
        SpriteActivator[] list = resolveActivators();
        for (int i = 0; i < list.length; i++) {
            list[i].activate(sprite);
        }
    }

    private static SpriteActivator[] resolveActivators() {
        SpriteActivator[] current = activators;
        if (current != null) {
            return current;
        }
        return initialize();
    }

    private static synchronized SpriteActivator[] initialize() {
        if (activators != null) {
            return activators;
        }
        ClassLoader cl = ExternalSpriteSyncBridge.class.getClassLoader();
        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
        List<SpriteActivator> found = new ArrayList<>(4);
        for (String[] candidate : CANDIDATES) {
            try {
                Class<?> iface = Class.forName(candidate[1], false, cl);
                Method m = iface.getMethod(candidate[2], boolean.class);
                MethodHandle mh = lookup.unreflect(m);
                found.add(new SpriteActivator(candidate[0], iface, mh));
            } catch (Throwable ignored) {
            }
        }
        SpriteActivator[] resolved = found.toArray(new SpriteActivator[0]);
        activators = resolved;
        if (resolved.length > 0) {
            AureumMod.LOGGER.info("External animated sprite sync active: {}", statusSummary());
        }
        return resolved;
    }

    static void overrideForTesting(SpriteActivator[] custom) {
        activators = custom != null ? custom : new SpriteActivator[0];
    }

    static void resetForTesting() {
        activators = null;
    }

    static final class SpriteActivator {
        final String label;
        final Class<?> iface;
        final MethodHandle setActiveHandle;
        private volatile boolean failed;

        SpriteActivator(String label, Class<?> iface, MethodHandle setActiveHandle) {
            this.label = label;
            this.iface = iface;
            this.setActiveHandle = setActiveHandle;
        }

        void activate(TextureAtlasSprite sprite) {
            if (failed || !iface.isInstance(sprite)) {
                return;
            }
            try {
                setActiveHandle.invoke(sprite, true);
            } catch (Throwable t) {
                failed = true;
                AureumMod.LOGGER.warn("External sprite activation failed for {}; disabling hook.", label, t);
            }
        }
    }
}
