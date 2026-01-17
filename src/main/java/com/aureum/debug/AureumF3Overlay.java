package com.aureum.debug;

import com.aureum.AureumMod;
import com.aureum.config.HardwareDetector;
import com.aureum.config.ProfileManager;
import net.minecraft.client.Minecraft;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.util.Arrays;

public final class AureumF3Overlay {
    private static final int SAMPLE_WINDOW = 120;
    private final long[] frameTimesNs = new long[SAMPLE_WINDOW];
    private int sampleIndex = 0;
    private int sampleCount = 0;
    private long lastFrameNs = System.nanoTime();

    @SubscribeEvent
    public void onDebugOverlayText(RenderGameOverlayEvent.Text event) {
        long now = System.nanoTime();
        long dt = now - lastFrameNs;
        lastFrameNs = now;
        if (dt > 0 && dt < 2_000_000_000L) {
            frameTimesNs[sampleIndex] = dt;
            sampleIndex = (sampleIndex + 1) % SAMPLE_WINDOW;
            if (sampleCount < SAMPLE_WINDOW) {
                sampleCount++;
            }
        }

        if (!Minecraft.getMinecraft().gameSettings.showDebugInfo || !AureumMod.getConfig().enableF3Overlay) {
            return;
        }

        HardwareDetector.HardwareReport hw = AureumMod.getHardwareReport();
        ProfileManager.ResolvedProfile profile = AureumMod.getResolvedProfile();

        event.getRight().add("");
        event.getRight().add("[Aureum] v" + AureumMod.VERSION);
        if (hw != null && profile != null) {
            String backend = profile.modernBackendActive() ? "GL 4.5 MDI (Target)" : "Legacy Fallback (Pending GL33)";
            event.getRight().add("Backend: " + backend + " | Profile: " + profile.profile());
            event.getRight().add(String.format("GPU: %s (GL %d.%d)", hw.gpuRenderer(), hw.glMajor(), hw.glMinor()));
            event.getRight().add(String.format("Caps: MDI=%s Storage=%s DrawParams=%s",
                    hw.supportsMultiDrawIndirect(), hw.supportsBufferStorage(), hw.supportsShaderDrawParameters()));
            event.getRight().add(String.format("Workers: %d | VRAM Budget: %d MB",
                    profile.meshingThreads(), profile.vramBudgetMb()));
        } else {
            event.getRight().add("HardwareDetector: awaiting render thread");
        }

        if (sampleCount > 0) {
            double[] ms = new double[sampleCount];
            for (int i = 0; i < sampleCount; i++) {
                ms[i] = frameTimesNs[i] / 1_000_000.0;
            }
            Arrays.sort(ms);
            double p95 = ms[(int) Math.min(sampleCount - 1, Math.floor(sampleCount * 0.95))];
            double p99 = ms[(int) Math.min(sampleCount - 1, Math.floor(sampleCount * 0.99))];
            event.getRight().add(String.format("Frametime P95: %.2f ms | P99: %.2f ms", p95, p99));
        }
    }
}
