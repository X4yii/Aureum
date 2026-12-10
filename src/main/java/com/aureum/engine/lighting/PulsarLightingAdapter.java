package com.aureum.engine.lighting;

import com.aureum.AureumMod;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.util.Map;

public final class PulsarLightingAdapter implements LightingEngineBridge {
    private static final String PULSAR_CHUNK = "com.sumirelabs.pulsar.light.PulsarChunk";
    private static final String SWMR_NIBBLE = "com.sumirelabs.pulsar.light.SWMRNibbleArray";
    private static final String FACE_LIGHT_INFO = "com.sumirelabs.pulsar.light.FaceLightInfo";
    private static final String SMOOTH_LIGHT_OCCLUSION = "com.sumirelabs.pulsar.light.SmoothLightOcclusion";
    private static final String RGB_CLIENT = "com.sumirelabs.pulsar.rgb.RgbClient";
    private static final String RGB_AMBIENT_FLOOR = "com.sumirelabs.pulsar.rgb.RgbAmbientFloor";
    private static final String RGB_SHADER_RUNTIME = "com.sumirelabs.pulsar.rgb.RgbShaderRuntime";
    private static final String DYNAMIC_LIGHT_CLIENT = "com.sumirelabs.pulsar.dynamic.DynamicLightClient";

    private final Class<?> pulsarChunkClass;
    private final MethodHandle getBlockNibblesHandle;
    private final MethodHandle getSkyNibblesHandle;
    private final MethodHandle isNullVisibleHandle;
    private final MethodHandle isFullVisibleHandle;
    private final MethodHandle getVisibleDataHandle;

    private final Class<?> faceLightInfoClass;
    private final MethodHandle faceUseNeighborHandle;
    private final MethodHandle faceGetOpacityHandle;

    private final MethodHandle hiddenSamplesHandle;
    private final MethodHandle limitLightHandle;

    private final MethodHandle rgbActiveHandle;
    private final MethodHandle rgbSkyActiveHandle;
    private final MethodHandle rgbTintAbgrHandle;
    private final MethodHandle rgbAmbientPreserveHandle;
    private final MethodHandle rgbShaderActiveHandle;

    private final MethodHandle dynBeginMeshHandle;
    private final MethodHandle dynVisualFieldsHandle;
    private final MethodHandle dynModeHandle;
    private final MethodHandle dynLightHandle;
    private final MethodHandle dynSampleSurfaceHandle;
    private final MethodHandle dynSurfaceBrightnessHandle;

    private volatile boolean nibbleFailed;
    private volatile boolean faceLightFailed;
    private volatile boolean occlusionFailed;
    private volatile boolean rgbFailed;
    private volatile boolean dynFailed;

    private PulsarLightingAdapter(
            Class<?> pulsarChunkClass,
            MethodHandle getBlockNibblesHandle,
            MethodHandle getSkyNibblesHandle,
            MethodHandle isNullVisibleHandle,
            MethodHandle isFullVisibleHandle,
            MethodHandle getVisibleDataHandle,
            Class<?> faceLightInfoClass,
            MethodHandle faceUseNeighborHandle,
            MethodHandle faceGetOpacityHandle,
            MethodHandle hiddenSamplesHandle,
            MethodHandle limitLightHandle,
            MethodHandle rgbActiveHandle,
            MethodHandle rgbSkyActiveHandle,
            MethodHandle rgbTintAbgrHandle,
            MethodHandle rgbAmbientPreserveHandle,
            MethodHandle rgbShaderActiveHandle,
            MethodHandle dynBeginMeshHandle,
            MethodHandle dynVisualFieldsHandle,
            MethodHandle dynModeHandle,
            MethodHandle dynLightHandle,
            MethodHandle dynSampleSurfaceHandle,
            MethodHandle dynSurfaceBrightnessHandle
    ) {
        this.pulsarChunkClass = pulsarChunkClass;
        this.getBlockNibblesHandle = getBlockNibblesHandle;
        this.getSkyNibblesHandle = getSkyNibblesHandle;
        this.isNullVisibleHandle = isNullVisibleHandle;
        this.isFullVisibleHandle = isFullVisibleHandle;
        this.getVisibleDataHandle = getVisibleDataHandle;
        this.faceLightInfoClass = faceLightInfoClass;
        this.faceUseNeighborHandle = faceUseNeighborHandle;
        this.faceGetOpacityHandle = faceGetOpacityHandle;
        this.hiddenSamplesHandle = hiddenSamplesHandle;
        this.limitLightHandle = limitLightHandle;
        this.rgbActiveHandle = rgbActiveHandle;
        this.rgbSkyActiveHandle = rgbSkyActiveHandle;
        this.rgbTintAbgrHandle = rgbTintAbgrHandle;
        this.rgbAmbientPreserveHandle = rgbAmbientPreserveHandle;
        this.rgbShaderActiveHandle = rgbShaderActiveHandle;
        this.dynBeginMeshHandle = dynBeginMeshHandle;
        this.dynVisualFieldsHandle = dynVisualFieldsHandle;
        this.dynModeHandle = dynModeHandle;
        this.dynLightHandle = dynLightHandle;
        this.dynSampleSurfaceHandle = dynSampleSurfaceHandle;
        this.dynSurfaceBrightnessHandle = dynSurfaceBrightnessHandle;
    }

