package com.aureum.engine.culling;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FrustumCullerTest {
    @Test
    void identityMatrixFrustumCullsOutsideNdcCube() {
        FrustumCuller culler = new FrustumCuller();
        float[] identity = {
                1, 0, 0, 0,
                0, 1, 0, 0,
                0, 0, 1, 0,
                0, 0, 0, 1
        };
        culler.setFromMatrix(identity);

        assertTrue(culler.isBoxVisible(-0.5f, -0.5f, -0.5f, 0.5f, 0.5f, 0.5f));
        assertTrue(culler.isBoxVisible(0.8f, 0.8f, 0.8f, 2.0f, 2.0f, 2.0f));
        assertFalse(culler.isBoxVisible(1.5f, 0.0f, 0.0f, 2.5f, 0.5f, 0.5f));
        assertFalse(culler.isBoxVisible(-3.0f, -3.0f, -3.0f, -1.2f, -1.2f, -1.2f));
    }
}
