package com.aureum.core.memory;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

class OffHeapArenaManagerTest {
    @Test
    void acquireReleaseReusesPooledBuffersWithoutLeaks() {
        try (OffHeapArenaManager manager = new OffHeapArenaManager(64 * 1024)) {
            OffHeapArenaManager.Buffer b1 = manager.acquire(1024);
            assertTrue(b1.capacity() >= 1024);
            assertEquals(0L, b1.address() % OffHeapArenaManager.ALIGNMENT);

            b1.setUsedBytes(512);
            assertEquals(512, b1.usedBytes());
            b1.release();

            assertEquals(0L, manager.getInUseBytes());
            assertEquals(1, manager.getPooledBufferCount());

            OffHeapArenaManager.Buffer b2 = manager.acquire(1024);
            assertSame(b1, b2);
            assertEquals(0, b2.usedBytes());
            b2.release();
        }
    }

    @Test
    void burstBeyondPoolLimitFreesExcessNativeMemoryDeterministically() {
        try (OffHeapArenaManager manager = new OffHeapArenaManager(64 * 1024)) {
            List<OffHeapArenaManager.Buffer> burst = new ArrayList<>();
            for (int i = 0; i < 150; i++) {
                burst.add(manager.acquire(4096));
            }
            assertEquals(150L * 4096L, manager.getTotalAllocatedBytes());
            assertEquals(150L * 4096L, manager.getInUseBytes());

            for (OffHeapArenaManager.Buffer buf : burst) {
                buf.release();
            }
            assertEquals(0L, manager.getInUseBytes());
            assertEquals(64, manager.getPooledBufferCount());
            assertEquals(64L * 4096L, manager.getTotalAllocatedBytes());
        }
    }

    @Test
    void concurrentAcquireAndReleaseIsThreadSafe() throws Exception {
        try (OffHeapArenaManager manager = new OffHeapArenaManager(256 * 1024);
             var pool = Executors.newFixedThreadPool(4)) {
            List<Callable<Void>> tasks = new ArrayList<>();
            for (int t = 0; t < 8; t++) {
                tasks.add(() -> {
                    for (int i = 0; i < 50; i++) {
                        try (OffHeapArenaManager.Buffer buf = manager.acquire(4096)) {
                            buf.segment().set(java.lang.foreign.ValueLayout.JAVA_INT, 0, i);
                            buf.setUsedBytes(4);
                        }
                    }
                    return null;
                });
            }
            for (Future<Void> f : pool.invokeAll(tasks)) {
                f.get();
            }
            assertEquals(0L, manager.getInUseBytes());
        }
    }
}