    public static PulsarLightingAdapter tryCreate() {
        ClassLoader cl = PulsarLightingAdapter.class.getClassLoader();
        Class<?> chunkCls = loadOptional(PULSAR_CHUNK, cl);
        if (chunkCls == null) {
            return null;
        }
        MethodHandles.Lookup lookup = MethodHandles.publicLookup();

        MethodHandle getBlockNibbles = findHandle(lookup, chunkCls, "pulsar$getBlockNibbles");
        MethodHandle getSkyNibbles = findHandle(lookup, chunkCls, "pulsar$getSkyNibbles");
        Class<?> swmrCls = loadOptional(SWMR_NIBBLE, cl);
        MethodHandle isNullVisible = findHandle(lookup, swmrCls, "isNullNibbleVisible");
        MethodHandle isFullVisible = findHandle(lookup, swmrCls, "isFullVisible");
        MethodHandle getVisibleData = findHandle(lookup, swmrCls, "getVisibleData");

        Class<?> faceCls = loadOptional(FACE_LIGHT_INFO, cl);
        MethodHandle faceNeighbor = findHandle(lookup, faceCls, "pulsar$useNeighborBrightness",
                EnumFacing.class, IBlockAccess.class, BlockPos.class);
        MethodHandle faceOpacity = findHandle(lookup, faceCls, "pulsar$getLightOpacity",
                EnumFacing.class, IBlockAccess.class, BlockPos.class);

        Class<?> occCls = loadOptional(SMOOTH_LIGHT_OCCLUSION, cl);
        MethodHandle hiddenSamples = findHandle(lookup, occCls, "hiddenSamples",
                IBlockAccess.class, int.class, int.class, int.class,
                EnumFacing.class, int.class, int.class, BlockPos.MutableBlockPos.class);
        MethodHandle limitLight = findHandle(lookup, occCls, "limitLight", int.class, int.class);

        Class<?> rgbCls = loadOptional(RGB_CLIENT, cl);
        MethodHandle rgbActive = findHandle(lookup, rgbCls, "active");
        MethodHandle rgbSkyActive = findHandle(lookup, rgbCls, "skyActive");
        MethodHandle rgbTintAbgr = findHandle(lookup, rgbCls, "tintAbgr",
                int.class, double.class, double.class, double.class, float[].class);

        Class<?> floorCls = loadOptional(RGB_AMBIENT_FLOOR, cl);
        MethodHandle floorPreserve = findHandle(lookup, floorCls, "preserve",
                int.class, int.class, float.class, float.class);

        Class<?> shaderCls = loadOptional(RGB_SHADER_RUNTIME, cl);
        MethodHandle shaderActive = findHandle(lookup, shaderCls, "active");

        Class<?> dynCls = loadOptional(DYNAMIC_LIGHT_CLIENT, cl);
        MethodHandle dynBeginMesh = findHandle(lookup, dynCls, "beginMesh");
        MethodHandle dynVisualFields = findHandle(lookup, dynCls, "visualFields");
        MethodHandle dynMode = findHandle(lookup, dynCls, "mode");
        MethodHandle dynLight = findHandle(lookup, dynCls, "light", World.class, int.class, int.class, int.class);
        MethodHandle dynSampleSurface = findHandle(lookup, dynCls, "sampleSurface",
                double.class, double.class, double.class, int.class, int.class, int.class, float[].class);
        MethodHandle dynSurfaceBrightness = findHandle(lookup, dynCls, "surfaceBrightness", float[].class);

        return new PulsarLightingAdapter(
                chunkCls, getBlockNibbles, getSkyNibbles, isNullVisible, isFullVisible, getVisibleData,
                faceCls, faceNeighbor, faceOpacity,
                hiddenSamples, limitLight,
                rgbActive, rgbSkyActive, rgbTintAbgr, floorPreserve, shaderActive,
                dynBeginMesh, dynVisualFields, dynMode, dynLight, dynSampleSurface, dynSurfaceBrightness
        );
    }

