package com.aureum.engine.backend.gl45;

import com.aureum.AureumMod;
import com.aureum.engine.EngineConstants;
import org.lwjgl.opengl.GL32;

public final class FrameSyncManager {
    private static final long WAIT_SLICE_NS = 50_000_000L;
    private static final int WARN_AFTER_ATTEMPTS = 10;
    private static final int MAX_WAIT_ATTEMPTS = 100;

    private final long[] frameFences = new long[EngineConstants.FRAMES_IN_FLIGHT];
    private final long[] slotFrameIds = new long[EngineConstants.FRAMES_IN_FLIGHT];
    private long frameNumber = 0L;
    private long submittedFrameId = 0L;
    private long completedFrameId = 0L;
    private int currentFrameSlot = 0;
    private boolean frameOpen = false;

    public boolean waitForSlot(int slot) {
        int idx = Math.floorMod(slot, frameFences.length);
        long fence = frameFences[idx];
        if (fence == 0L) {
            return true;
        }
        int fastStatus = GL32.glClientWaitSync(fence, 0, 0L);
        if (fastStatus == GL32.GL_ALREADY_SIGNALED || fastStatus == GL32.GL_CONDITION_SATISFIED) {
            GL32.glDeleteSync(fence);
            frameFences[idx] = 0L;
            if (slotFrameIds[idx] > completedFrameId) {
                completedFrameId = slotFrameIds[idx];
            }
            return true;
        }
        if (fastStatus == GL32.GL_WAIT_FAILED) {
            AureumMod.LOGGER.error("glClientWaitSync returned GL_WAIT_FAILED for slot {}; deleting invalid fence.", idx);
            GL32.glDeleteSync(fence);
            frameFences[idx] = 0L;
            return false;
        }
        int attempts = 0;
        boolean warned = false;
        while (true) {
            int status = GL32.glClientWaitSync(fence, GL32.GL_SYNC_FLUSH_COMMANDS_BIT, WAIT_SLICE_NS);
            if (status == GL32.GL_ALREADY_SIGNALED || status == GL32.GL_CONDITION_SATISFIED) {
                GL32.glDeleteSync(fence);
                frameFences[idx] = 0L;
                if (slotFrameIds[idx] > completedFrameId) {
                    completedFrameId = slotFrameIds[idx];
                }
                return true;
            }
            if (status == GL32.GL_WAIT_FAILED) {
                AureumMod.LOGGER.error("glClientWaitSync returned GL_WAIT_FAILED for slot {}; deleting invalid fence.", idx);
                GL32.glDeleteSync(fence);
                frameFences[idx] = 0L;
                return false;
            }
            attempts++;
            if (attempts >= MAX_WAIT_ATTEMPTS) {
                AureumMod.LOGGER.error("GPU fence for slot {} timed out after {} ms; aborting wait to avoid deadlock.",
                        idx, (WAIT_SLICE_NS * MAX_WAIT_ATTEMPTS) / 1_000_000L);
                GL32.glDeleteSync(fence);
                frameFences[idx] = 0L;
                return false;
            }
            if (!warned && attempts >= WARN_AFTER_ATTEMPTS) {
                warned = true;
                AureumMod.LOGGER.warn("GPU fence for slot {} taking longer than {} ms; waiting to preserve buffer integrity.",
                        idx, (WAIT_SLICE_NS * WARN_AFTER_ATTEMPTS) / 1_000_000L);
            }
        }
    }

    public boolean waitForCurrentSlot() {
        return waitForSlot(currentFrameSlot);
    }

    public boolean waitForAllSlots() {
        boolean allOk = true;
        for (int i = 0; i < frameFences.length; i++) {
            if (!waitForSlot(i)) {
                allOk = false;
            }
        }
        return allOk;
    }

    public void beginFrame() {
        frameNumber++;
        frameOpen = true;
    }

    public void finishFrame() {
        if (frameOpen) {
            if (frameFences[currentFrameSlot] != 0L) {
                waitForSlot(currentFrameSlot);
            }
            frameFences[currentFrameSlot] = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
            slotFrameIds[currentFrameSlot] = frameNumber;
            submittedFrameId = frameNumber;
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

    public long getDeferFrameId() {
        return frameOpen ? frameNumber : submittedFrameId;
    }

    public long getCompletedFrameId() {
        return completedFrameId;
    }

    public void destroy() {
        frameOpen = false;
        for (int i = 0; i < frameFences.length; i++) {
            if (frameFences[i] != 0L) {
                GL32.glDeleteSync(frameFences[i]);
                frameFences[i] = 0L;
            }
            slotFrameIds[i] = 0L;
        }
        submittedFrameId = 0L;
        completedFrameId = 0L;
        currentFrameSlot = 0;
    }
}
