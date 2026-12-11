package com.aureum.gui;

import com.aureum.compat.ecosystem.DynamicModelCompatBridge;
import com.aureum.compat.ecosystem.ExternalSpriteSyncBridge;
import com.aureum.compat.ecosystem.UniversalTweaksCompatBridge;
import com.aureum.compat.profiler.ProfilerRegistry;
import com.aureum.config.EngineConfig;
import com.aureum.config.GpuCullingPolicy;
import com.aureum.config.HardwareAutoConfigurator;
import com.aureum.config.HardwareDetector;
import com.aureum.config.hardware.CpuProfile;
import com.aureum.config.hardware.GpuLimits;
import com.aureum.config.hardware.HardwareRequirementsEvaluator;
import com.aureum.config.hardware.MemoryProfile;
import com.aureum.engine.lighting.LightingEngineRegistry;
import com.aureum.gui.components.ClippedLabel;
import com.x4yi.x4ui.client.gui.component.GuiButton;
import com.x4yi.x4ui.client.gui.component.GuiLabel;
import com.x4yi.x4ui.client.gui.component.GuiPanel;
import com.x4yi.x4ui.client.gui.component.GuiProgressBar;
import com.x4yi.x4ui.client.gui.component.GuiScrollPanel;
import com.x4yi.x4ui.client.gui.component.layout.FlexAlign;
import com.x4yi.x4ui.client.gui.component.layout.FlexDirection;
import com.x4yi.x4ui.client.gui.utils.Insets;

import java.util.List;
import java.util.Locale;

public final class HardwareDiagnosticsPanel {
    private HardwareDiagnosticsPanel() {
    }

    public static void populate(
            GuiScrollPanel scrollPanel,
            int usableW,
            HardwareDetector.HardwareReport hw,
            Runnable onApplyRecommended
    ) {
        if (hw == null) {
            GuiPanel emptyCard = createCard(usableW);
            emptyCard.addChild(new ClippedLabel(
                    Math.max(100, usableW - 16), 12,
                    GuiI18n.tr("aureum.hw.pending", "Hardware detection pending render thread..."),
                    UiTheme.INSTANCE.getMutedTextColor()
            ));
            scrollPanel.addChild(emptyCard);
            scrollPanel.addChild(buildIntegrationsCard(usableW));
            return;
        }

        scrollPanel.addChild(buildOverviewCard(usableW, hw, onApplyRecommended));
        scrollPanel.addChild(buildIntegrationsCard(usableW));
        scrollPanel.addChild(buildCpuCard(usableW, hw.cpu()));
        scrollPanel.addChild(buildMemoryCard(usableW, hw.memory()));
        scrollPanel.addChild(buildGpuCard(usableW, hw));
        scrollPanel.addChild(buildGpuLimitsCard(usableW, hw));
        scrollPanel.addChild(buildRequirementsCard(usableW, hw));
    }

    private static GuiPanel buildIntegrationsCard(int width) {
        GuiPanel card = createCard(width);
        addSectionTitle(card, width, GuiI18n.tr("aureum.hw.section.integrations", "ACTIVE INTEGRATIONS"));
        addKeyValueRow(card, width, GuiI18n.tr("aureum.hw.int.lighting", "Lighting Engine"), LightingEngineRegistry.statusSummary());
        addKeyValueRow(card, width, GuiI18n.tr("aureum.hw.int.profiler", "Profiler"), ProfilerRegistry.statusSummary());
        addKeyValueRow(card, width, GuiI18n.tr("aureum.hw.int.sprites", "Sprite Sync"), ExternalSpriteSyncBridge.statusSummary());
        addKeyValueRow(card, width, GuiI18n.tr("aureum.hw.int.models", "Dynamic Models"), DynamicModelCompatBridge.statusSummary());
        addKeyValueRow(card, width, GuiI18n.tr("aureum.hw.int.tweaks", "Universal Tweaks"), UniversalTweaksCompatBridge.statusSummary());
        return card;
    }

