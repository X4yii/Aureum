package com.aureum.features;

import com.aureum.config.AureumConfig;
import com.aureum.core.DynamicFpsController;
import com.aureum.core.particle.ParticleCullingManager;
import com.aureum.engine.culling.FrustumCuller;
import com.aureum.engine.pipeline.particle.FastParticleRenderer;
import com.aureum.features.animations.SmartAnimationTracker;
import com.aureum.features.dynamiclights.DynamicLightManager;
import com.aureum.features.dynamiclights.DynamicLightRegistry;
import com.aureum.features.zoom.ZoomController;
import com.aureum.gui.FpsHud;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.entity.Entity;
import net.minecraft.entity.monster.EntityBlaze;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class Phase3FeaturesTest {
    @Test
    void dynamicFpsResolvesFocusAndMinimizedLimits() {
        assertEquals(120, DynamicFpsController.resolveTargetFps(true, true, true, 15, 5, 120));
        assertEquals(15, DynamicFpsController.resolveTargetFps(true, false, true, 15, 5, 120));
        assertEquals(5, DynamicFpsController.resolveTargetFps(true, false, false, 15, 5, 120));
        assertEquals(120, DynamicFpsController.resolveTargetFps(false, false, false, 15, 5, 120));
        assertEquals(10, DynamicFpsController.resolveTargetFps(true, false, true, 15, 5, 10));
    }

    @Test
    void particleCullingRejectsDistantOrOutOfFrustumParticles() {
        FrustumCuller frustum = new FrustumCuller();
        float[] identity = {
                1, 0, 0, 0,
                0, 1, 0, 0,
                0, 0, 1, 0,
                0, 0, 0, 1
        };
        frustum.setFromMatrix(identity);

        assertTrue(ParticleCullingManager.isParticleVisible(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, frustum));
        assertFalse(ParticleCullingManager.isParticleVisible(100.0, 0.0, 0.0, 0.0, 0.0, 0.0, frustum));
        assertFalse(ParticleCullingManager.isParticleVisible(5.0, 0.0, 0.0, 0.0, 0.0, 0.0, frustum));
    }

    @Test
    void smartAnimationTrackerTracksVisibleBitSet() {
        SmartAnimationTracker.reset();
        SmartAnimationTracker.beginVisibleCollection();
        assertFalse(SmartAnimationTracker.isSpriteMarkedVisible(3));

        SmartAnimationTracker.markVisible(new int[]{1, 3, 7});
        assertTrue(SmartAnimationTracker.isSpriteMarkedVisible(1));
        assertTrue(SmartAnimationTracker.isSpriteMarkedVisible(3));
        assertTrue(SmartAnimationTracker.isSpriteMarkedVisible(7));
        assertFalse(SmartAnimationTracker.isSpriteMarkedVisible(2));

        SmartAnimationTracker.beginVisibleCollection();
        assertFalse(SmartAnimationTracker.isSpriteMarkedVisible(3));
    }

    @Test
    void dynamicLightManagerKeepsClosestLightsWithinLimit() {
        DynamicLightManager manager = new DynamicLightManager();
        manager.addLight(10, 0, 0, 15, 100.0, 2);
        manager.addLight(20, 0, 0, 12, 400.0, 2);
        manager.addLight(2, 0, 0, 14, 4.0, 2);

        assertEquals(2, manager.getActiveCount());
        boolean hasClose = manager.getPosX(0) == 2.0 || manager.getPosX(1) == 2.0;
        boolean hasMid = manager.getPosX(0) == 10.0 || manager.getPosX(1) == 10.0;
        assertTrue(hasClose);
        assertTrue(hasMid);
        assertTrue(manager.getDynamicLightLevelAt(2.5, 0.0, 0.0) >= 12);
        assertEquals(0, manager.getDynamicLightLevelAt(500.0, 0.0, 0.0));
        assertEquals(0.5, DynamicLightManager.ENTITY_FEET_Y_OFFSET, 1e-6);

        // Exact 1:1 parity between floor vertices (y=64.0) and tall grass tips (y=65.0) for a torch at (0.5, 64.5, 0.5):
        // Center of torch block reaches full level 14.0 on both floor and tall grass tips
        assertEquals(14.0f, DynamicLightManager.evalTorchSmoothLight(0.5f, 64.0f, 0.5f, 0.5f, 64.5f, 0.5f, 14.0f), 1e-4f);
        assertEquals(14.0f, DynamicLightManager.evalTorchSmoothLight(0.5f, 65.0f, 0.5f, 0.5f, 64.5f, 0.5f, 14.0f), 1e-4f);
        // Any point (x, z) has identical brightness at floor (y=64.0) and tall grass top (y=65.0)
        float floorAt2 = DynamicLightManager.evalTorchSmoothLight(2.0f, 64.0f, 1.0f, 0.5f, 64.5f, 0.5f, 14.0f);
        float grassTopAt2 = DynamicLightManager.evalTorchSmoothLight(2.0f, 65.0f, 1.0f, 0.5f, 64.5f, 0.5f, 14.0f);
        assertEquals(floorAt2, grassTopAt2, 1e-5f);
        assertEquals(13.0f, floorAt2, 0.15f);
    }

    @Test
    void fpsHudSwitchingSimpleToAdvancedNeverThrowsOutOfBounds() {
        // Even if stale SIMPLE text ("120 FPS") is passed while in ADVANCED mode, it must never throw StringIndexOutOfBoundsException
        assertNull(FpsHud.extractAdvancedLeadText(AureumConfig.FpsDisplayMode.ADVANCED, "120 FPS"));
        assertEquals("120 FPS", FpsHud.extractAdvancedLeadText(
                AureumConfig.FpsDisplayMode.ADVANCED, "120 FPS | 1% 95 | 8.3 ms (P95 10.1)"));
        assertNull(FpsHud.extractAdvancedLeadText(
                AureumConfig.FpsDisplayMode.SIMPLE, "120 FPS | 1% 95 | 8.3 ms (P95 10.1)"));
    }

    @Test
    void dynamicLightRegistryResolvesSubclassHierarchy() {
        class CustomModBlaze extends EntityBlaze {
            CustomModBlaze() { super(null); }
        }
        assertTrue(DynamicLightRegistry.hasEntityLightProvider(EntityBlaze.class));
        assertTrue(DynamicLightRegistry.hasEntityLightProvider(CustomModBlaze.class));
        assertFalse(DynamicLightRegistry.hasEntityLightProvider(Entity.class));
    }

    @Test
    void dynamicLightSectionMaskHandlesBoundariesNegativeCoordsAndOverflow() {
        DynamicLightManager empty = new DynamicLightManager();
        assertEquals(0, empty.computeSectionLightMask(0, 0, 0));

        DynamicLightManager manager = new DynamicLightManager();
        // Light 0: level 15 -> radius 15.5, placed at (-32 + 16 + 15.5, 8, -64 + 8) = (-0.5, 8, -56)
        // Exact boundary of section [-32..-16, 0..16, -64..-48]
        manager.addLight(-0.5, 8.0, -56.0, 15, 1.0, 64);
        assertEquals(1, manager.computeSectionLightMask(-32, 0, -64));
        // 0.01 blocks further away -> outside
        assertEquals(0, manager.computeSectionLightMask(-32, 0, -64 - 16) & 1);

        // Fill indices 1..30 far away, then index 31..35 near (500, 64, 500)
        for (int i = 1; i <= 30; i++) {
            manager.addLight(10000.0 + i, 64.0, 10000.0, 15, 100.0 + i, 64);
        }
        int mask31 = manager.computeSectionLightMask(500, 64, 500);
        assertEquals(0, mask31);

        // Light #30 (index 30, 31st light) -> bit 30, no overflow bit
        DynamicLightManager thirtyOne = new DynamicLightManager();
        for (int i = 0; i < 30; i++) {
            thirtyOne.addLight(10000.0, 64.0, 10000.0, 15, 100.0, 64);
        }
        thirtyOne.addLight(508.0, 72.0, 508.0, 15, 1.0, 64);
        assertEquals(1 << 30, thirtyOne.computeSectionLightMask(500, 64, 500));

        // Light #35 (index 35) -> sets overflow bit 31 without setting bits 0..30
        manager.addLight(508.0, 72.0, 508.0, 15, 2.0, 64);
        assertEquals(0x80000000, manager.computeSectionLightMask(500, 64, 500));
        // Region containing section (500, 64, 500): regionX = 31>>3 = 3 -> [384..512), regionY = 4>>2 = 1 -> [64..128), regionZ = 3 -> [384..512)
        assertEquals(0x80000000, manager.computeRegionLightMask(3, 1, 3));
        assertEquals(0, manager.computeRegionLightMask(10, 1, 10));
        // Negative regionX = -1 -> [-128..0, 0..64, -128..0] contains light 0 at (-0.5, 8, -56)
        assertEquals(1, manager.computeRegionLightMask(-1, 0, -1));
    }

    @Test
    void dynamicLightFrustumUsesCameraRelativeCoordsAndKeepsSelfLights() {
        FrustumCuller frustum = new FrustumCuller();
        float[] identity = {
                1, 0, 0, 0,
                0, 1, 0, 0,
                0, 0, 1, 0,
                0, 0, 0, 1
        };
        frustum.setFromMatrix(identity);

        // Distant world coords (5000, 70, -8000), but relative to camera (0.5, 0, 0) -> inside frustum
        assertTrue(DynamicLightManager.isLightInFrustum(frustum, 0.5, 0.0, 0.0, 0.25));
        // Even behind camera within 15.5 blocks (e.g. player in 1st/3rd person) -> always kept
        assertTrue(DynamicLightManager.isLightInFrustum(frustum, 0.0, 0.0, -5.0, 25.0));
        // Far outside frustum (> 15.5 blocks away) -> culled
        assertFalse(DynamicLightManager.isLightInFrustum(frustum, 80.0, 0.0, 0.0, 6400.0));
    }

    @Test
    void zoomControllerClampsScrollAndStepsSmoothly() {
        assertEquals(ZoomController.MIN_SCROLL_DIVISOR, ZoomController.clampScrollDivisor(0.2f), 1e-4f);
        assertEquals(ZoomController.MAX_SCROLL_DIVISOR, ZoomController.clampScrollDivisor(50.0f), 1e-4f);
        assertEquals(4.0f, ZoomController.clampScrollDivisor(Float.NaN), 1e-4f);

        assertEquals(4.0f, ZoomController.stepDivisor(1.0f, 4.0f, false, 0.016f), 1e-4f);
        float mid = ZoomController.stepDivisor(1.0f, 4.0f, true, 0.016f);
        assertTrue(mid > 1.0f && mid < 4.0f);
    }

    @Test
    void fastParticleRendererDetectsCustomOverridesAndCapsCellOverdraw() {
        class StandardSubParticle extends Particle {
            StandardSubParticle() { super(null, 0, 0, 0); }
        }
        class CustomModParticle extends Particle {
            CustomModParticle() { super(null, 0, 0, 0); }
            @Override
            public void renderParticle(BufferBuilder buf, Entity e, float pt, float rx, float rz, float ryz, float rxy, float rxz) {}
        }

        assertTrue(FastParticleRenderer.isStandardParticleClass(Particle.class));
        assertTrue(FastParticleRenderer.isStandardParticleClass(StandardSubParticle.class));
        assertFalse(FastParticleRenderer.isStandardParticleClass(CustomModParticle.class));

        FastParticleRenderer renderer = FastParticleRenderer.getInstance();
        renderer.beginRenderParticles();
        for (int i = 0; i < 24; i++) {
            assertTrue(renderer.tryAcquireCellSlot(5, 4, 5));
        }
        assertFalse(renderer.tryAcquireCellSlot(5, 4, 5), "Overdraw cap must throttle >24 particles in the same 2x2x2 cell");
        assertTrue(renderer.tryAcquireCellSlot(6, 4, 5), "Adjacent cell must remain open");
    }
}
