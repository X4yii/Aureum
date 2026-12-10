package com.aureum.mixin.client;

import com.aureum.AureumMod;
import com.aureum.config.EngineConfig;
import com.aureum.core.FastEntityUnload;
import com.aureum.engine.WorldRenderer;
import com.aureum.features.colormaps.CustomColormapManager;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Collection;
import java.util.List;

@Mixin(World.class)
public abstract class MixinWorld {
    @Inject(method = "getCombinedLight", at = @At("RETURN"), cancellable = true, require = 1)
    private void aureum$applyDynamicLightToEntities(BlockPos pos, int lightValue, CallbackInfoReturnable<Integer> cir) {
        if (!WorldRenderer.hasActiveEntityDynamicLights()) {
            return;
        }
        World self = (World) (Object) this;
        if (!self.isRemote) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        if (mc == null || !mc.isCallingFromMinecraftThread()) {
            return;
        }
        WorldRenderer renderer = WorldRenderer.getInstance();
        if (!renderer.isApplyingEntityDynamicLight() || renderer.isSamplingStaticLightOnly() || pos == null) {
            return;
        }
        int dynCoord = renderer.getDynamicLightLightmapCoordAt(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        if (dynCoord <= 0) {
            return;
        }
        int combined = cir.getReturnValueI();
        int updated = com.aureum.features.dynamiclights.DynamicLightSampler.combineLightmapCoord(combined, dynCoord);
        if (updated != combined) {
            cir.setReturnValue(updated);
        }
    }

    @Inject(method = "getSkyColorBody", at = @At("RETURN"), cancellable = true, remap = false, require = 0)
    private void aureum$applyCustomSkyColormap(Entity entityIn, float partialTicks, CallbackInfoReturnable<Vec3d> cir) {
        EngineConfig cfg = AureumMod.getConfig();
        if (cfg == null || !cfg.enableCustomColormaps || !CustomColormapManager.getInstance().hasSkyColormaps()) {
            return;
        }
        World self = (World) (Object) this;
        if (!self.isRemote || entityIn == null) {
            return;
        }
        int y = Math.max(0, Math.min(255, (int) Math.floor(entityIn.posY)));
        int rgb = CustomColormapManager.getInstance().resolveSkyColor(
                self.provider.getDimension(),
                self.getBiome(entityIn.getPosition()),
                y
        );
        if (rgb >= 0) {
            Vec3d vanilla = cir.getReturnValue();
            if (vanilla == null) {
                return;
            }
            float celestial = self.getCelestialAngle(partialTicks);
            float brightness = Math.max(0.0f, Math.min(1.0f, (float) Math.cos(celestial * (Math.PI * 2.0)) * 2.0f + 0.5f));
            double r = (((rgb >> 16) & 0xFF) / 255.0) * brightness;
            double g = (((rgb >> 8) & 0xFF) / 255.0) * brightness;
            double b = ((rgb & 0xFF) / 255.0) * brightness;

            float rain = self.getRainStrength(partialTicks);
            if (rain > 0.0f) {
                double luma = (r * 0.30 + g * 0.59 + b * 0.11) * 0.6;
                double k = 1.0 - rain * 0.75;
                r = r * k + luma * (1.0 - k);
                g = g * k + luma * (1.0 - k);
                b = b * k + luma * (1.0 - k);
            }
            float thunder = self.getThunderStrength(partialTicks);
            if (thunder > 0.0f) {
                double luma = (r * 0.30 + g * 0.59 + b * 0.11) * 0.2;
                double k = 1.0 - thunder * 0.75;
                r = r * k + luma * (1.0 - k);
                g = g * k + luma * (1.0 - k);
                b = b * k + luma * (1.0 - k);
            }
            if (self.getLastLightningBolt() > 0) {
                float flash = Math.min(1.0f, (self.getLastLightningBolt() - partialTicks) * 0.45f);
                r = r * (1.0 - flash) + 0.8 * flash;
                g = g * (1.0 - flash) + 0.8 * flash;
                b = b * (1.0 - flash) + 1.0 * flash;
            }
            cir.setReturnValue(new Vec3d(r, g, b));
        }
    }

    @WrapOperation(
            method = "updateEntities",
            at = @At(value = "INVOKE", target = "Ljava/util/List;removeAll(Ljava/util/Collection;)Z"),
            require = 1
    )
    private boolean aureum$fastRemoveUnloadedEntities(List<Object> list, Collection<?> toRemove, Operation<Boolean> original) {
        World self = (World) (Object) this;
        if (self.isRemote
                && AureumMod.getConfig().enableFastEntityUnload
                && !FastEntityUnload.isExternalUnloadModPresent()
                && toRemove != null
                && toRemove.size() > 8) {
            try {
                return FastEntityUnload.removeAllFast(list, toRemove);
            } catch (Throwable ignored) {
            }
        }
        return original.call(list, toRemove);
    }
}
