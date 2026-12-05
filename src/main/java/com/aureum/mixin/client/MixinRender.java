package com.aureum.mixin.client;

import com.aureum.AureumMod;
import com.aureum.config.EngineConfig;
import com.aureum.features.emissive.EmissiveTexturesManager;
import com.aureum.features.entitymodels.cem.CemRegistry;
import com.aureum.features.entitymodels.cem.render.CemRenderContext;
import com.aureum.features.entitymodels.random.RandomEntitiesManager;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.entity.Entity;
import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(Render.class)
public abstract class MixinRender<T extends Entity> {
    @Unique
    private Entity aureum$boundEntity;

    @Unique
    private boolean aureum$isMainTexture;

    @WrapMethod(method = "bindEntityTexture", require = 0)
    private boolean aureum$wrapBindEntityTexture(T entity, Operation<Boolean> original) {
        EngineConfig cfg = AureumMod.getConfig();
        boolean cemActive = cfg.enableCem && CemRegistry.getInstance().hasActiveDefinitions();
        boolean randActive = cfg.enableRandomEntities && RandomEntitiesManager.getInstance().hasActiveVariants();
        boolean emissiveActive = cfg.enableEmissiveTextures && EmissiveTexturesManager.getInstance().hasActiveEntityEmissives();
        if (!cemActive && !randActive && !emissiveActive) {
            return original.call(entity);
        }
        Entity prevEntity = this.aureum$boundEntity;
        boolean prevMain = this.aureum$isMainTexture;
        this.aureum$boundEntity = entity;
        this.aureum$isMainTexture = true;
        try {
            return original.call(entity);
        } finally {
            this.aureum$boundEntity = prevEntity;
            this.aureum$isMainTexture = prevMain;
        }
    }

    @WrapMethod(method = "doRender", require = 0)
    private void aureum$wrapDoRender(
            T entity, double x, double y, double z, float entityYaw, float partialTicks, Operation<Void> original
    ) {
        EngineConfig cfg = AureumMod.getConfig();
        boolean cemActive = cfg.enableCem && CemRegistry.getInstance().hasActiveDefinitions();
        boolean randActive = cfg.enableRandomEntities && RandomEntitiesManager.getInstance().hasActiveVariants();
        boolean emissiveActive = cfg.enableEmissiveTextures && EmissiveTexturesManager.getInstance().hasActiveEntityEmissives();
        if (!cemActive && !randActive && !emissiveActive) {
            original.call(entity, x, y, z, entityYaw, partialTicks);
            return;
        }
        Entity prevEntity = this.aureum$boundEntity;
        boolean prevMain = this.aureum$isMainTexture;
        this.aureum$boundEntity = entity;
        this.aureum$isMainTexture = false;
        try {
            original.call(entity, x, y, z, entityYaw, partialTicks);
        } finally {
            this.aureum$boundEntity = prevEntity;
            this.aureum$isMainTexture = prevMain;
        }
    }

    @ModifyVariable(method = "bindTexture", at = @At("HEAD"), argsOnly = true, require = 0)
    private ResourceLocation aureum$resolveEntityTexture(ResourceLocation location) {
        if (location == null) {
            return null;
        }
        EngineConfig cfg = AureumMod.getConfig();
        boolean cemActive = cfg.enableCem && CemRegistry.getInstance().hasActiveDefinitions();
        boolean randActive = cfg.enableRandomEntities && RandomEntitiesManager.getInstance().hasActiveVariants();
        boolean emissiveActive = cfg.enableEmissiveTextures && EmissiveTexturesManager.getInstance().hasActiveEntityEmissives();
        if (!cemActive && !randActive && !emissiveActive) {
            return location;
        }
        Entity entity = this.aureum$boundEntity;
        if (entity == null && cemActive) {
            entity = CemRenderContext.getCurrent().getActiveEntity();
        }
        ResourceLocation resolved = location;
        if (entity != null) {
            if (cemActive) {
                if (this.aureum$isMainTexture) {
                    resolved = CemRegistry.getInstance().resolveCustomTexture(entity, location);
                } else {
                    resolved = CemRegistry.getInstance().resolveRejectedSafeTexture(entity, location);
                }
            }
            if (randActive && resolved == location) {
                resolved = RandomEntitiesManager.getInstance().resolveTexture(entity, location);
            }
        }
        if (cemActive) {
            CemRenderContext.setLastBoundTexture(resolved);
        }
        if (emissiveActive) {
            EmissiveTexturesManager.getInstance().setLastBoundEntityTexture(resolved);
        }
        return resolved;
    }
}
