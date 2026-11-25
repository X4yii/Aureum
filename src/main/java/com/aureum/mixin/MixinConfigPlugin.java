package com.aureum.mixin;

import com.aureum.compat.IncompatibleModRegistry;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

public final class MixinConfigPlugin implements IMixinConfigPlugin {
    private static volatile boolean mixinsEnabled = true;

    @Override
    public void onLoad(String mixinPackage) {
        if (isDedicatedServer()) {
            mixinsEnabled = false;
            return;
        }
        List<IncompatibleModRegistry.IncompatibleEntry> conflicts =
                IncompatibleModRegistry.scanAndRecordConflicts(resolveConfigDir(), true);
        if (!conflicts.isEmpty()) {
            mixinsEnabled = false;
            return;
        }
        mixinsEnabled = true;
        try {
            Mixins.registerErrorHandlerClass("com.aureum.mixin.AureumMixinErrorHandler");
        } catch (Throwable ignored) {
        }
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return mixinsEnabled;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    public static boolean areMixinsEnabled() {
        return mixinsEnabled;
    }

    private static boolean isDedicatedServer() {
        try {
            return net.minecraftforge.fml.relauncher.FMLLaunchHandler.side()
                    == net.minecraftforge.fml.relauncher.Side.SERVER;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Path resolveConfigDir() {
        try {
            File home = net.minecraft.launchwrapper.Launch.minecraftHome;
            if (home != null) {
                return home.toPath().resolve("config");
            }
        } catch (Throwable ignored) {
        }
        return Path.of("config");
    }
}