    private static Class<?> loadOptional(String name, ClassLoader cl) {
        try {
            return Class.forName(name, false, cl);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static MethodHandle findHandle(MethodHandles.Lookup lookup, Class<?> cls, String name, Class<?>... params) {
        if (cls == null) {
            return null;
        }
        try {
            Method m = cls.getMethod(name, params);
            return lookup.unreflect(m);
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    public String name() {
        return "Pulsar";
    }

    @Override
    public String statusSummary() {
        boolean rgb = isColoredLightingActive();
        boolean dyn = isExternalDynamicLightingActive();
        if (rgb && dyn) {
            return "Pulsar (RGB + DynLights)";
        }
        if (rgb) {
            return "Pulsar (RGB)";
        }
        if (dyn) {
            return "Pulsar (DynLights)";
        }
        return "Pulsar (SWMR)";
    }

    @Override
    public boolean handlesClientRelight() {
        return true;
    }

    @Override
    public byte[] resolveSectionLightData(
            Chunk chunk,
            ExtendedBlockStorage storage,
            int sectionY,
            EnumSkyBlock type,
            boolean hasSky
    ) {
        if (type == EnumSkyBlock.SKY && !hasSky) {
            return null;
        }
        if (!nibbleFailed && chunk != null && pulsarChunkClass.isInstance(chunk)
                && isNullVisibleHandle != null && isFullVisibleHandle != null && getVisibleDataHandle != null) {
            MethodHandle getter = type == EnumSkyBlock.SKY ? getSkyNibblesHandle : getBlockNibblesHandle;
            if (getter != null) {
                try {
                    Object[] nibbles = (Object[]) getter.invoke(chunk);
                    if (nibbles != null && nibbles.length > 0) {
                        int idx = resolveLightSectionIndex(nibbles.length, sectionY);
                        if (idx >= 0 && idx < nibbles.length) {
                            Object nibble = nibbles[idx];
                            if (nibble == null || (boolean) isNullVisibleHandle.invoke(nibble)) {
                                return type == EnumSkyBlock.BLOCK ? ZERO_LIGHT_BYTES : null;
                            }
                            if ((boolean) isFullVisibleHandle.invoke(nibble)) {
                                return FULL_LIGHT_BYTES;
                            }
                            byte[] visible = (byte[]) getVisibleDataHandle.invoke(nibble);
                            if (visible != null && visible.length == 2048) {
                                return visible;
                            }
                        }
                    }
                } catch (Throwable t) {
                    nibbleFailed = true;
                    AureumMod.LOGGER.warn("Pulsar SWMR nibble read failed; falling back to vanilla nibble arrays.", t);
                }
            }
        }
        return VanillaLightingAdapter.INSTANCE.resolveSectionLightData(chunk, storage, sectionY, type, hasSky);
    }

    static int resolveLightSectionIndex(int nibbleArrayLength, int sectionY) {
        if (nibbleArrayLength == 18) {
            return sectionY + 1;
        }
        if (nibbleArrayLength == 16) {
            return sectionY;
        }
        return sectionY + 1;
    }

    @Override
    public boolean hasDirectionalLighting() {
        return !faceLightFailed && faceLightInfoClass != null
                && faceUseNeighborHandle != null
                && faceGetOpacityHandle != null;
    }

    @Override
    public boolean useDirectionalNeighborBrightness(
            IBlockState state,
            EnumFacing facing,
            IBlockAccess access,
            BlockPos pos
    ) {
        if (state == null) {
            return false;
        }
        if (hasDirectionalLighting() && facing != null && faceLightInfoClass.isInstance(state)) {
            try {
                return (boolean) faceUseNeighborHandle.invoke(state, facing, access, pos);
            } catch (Throwable t) {
                faceLightFailed = true;
                AureumMod.LOGGER.debug("Pulsar FaceLightInfo neighbor brightness disabled.", t);
            }
        }
        return state.useNeighborBrightness();
    }

    @Override
    public int getDirectionalLightOpacity(
            IBlockState state,
            EnumFacing facing,
            IBlockAccess access,
            BlockPos pos
    ) {
        if (state == null) {
            return 0;
        }
        if (hasDirectionalLighting() && facing != null && faceLightInfoClass.isInstance(state)) {
            try {
                return (int) faceGetOpacityHandle.invoke(state, facing, access, pos);
            } catch (Throwable t) {
                faceLightFailed = true;
                AureumMod.LOGGER.debug("Pulsar FaceLightInfo opacity disabled.", t);
            }
        }
        return state.getLightOpacity(access, pos);
    }

    @Override
    public boolean blocksNeighborCavityLight(
            IBlockState neighborState,
            IBlockAccess access,
            BlockPos neighborPos,
            EnumFacing towardSelf
    ) {
        if (neighborState == null || towardSelf == null) {
            return false;
        }
        return neighborState.getLightOpacity(access, neighborPos) >= 15
                && neighborState.isSideSolid(access, neighborPos, towardSelf);
    }

    @Override
    public int ambientOcclusionEmission(int lightValue) {
        if (lightValue <= 1) {
            return 0;
        }
        return Math.min(lightValue - 1, 15);
    }

    @Override
    public boolean hasSmoothLightOcclusion() {
        return !occlusionFailed && hiddenSamplesHandle != null && limitLightHandle != null;
    }

    @Override
    public int hiddenSmoothLightSamples(
            IBlockAccess access,
            int worldX,
            int worldY,
            int worldZ,
            EnumFacing normal,
            int cornerIndex,
            int emissiveMask,
            BlockPos.MutableBlockPos scratch
    ) {
        if (!hasSmoothLightOcclusion() || access == null || normal == null) {
            return 0;
        }
        try {
            return (int) hiddenSamplesHandle.invoke(
                    access, worldX, worldY, worldZ, normal, cornerIndex, emissiveMask, scratch
            );
        } catch (Throwable t) {
            occlusionFailed = true;
            AureumMod.LOGGER.debug("Pulsar SmoothLightOcclusion probe disabled.", t);
            return 0;
        }
    }

    @Override
    public int limitSmoothLight(int sample, int center) {
        if (!hasSmoothLightOcclusion()) {
            return sample;
        }
        try {
            return (int) limitLightHandle.invoke(sample, center);
        } catch (Throwable t) {
            occlusionFailed = true;
            return sample;
        }
    }

    @Override
    public int sampleDynamicBlockLight(World world, int worldX, int worldY, int worldZ) {
        if (dynFailed || dynLightHandle == null || world == null) {
            return 0;
        }
        try {
            return (int) dynLightHandle.invoke(world, worldX, worldY, worldZ);
        } catch (Throwable t) {
            dynFailed = true;
            return 0;
        }
    }

    @Override
    public boolean isExternalDynamicLightingActive() {
        if (dynFailed || dynModeHandle == null) {
            return false;
        }
        try {
            Object mode = dynModeHandle.invoke();
            return mode != null && !"OFF".equals(mode.toString());
        } catch (Throwable t) {
            dynFailed = true;
            return false;
        }
    }

    @Override
    public boolean isColoredLightingActive() {
        if (rgbFailed || rgbActiveHandle == null) {
            return false;
        }
        try {
            if (rgbShaderActiveHandle != null && (boolean) rgbShaderActiveHandle.invoke()) {
                return false;
            }
            if ((boolean) rgbActiveHandle.invoke()) {
                return true;
            }
            return rgbSkyActiveHandle != null && (boolean) rgbSkyActiveHandle.invoke();
        } catch (Throwable t) {
            rgbFailed = true;
            return false;
        }
    }

    @Override
    public MeshLightContext beginMeshScope(World world, int baseX, int baseY, int baseZ) {
        AutoCloseable scope = null;
        if (!dynFailed && dynBeginMeshHandle != null) {
            try {
                scope = (AutoCloseable) dynBeginMeshHandle.invoke();
            } catch (Throwable t) {
                dynFailed = true;
            }
        }
        boolean shaderOwned = false;
        if (!rgbFailed && rgbShaderActiveHandle != null) {
            try {
                shaderOwned = (boolean) rgbShaderActiveHandle.invoke();
            } catch (Throwable t) {
                rgbFailed = true;
            }
        }
        boolean rgbTint = !shaderOwned && isColoredLightingActive() && rgbTintAbgrHandle != null;
        boolean dynSurface = false;
        if (!shaderOwned && !dynFailed && dynVisualFieldsHandle != null
                && dynSampleSurfaceHandle != null && dynSurfaceBrightnessHandle != null) {
            try {
                Object map = dynVisualFieldsHandle.invoke();
                dynSurface = map instanceof Map<?, ?> m && !m.isEmpty();
            } catch (Throwable t) {
                dynFailed = true;
            }
        }
        if (scope == null && !rgbTint && !dynSurface) {
            return MeshLightContext.NO_OP;
        }
        return new PulsarMeshLightContext(scope, rgbTint, dynSurface, baseX, baseY, baseZ);
    }

    private final class PulsarMeshLightContext implements MeshLightContext {
        private final AutoCloseable scope;
        private final boolean rgbTint;
        private final boolean dynSurface;
        private final int originX;
        private final int originY;
        private final int originZ;

        private PulsarMeshLightContext(
                AutoCloseable scope,
                boolean rgbTint,
                boolean dynSurface,
                int originX,
                int originY,
                int originZ
        ) {
            this.scope = scope;
            this.rgbTint = rgbTint;
            this.dynSurface = dynSurface;
            this.originX = originX;
            this.originY = originY;
            this.originZ = originZ;
        }

        @Override
        public boolean hasPerVertexShading() {
            return rgbTint || dynSurface;
        }

        @Override
        public boolean hasDynamicSurfaceLight() {
            return dynSurface;
        }

        @Override
        public boolean hasRgbTint() {
            return rgbTint;
        }

        @Override
        public int baseX() {
            return originX;
        }

        @Override
        public int baseY() {
            return originY;
        }

        @Override
        public int baseZ() {
            return originZ;
        }

        @Override
        public float sampleSurfaceLight(double wx, double wy, double wz, int nx, int ny, int nz, float[] scratch4) {
            if (!dynSurface || dynFailed) {
                return 0.0f;
            }
            try {
                dynSampleSurfaceHandle.invoke(wx, wy, wz, nx, ny, nz, scratch4);
                return (float) dynSurfaceBrightnessHandle.invoke(scratch4);
            } catch (Throwable t) {
                dynFailed = true;
                return 0.0f;
            }
        }

        @Override
        public int tintVertexAbgr(
                int materialAbgr,
                double wx,
                double wy,
                double wz,
                float[] surfaceLight4,
                int blockLight255,
                int skyLight255
        ) {
            if (!rgbTint || rgbFailed) {
                return materialAbgr;
            }
            try {
                int tinted = (int) rgbTintAbgrHandle.invoke(materialAbgr, wx, wy, wz, surfaceLight4);
                if (rgbAmbientPreserveHandle != null) {
                    tinted = (int) rgbAmbientPreserveHandle.invoke(
                            materialAbgr,
                            tinted,
                            blockLight255 / 17.0f,
                            skyLight255 / 17.0f
                    );
                }
                return tinted;
            } catch (Throwable t) {
                rgbFailed = true;
                return materialAbgr;
            }
        }

        @Override
        public void close() {
            if (scope != null) {
                try {
                    scope.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }
}