    private static GuiPanel buildOverviewCard(int width, HardwareDetector.HardwareReport hw, Runnable onApplyRecommended) {
        GuiPanel card = createCard(width);
        int innerW = Math.max(120, width - 16);
        GuiPanel topRow = GuiPanel.row(6);
        topRow.setAlignItems(FlexAlign.CENTER);
        String applyText = GuiI18n.tr("aureum.hw.apply_recommended", "Apply Recommended");
        int btnW = onApplyRecommended != null ? Math.min(150, Math.max(118, applyText.length() * 6 + 16)) : 0;
        String profileText = GuiI18n.tr("aureum.hw.profile", "DETECTED HARDWARE PROFILE: %s", hw.tier().label().toUpperCase(Locale.ROOT));
        ClippedLabel profileLbl = new ClippedLabel(Math.max(60, innerW - btnW - (btnW > 0 ? 8 : 0)), 14, profileText, UiTheme.INSTANCE.getPrimaryColor());
        profileLbl.setFlexGrow(1.0f);
        topRow.addChild(profileLbl);
        if (onApplyRecommended != null) {
            GuiButton applyBtn = GuiButton.of(btnW, 18, applyText, onApplyRecommended)
                    .withVariant(GuiButton.Variant.PRIMARY);
            topRow.addChild(applyBtn);
        }
        card.addChild(topRow);
        int recThreads = HardwareAutoConfigurator.computeRecommendedThreads(hw);
        EngineConfig.VramPreset recVramPreset = HardwareAutoConfigurator.computeRecommendedVramPreset(hw);
        GpuCullingPolicy.Resolution recCullRes = GpuCullingPolicy.resolve(EngineConfig.TerrainCullingMode.AUTO, hw, recVramPreset);
        String recCull = GpuCullingPolicy.formatEffectiveModeLabel(recCullRes.effectiveMode());
        addKeyValueRow(
                card, width,
                GuiI18n.tr("aureum.hw.recommended_defaults", "Recommended Defaults"),
                GuiI18n.tr("aureum.hw.recommended_summary", "Threads: %dt | VRAM: %s | Culling: %s", recThreads, recVramPreset.name(), recCull)
        );
        return card;
    }

    private static GuiPanel buildCpuCard(int width, CpuProfile cpu) {
        GuiPanel card = createCard(width);
        addSectionTitle(card, width, GuiI18n.tr("aureum.hw.section.cpu", "PROCESSOR (CPU)"));
        addKeyValueRow(card, width, GuiI18n.tr("aureum.hw.cpu.model", "Model"), cpu.model());
        addKeyValueRow(card, width, GuiI18n.tr("aureum.hw.cpu.cores", "Cores / Threads"), cpu.formatCoreSummary());
        addKeyValueRow(card, width, GuiI18n.tr("aureum.hw.cpu.clock", "Clock Speed"), cpu.formatClockSummary());
        return card;
    }

    private static GuiPanel buildMemoryCard(int width, MemoryProfile mem) {
        GuiPanel card = createCard(width);
        int innerW = Math.max(120, width - 16);
        addSectionTitle(card, width, GuiI18n.tr("aureum.hw.section.memory", "MEMORY (RAM & JVM)"));
        String ramText = MemoryProfile.formatMb(mem.systemTotalMb())
                + (mem.systemAvailableMb() > 0L
                ? " (" + GuiI18n.tr("aureum.hw.mem.free", "%s free", MemoryProfile.formatMb(mem.systemAvailableMb())) + ")"
                : "");
        addKeyValueRow(card, width, GuiI18n.tr("aureum.hw.mem.system", "System RAM"), ramText);
        if (mem.systemTotalMb() > 0L && mem.systemAvailableMb() >= 0L) {
            long usedMb = Math.max(0L, mem.systemTotalMb() - mem.systemAvailableMb());
            card.addChild(buildUsageBar(innerW, computeUsageRatio(usedMb, mem.systemTotalMb())));
        }
        addKeyValueRow(
                card, width,
                GuiI18n.tr("aureum.hw.mem.jvm", "JVM Heap"),
                GuiI18n.tr("aureum.hw.mem.jvm_summary", "%s max / %s alloc",
                        MemoryProfile.formatMb(mem.jvmMaxHeapMb()),
                        MemoryProfile.formatMb(mem.jvmAllocatedMb()))
        );
        if (mem.jvmMaxHeapMb() > 0L) {
            card.addChild(buildUsageBar(innerW, computeUsageRatio(mem.jvmAllocatedMb(), mem.jvmMaxHeapMb())));
        }
        addKeyValueRow(card, width, GuiI18n.tr("aureum.hw.mem.tier", "Memory Tier"), mem.tier().name());
        return card;
    }

    public static float computeUsageRatio(long used, long total) {
        if (total <= 0L || used <= 0L) {
            return 0.0f;
        }
        double ratio = (double) used / (double) total;
        if (!Double.isFinite(ratio)) {
            return 0.0f;
        }
        return (float) Math.max(0.0, Math.min(1.0, ratio));
    }

