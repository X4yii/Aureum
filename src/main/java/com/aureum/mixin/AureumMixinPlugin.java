package com.aureum.mixin;

import com.aureum.AureumMod;
import com.aureum.config.AureumConfig;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Set;

public final class AureumMixinPlugin implements IMixinConfigPlugin {
    private AureumConfig earlyConfig;

    @Override
    public void onLoad(String mixinPackage) {
        Path cfgPath = Paths.get("config", "aureum.json");
        earlyConfig = AureumConfig.loadOrCreate(cfgPath);
        AureumMod.setEarlyConfig(earlyConfig);
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        AureumConfig cfg = earlyConfig != null ? earlyConfig : AureumMod.getConfig();
        if (mixinClassName.endsWith("MixinRenderGlobal") || mixinClassName.endsWith("MixinWorldClient")) {
            return cfg.enableChunkRenderer;
        }
        return true;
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
}
