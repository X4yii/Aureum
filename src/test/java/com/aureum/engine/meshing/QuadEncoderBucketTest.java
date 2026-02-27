package com.aureum.engine.meshing;

import net.minecraft.util.EnumFacing;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class QuadEncoderBucketTest {
    @Test
    void nullCullFaceAlwaysMapsToUnassignedBucket() {
        assertEquals(FacingBucket.UNASSIGNED, QuadEncoder.toBucket(null));
        assertEquals(FacingBucket.NORTH, QuadEncoder.toBucket(EnumFacing.NORTH));
        assertEquals(FacingBucket.SOUTH, QuadEncoder.toBucket(EnumFacing.SOUTH));
        assertEquals(FacingBucket.WEST, QuadEncoder.toBucket(EnumFacing.WEST));
        assertEquals(FacingBucket.EAST, QuadEncoder.toBucket(EnumFacing.EAST));
        assertEquals(FacingBucket.DOWN, QuadEncoder.toBucket(EnumFacing.DOWN));
        assertEquals(FacingBucket.UP, QuadEncoder.toBucket(EnumFacing.UP));
    }
}