    private static GuiProgressBar buildUsageBar(int width, float ratio) {
        int fillColor;
        if (ratio >= 0.85f) {
            fillColor = UiTheme.INSTANCE.getStatusFailColor();
        } else if (ratio >= 0.70f) {
            fillColor = UiTheme.INSTANCE.getStatusWarnColor();
        } else {
            fillColor = UiTheme.INSTANCE.getSliderFillColor();
        }
        GuiProgressBar bar = new GuiProgressBar(0, 0, width, 4)
                .withColors(UiTheme.INSTANCE.getSliderTrackColor(), fillColor);
        bar.setProgress(ratio);
        return bar;
    }

    private static GuiPanel buildGpuCard(int width, HardwareDetector.HardwareReport hw) {
        GuiPanel card = createCard(width);
        addSectionTitle(card, width, GuiI18n.tr("aureum.hw.section.gpu", "GRAPHICS (GPU / DRIVER)"));
        addKeyValueRow(card, width, GuiI18n.tr("aureum.hw.gpu.renderer", "Renderer"), hw.gpuRenderer());
        addKeyValueRow(card, width, GuiI18n.tr("aureum.hw.gpu.vendor", "Vendor / Class"), hw.gpuVendor() + " (" + hw.gpuClass().label() + ")");
        String vramText;
        if (hw.detectedVramMb() > 0L) {
            vramText = hw.vramSource() == HardwareDetector.VramSource.FREE_POOL
                    ? GuiI18n.tr("aureum.hw.gpu.vram_free_pool", "%s free pool", MemoryProfile.formatMb(hw.detectedVramMb()))
                    : GuiI18n.tr("aureum.hw.gpu.vram_dedicated", "%s dedicated", MemoryProfile.formatMb(hw.detectedVramMb()));
        } else {
            vramText = hw.isLikelyIntegratedGpu()
                    ? GuiI18n.tr("aureum.hw.gpu.vram_shared", "Shared system memory")
                    : GuiI18n.tr("aureum.hw.gpu.vram_unknown", "Not exposed by driver");
        }
        addKeyValueRow(card, width, GuiI18n.tr("aureum.hw.gpu.vram", "VRAM"), vramText);
        addKeyValueRow(card, width, GuiI18n.tr("aureum.hw.gpu.opengl", "OpenGL / Profile"),
                hw.glMajor() + "." + hw.glMinor() + " " + (hw.compatibilityProfile() ? "Compatibility" : "Core"));
        addKeyValueRow(card, width, GuiI18n.tr("aureum.hw.gpu.glsl", "GLSL Version"), hw.gpuLimits().glslVersionString());
        return card;
    }

    private static GuiPanel buildGpuLimitsCard(int width, HardwareDetector.HardwareReport hw) {
        GpuLimits lim = hw.gpuLimits();
        GuiPanel card = createCard(width);
        addSectionTitle(card, width, GuiI18n.tr("aureum.hw.section.limits", "INTERNAL GPU LIMITS & FEATURES"));
        addKeyValueRow(card, width, GuiI18n.tr("aureum.hw.limits.textures", "Texture Limits"),
                "2D: " + formatLimit(lim.maxTextureSize())
                        + " | 3D: " + formatLimit(lim.max3DTextureSize())
                        + " | Units: " + formatLimit(lim.maxTextureImageUnits()));
        addKeyValueRow(card, width, GuiI18n.tr("aureum.hw.limits.buffers", "Buffer Bindings"),
                "SSBO: " + formatLimit(lim.maxSsboBindings())
                        + " | UBO: " + formatLimit(lim.maxUboBindings())
                        + " | Aniso: " + String.format(Locale.ROOT, "%.0fx", lim.maxAnisotropy()));
        addKeyValueRow(card, width, GuiI18n.tr("aureum.hw.limits.compute", "Compute Limits"),
                "Invoc: " + formatLimit(lim.maxComputeWorkGroupInvocations())
                        + " | SizeX: " + formatLimit(lim.maxComputeWorkGroupSizeX())
                        + " | Shared: " + (lim.maxComputeSharedMemoryBytes() > 0 ? (lim.maxComputeSharedMemoryBytes() / 1024) + " KB" : "N/A"));
        addKeyValueRow(card, width, GuiI18n.tr("aureum.hw.limits.extensions", "GL Extensions"),
                "MDI=" + yesNo(hw.supportsMultiDrawIndirect())
                        + " SSBO=" + yesNo(hw.supportsShaderStorageBuffer())
                        + " Compute=" + yesNo(hw.supportsComputeShader())
                        + " DSA=" + yesNo(hw.supportsDirectStateAccess())
                        + " Storage=" + yesNo(hw.supportsBufferStorage())
                        + " IndCount=" + yesNo(hw.supportsIndirectParameters()));
        return card;
    }

