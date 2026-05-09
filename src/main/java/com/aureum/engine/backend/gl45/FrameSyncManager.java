package com.aureum.engine.backend.gl45;

import com.aureum.AureumMod;
import com.aureum.engine.EngineConstants;
import org.lwjgl.opengl.GL32;

/**
 * Manages triple-buffered GL sync fences and frame slot rotation.
 */
public final class FrameSyncManager {
    private static final long WAIT_SLICE_NS = 100_000_000L;
    private static final int MAX_WAIT_ATTEMPTS = 3;

    private final long[] frameFences = new long[EngineConstants.FRAMES_IN_FLIGHT];
    private long frameNumber = 0L;
    private int currentFrameSlot = 0;
    private boolean frameOpen = false;

    public void waitForSlot(int slot) {
        long fence = frameFences[slot];
        if (fence != 0L) {
            boolean signaled = false;
            for (int attempt = 0; attempt < MAX_WAIT_ATTEMPTS; attempt++) {
                int status = GL32.glClientWaitSync(fence, GL32.GL_SYNC_FLUSH_COMMANDS_BIT, WAIT_SLICE_NS);
                if (status == GL32.GL_ALREADY_SIGNALED || status == GL32.GL_CONDITION_SATISFIED) {
                    signaled = true;
                    break;
                }
                if (status == GL32.GL_WAIT_FAILED) {
                    AureumMod.LOGGER.warn("glClientWaitSync returned GL_WAIT_FAILED for slot {}; resetting fence.", slot);
                    break;
                }
            }
            if (!signaled) {
                AureumMod.LOGGER.warn("GPU fence for slot {} did not signal within 300 ms; continuing to avoid render thread stall.", slot);
            }
            GL32.glDeleteSync(fence);
            frameFences[slot] = 0L;
        }
    }

    public void waitForCurrentSlot() {
        waitForSlot(currentFrameSlot);
    }

    public void waitForAllSlots() {
        for (int i = 0; i < frameFences.length; i++) {
            waitForSlot(i);
        }
    }

    public void beginFrame() {
        frameNumber++;
        frameOpen = true;
    }

    public void finishFrame() {
        if (frameOpen) {
            frameFences[currentFrameSlot] = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
            currentFrameSlot = (currentFrameSlot + 1) % EngineConstants.FRAMES_IN_FLIGHT;
            frameOpen = false;
        }
    }

    public boolean isFrameOpen() {
        return frameOpen;
    }

    public int getCurrentFrameSlot() {
        return currentFrameSlot;
    }

    public long getFrameNumber() {
        return frameNumber;
    }

    public void destroy() {
        frameOpen = false;
        for (int i = 0; i < frameFences.length; i++) {
            if (frameFences[i] != 0L) {
                GL32.glDeleteSync(frameFences[i]);
                frameFences[i] = 0L;
            }
        }
    }
}