    private static GuiPanel buildRequirementsCard(int width, HardwareDetector.HardwareReport hw) {
        GuiPanel card = createCard(width);
        addSectionTitle(card, width, GuiI18n.tr("aureum.hw.section.requirements", "MINIMUM & RECOMMENDED REQUIREMENTS"));
        List<HardwareRequirementsEvaluator.RequirementCheck> checks = HardwareRequirementsEvaluator.evaluate(hw);
        int innerW = Math.max(120, width - 16);
        int badgeW = 42;
        int nameW = Math.min(148, Math.max(88, (innerW - badgeW - 12) / 2));
        int detailW = Math.max(60, innerW - badgeW - nameW - 12);
        for (int i = 0, n = checks.size(); i < n; i++) {
            HardwareRequirementsEvaluator.RequirementCheck check = checks.get(i);
            GuiPanel row = new GuiPanel(0, 0, innerW, 12);
            row.setFlexDirection(FlexDirection.HORIZONTAL);
            row.setAlignItems(FlexAlign.CENTER);
            row.setGap(6);

            int statusColor = switch (check.status()) {
                case PASS -> UiTheme.INSTANCE.getStatusPassColor();
                case WARN -> UiTheme.INSTANCE.getStatusWarnColor();
                case FAIL -> UiTheme.INSTANCE.getStatusFailColor();
            };
            ClippedLabel badge = new ClippedLabel(badgeW, 12, "[" + check.status().name() + "]", statusColor);
            ClippedLabel name = new ClippedLabel(nameW, 12, check.name(), UiTheme.INSTANCE.getTextColor());
            ClippedLabel detail = new ClippedLabel(detailW, 12, check.detail(), UiTheme.INSTANCE.getMutedTextColor());
            detail.setFlexGrow(1.0f);
            detail.setTooltip(check.detail());
            row.addChild(badge);
            row.addChild(name);
            row.addChild(detail);
            card.addChild(row);
        }
        return card;
    }

    private static GuiPanel createCard(int width) {
        GuiPanel card = new GuiPanel(0, 0, width, 24);
        card.setFlexDirection(FlexDirection.VERTICAL);
        card.setHugContent(true);
        card.setPadding(new Insets(6, 8, 6, 8));
        card.setGap(4);
        card.setBackgroundColor(UiTheme.INSTANCE.getCardBackgroundColor());
        card.setBorderColor(UiTheme.INSTANCE.getCardBorderColor());
        card.setBorderWidth(1);
        card.setCornerRadius(4);
        return card;
    }

    private static void addSectionTitle(GuiPanel card, int cardWidth, String title) {
        card.addChild(GuiLabel.of(title, UiTheme.INSTANCE.getPrimaryColor()));
        GuiPanel sep = new GuiPanel(0, 0, Math.max(60, cardWidth - 16), 1);
        sep.setBackgroundColor(UiTheme.INSTANCE.getDividerColor());
        card.addChild(sep);
    }

    private static void addKeyValueRow(GuiPanel card, int cardWidth, String label, String value) {
        int innerW = Math.max(120, cardWidth - 16);
        int keyW = Math.min(120, Math.max(80, innerW / 3));
        int valW = Math.max(60, innerW - keyW - 6);
        String resolvedVal = value != null ? value : GuiI18n.tr("aureum.hw.unknown", "Unknown");
        GuiPanel row = new GuiPanel(0, 0, innerW, 12);
        row.setFlexDirection(FlexDirection.HORIZONTAL);
        row.setAlignItems(FlexAlign.CENTER);
        row.setGap(6);
        ClippedLabel k = new ClippedLabel(keyW, 12, label + ":", UiTheme.INSTANCE.getMutedTextColor());
        ClippedLabel v = new ClippedLabel(valW, 12, resolvedVal, UiTheme.INSTANCE.getTextColor());
        v.setFlexGrow(1.0f);
        v.setTooltip(resolvedVal);
        row.addChild(k);
        row.addChild(v);
        card.addChild(row);
    }

    private static String formatLimit(int value) {
        return value > 0 ? String.valueOf(value) : "N/A";
    }

    private static String yesNo(boolean flag) {
        return flag ? "Y" : "N";
    }
}
