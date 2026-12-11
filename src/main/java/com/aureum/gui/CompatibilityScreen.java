package com.aureum.gui;

import com.aureum.AureumMod;
import com.aureum.compat.IncompatibleModRegistry;
import com.x4yi.x4ui.client.gui.base.GuiBaseScreen;
import com.x4yi.x4ui.client.gui.component.GuiButton;
import com.x4yi.x4ui.client.gui.component.GuiLabel;
import com.x4yi.x4ui.client.gui.component.GuiPanel;
import com.x4yi.x4ui.client.gui.component.GuiScrollPanel;
import com.x4yi.x4ui.client.gui.component.layout.FlexAlign;
import com.x4yi.x4ui.client.gui.component.layout.FlexDirection;
import com.x4yi.x4ui.client.gui.utils.Insets;
import com.x4yi.x4ui.client.gui.utils.ScreenBackdrop;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;

import java.awt.Desktop;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class CompatibilityScreen extends GuiBaseScreen {
    private final List<IncompatibleModRegistry.IncompatibleEntry> incompatible;
    private final List<IncompatibleModRegistry.IncompatibleEntry> replaced;
    private final boolean blocking;

    private GuiPanel window;
    private GuiPanel accentBar;
    private GuiPanel headerColumn;
    private GuiPanel divider;
    private GuiScrollPanel contentScroll;
    private GuiPanel footerRow;
    private int scrollViewWidth = 420;

    public CompatibilityScreen(
            GuiScreen parentScreen,
            List<IncompatibleModRegistry.IncompatibleEntry> incompatible,
            List<IncompatibleModRegistry.IncompatibleEntry> replaced
    ) {
        super(parentScreen, resolveTitle(incompatible));
        this.incompatible = sanitizeEntries(incompatible);
        this.replaced = sanitizeEntries(replaced);
        this.blocking = !this.incompatible.isEmpty();
        setTheme(UiTheme.INSTANCE);
        setDimColor(UiTheme.INSTANCE.getWindowBackdropDimColor());
        setBackdrop(ScreenBackdrop.THEME_DEFAULT);
        setEscCloses(!this.blocking);
    }

    public boolean isBlocking() {
        return blocking;
    }

    public List<IncompatibleModRegistry.IncompatibleEntry> getIncompatible() {
        return incompatible;
    }

    public List<IncompatibleModRegistry.IncompatibleEntry> getReplaced() {
        return replaced;
    }

    @Override
    protected void initComponents() {
        setTheme(UiTheme.INSTANCE);

        int winW = computeWindowWidth(this.width);
        int winH = computeWindowHeight(this.height);
        int innerW = Math.max(200, winW - 20);
        int accentColor = this.blocking ? UiTheme.INSTANCE.getStatusFailColor() : UiTheme.INSTANCE.getPrimaryColor();

        this.window = createCenteredWindow(winW, winH);
        this.window.setTheme(UiTheme.INSTANCE);
        this.window.setBackgroundColor(UiTheme.INSTANCE.getBackgroundColor());
        this.window.setBorderColor(UiTheme.INSTANCE.getWindowBorderColor());
        this.window.setBorderWidth(1);
        this.window.setCornerRadius(4);
        this.window.setPadding(new Insets(10));
        this.window.setGap(8);

        this.accentBar = new GuiPanel(0, 0, innerW, 2);
        this.accentBar.setBackgroundColor(accentColor);
        this.accentBar.setCornerRadius(1);
        this.window.addChild(this.accentBar);

        this.headerColumn = GuiPanel.column(3);
        this.headerColumn.setWidth(innerW);
        this.window.addChild(this.headerColumn);

        this.divider = new GuiPanel(0, 0, innerW, 1);
        this.divider.setBackgroundColor(UiTheme.INSTANCE.getDividerColor());
        this.window.addChild(this.divider);

        this.scrollViewWidth = innerW;
        int scrollH = computeScrollHeight(winH);
        this.contentScroll = new GuiScrollPanel(0, 0, this.scrollViewWidth, scrollH);
        this.contentScroll.setFlexGrow(1.0f);
        this.window.addChild(this.contentScroll);

        this.footerRow = GuiPanel.row(6);
        this.footerRow.setAlignItems(FlexAlign.CENTER);
        this.window.addChild(this.footerRow);

        rebuildHeader(innerW, accentColor);
        rebuildFooter(innerW);
        rebuildCards();
    }

    @Override
    protected void onScreenResize(int newWidth, int newHeight) {
        if (this.window == null) {
            return;
        }
        int winW = computeWindowWidth(newWidth);
        int winH = computeWindowHeight(newHeight);
        int innerW = Math.max(200, winW - 20);
        int accentColor = this.blocking ? UiTheme.INSTANCE.getStatusFailColor() : UiTheme.INSTANCE.getPrimaryColor();

        this.window.setWidth(winW);
        this.window.setHeight(winH);
        this.window.setX((newWidth - winW) / 2);
        this.window.setY((newHeight - winH) / 2);

        if (this.accentBar != null) {
            this.accentBar.setWidth(innerW);
        }
        if (this.headerColumn != null) {
            this.headerColumn.setWidth(innerW);
            rebuildHeader(innerW, accentColor);
        }
        if (this.divider != null) {
            this.divider.setWidth(innerW);
        }

        this.scrollViewWidth = innerW;
        if (this.contentScroll != null) {
            this.contentScroll.setWidth(this.scrollViewWidth);
            this.contentScroll.setHeight(computeScrollHeight(winH));
        }
        if (this.footerRow != null) {
            rebuildFooter(innerW);
        }

        rebuildCards();
        if (this.rootPanel != null) {
            this.rootPanel.requestLayout();
        }
    }

    private void rebuildHeader(int innerW, int accentColor) {
        this.headerColumn.clearChildren();
        String titleText = this.blocking
                ? tr("aureum.compat.title", "Aureum - Incompatible Render Mod(s) Detected")
                : tr("aureum.compat.replaced_title", "Aureum - Redundant Mod(s) Detected");
        String subtitleText = this.blocking
                ? tr("aureum.compat.subtitle", "Resolve the conflicts below before starting Minecraft with Aureum.")
                : tr("aureum.compat.replaced_subtitle", "These mods provide features already built into Aureum and can be safely removed.");

        for (String line : wrapText(titleText, innerW, this.fontRenderer)) {
            this.headerColumn.addChild(GuiLabel.of(line, accentColor));
        }

        for (String line : wrapText(subtitleText, innerW, this.fontRenderer)) {
            this.headerColumn.addChild(GuiLabel.of(line, UiTheme.INSTANCE.getMutedTextColor()));
        }
    }

    private void rebuildCards() {
        if (this.contentScroll == null) {
            return;
        }
        GuiPanel content = this.contentScroll.getContentPanel();
        content.clearChildren();
        content.setGap(6);

        int cardW = Math.max(180, this.scrollViewWidth - 10);

        if (!this.incompatible.isEmpty()) {
            String sectionTitle = tr("aureum.compat.section.incompatible", "Incompatible Mods (Must Remove or Disable)")
                    + " (" + this.incompatible.size() + ")";
            this.contentScroll.addChild(buildSectionHeader(sectionTitle, cardW, UiTheme.INSTANCE.getStatusFailColor()));
            for (IncompatibleModRegistry.IncompatibleEntry entry : this.incompatible) {
                this.contentScroll.addChild(buildEntryCard(entry, cardW));
            }
        }

        if (!this.replaced.isEmpty()) {
            String sectionTitle = tr("aureum.compat.section.replaced", "Replaced by Aureum (Recommended to Remove)")
                    + " (" + this.replaced.size() + ")";
            this.contentScroll.addChild(buildSectionHeader(sectionTitle, cardW, UiTheme.INSTANCE.getPrimaryColor()));
            for (IncompatibleModRegistry.IncompatibleEntry entry : this.replaced) {
                this.contentScroll.addChild(buildEntryCard(entry, cardW));
            }
        }

        this.contentScroll.setScrollY(0);
        this.contentScroll.setTargetScrollY(0);
        this.contentScroll.requestLayout();
    }

    private GuiPanel buildSectionHeader(String text, int width, int color) {
        GuiPanel row = new GuiPanel(0, 0, width, 14);
        row.setFlexDirection(FlexDirection.VERTICAL);
        row.setHugContent(true);
        row.setPadding(new Insets(2, 2, 0, 2));
        for (String line : wrapText(text, Math.max(40, width - 4), this.fontRenderer)) {
            row.addChild(new GuiLabel(0, 0, line, color));
        }
        return row;
    }

    private GuiPanel buildEntryCard(IncompatibleModRegistry.IncompatibleEntry entry, int cardW) {
        boolean isIncompat = entry.isIncompatible();
        int accentColor = isIncompat ? UiTheme.INSTANCE.getStatusFailColor() : UiTheme.INSTANCE.getPrimaryColor();
        int borderColor = isIncompat ? UiTheme.INSTANCE.getIncompatibleCardBorderColor() : UiTheme.INSTANCE.getCardBorderColor();
        int badgeBg = (accentColor & 0x00FFFFFF) | UiTheme.INSTANCE.getBadgeAlphaMask();

        int innerW = Math.max(120, cardW - 16);
        List<String> reasonLines = wrapText(entry.reason(), innerW, this.fontRenderer);
        List<String> actionLines = wrapText(entry.action(), innerW, this.fontRenderer);
        boolean hasFeature = entry.replacedFeature() != null && !entry.replacedFeature().isBlank();

        GuiPanel card = new GuiPanel(0, 0, cardW, 24);
        card.setFlexDirection(FlexDirection.VERTICAL);
        card.setHugContent(true);
        card.setPadding(new Insets(6, 8, 6, 8));
        card.setGap(3);
        card.setBackgroundColor(UiTheme.INSTANCE.getCardBackgroundColor());
        card.setBorderColor(borderColor);
        card.setBorderWidth(1);
        card.setCornerRadius(4);

        GuiPanel topRow = new GuiPanel(0, 0, innerW, 14);
        topRow.setFlexDirection(FlexDirection.HORIZONTAL);
        topRow.setAlignItems(FlexAlign.CENTER);
        topRow.setGap(6);

        String badgeText = isIncompat
                ? tr("aureum.compat.badge.incompatible", "INCOMPATIBLE")
                : tr("aureum.compat.badge.replaced", "REPLACED");
        int badgeW = measureText(badgeText, this.fontRenderer) + 10;

        String headerText = safeString(entry.displayName()) + " (" + safeString(entry.modId()) + ")";
        com.aureum.gui.components.ClippedLabel nameLabel = new com.aureum.gui.components.ClippedLabel(
                Math.max(40, innerW - badgeW - 8), 14, headerText, UiTheme.INSTANCE.getTextColor());
        nameLabel.setFlexGrow(1.0f);
        topRow.addChild(nameLabel);

        GuiPanel badgePill = new GuiPanel(0, 0, badgeW, 13);
        badgePill.setFlexDirection(FlexDirection.HORIZONTAL);
        badgePill.setAlignItems(FlexAlign.CENTER);
        badgePill.setJustifyContent(FlexAlign.CENTER);
        badgePill.setBackgroundColor(badgeBg);
        badgePill.setCornerRadius(3);
        badgePill.addChild(new GuiLabel(0, 0, badgeText, accentColor));
        topRow.addChild(badgePill);
        card.addChild(topRow);

        if (hasFeature) {
            String featureText = GuiI18n.tr("aureum.compat.covered_by", "Covered by: %s", entry.replacedFeature());
            for (String line : wrapText(featureText, innerW, this.fontRenderer)) {
                card.addChild(new GuiLabel(0, 0, line, UiTheme.INSTANCE.getRecommendationTipColor()));
            }
        }

        for (String line : reasonLines) {
            card.addChild(new GuiLabel(0, 0, line, UiTheme.INSTANCE.getTextColor()));
        }

        for (String line : actionLines) {
            card.addChild(new GuiLabel(0, 0, line, UiTheme.INSTANCE.getSecondaryColor()));
        }

        return card;
    }

    private void rebuildFooter(int innerW) {
        this.footerRow.clearChildren();
        this.footerRow.setWidth(innerW);

        if (this.blocking) {
            String openCfgLbl = tr("aureum.compat.btn.open_config", "Open Config Folder");
            String openModsLbl = tr("aureum.compat.btn.open_mods", "Open Mods Folder");
            String quitLbl = tr("aureum.compat.btn.quit", "Quit Game");

            int cfgW = buttonWidth(openCfgLbl, innerW);
            int modsW = buttonWidth(openModsLbl, innerW);
            int quitW = buttonWidth(quitLbl, innerW);

            this.footerRow.addChild(GuiButton.of(cfgW, 20, openCfgLbl, () -> openDirectory("config"))
                    .withVariant(GuiButton.Variant.SECONDARY));
            this.footerRow.addChild(GuiButton.of(modsW, 20, openModsLbl, () -> openDirectory("mods"))
                    .withVariant(GuiButton.Variant.DEFAULT));
            this.footerRow.addChild(GuiPanel.spacer());
            this.footerRow.addChild(GuiButton.of(quitW, 20, quitLbl, this::quitGame)
                    .withVariant(GuiButton.Variant.DANGER));
        } else {
            String openModsLbl = tr("aureum.compat.btn.open_mods", "Open Mods Folder");
            String dontShowLbl = tr("aureum.compat.btn.dont_show", "Don't Show Again");
            String continueLbl = tr("aureum.compat.btn.continue", "Continue");

            int modsW = buttonWidth(openModsLbl, innerW);
            int dontShowW = buttonWidth(dontShowLbl, innerW);
            int continueW = buttonWidth(continueLbl, innerW);

            this.footerRow.addChild(GuiButton.of(modsW, 20, openModsLbl, () -> openDirectory("mods"))
                    .withVariant(GuiButton.Variant.DEFAULT));
            this.footerRow.addChild(GuiButton.of(dontShowW, 20, dontShowLbl, this::suppressAndContinue)
                    .withVariant(GuiButton.Variant.GHOST));
            this.footerRow.addChild(GuiPanel.spacer());
            this.footerRow.addChild(GuiButton.of(continueW, 20, continueLbl, this::closeScreen)
                    .withVariant(GuiButton.Variant.PRIMARY));
        }
    }

    private int buttonWidth(String label, int innerW) {
        int measured = measureText(label, this.fontRenderer) + 18;
        int maxBtnW = Math.max(60, (innerW - 24) / 3);
        return Math.max(60, Math.min(maxBtnW, measured));
    }

    private void quitGame() {
        if (this.mc != null) {
            this.mc.shutdown();
        }
    }

    private void suppressAndContinue() {
        AureumMod.getConfig().suppressReplacedModsNotice = true;
        AureumMod.saveConfigAndRefreshProfile();
        closeScreen();
    }

    public static int computeWindowWidth(int screenWidth) {
        if (screenWidth <= 0) {
            return 280;
        }
        if (screenWidth <= 304) {
            return Math.min(280, Math.max(160, screenWidth - 8));
        }
        return Math.min(screenWidth - 24, 540);
    }

    public static int computeWindowHeight(int screenHeight) {
        if (screenHeight <= 0) {
            return 190;
        }
        if (screenHeight <= 214) {
            return Math.min(190, Math.max(120, screenHeight - 8));
        }
        return Math.min(screenHeight - 24, 340);
    }

    private static int computeScrollHeight(int winH) {
        return Math.max(70, winH - 110);
    }

    public static List<String> wrapText(String text, int maxWidthPx, FontRenderer fontRenderer) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        int safeWidth = Math.max(40, maxWidthPx);
        if (fontRenderer != null) {
            try {
                List<String> formatted = fontRenderer.listFormattedStringToWidth(text, safeWidth);
                if (formatted != null && !formatted.isEmpty()) {
                    return formatted;
                }
            } catch (Throwable ignored) {
            }
        }
        String[] paragraphs = text.split("\\R");
        List<String> raw = new ArrayList<>(paragraphs.length);
        for (String paragraph : paragraphs) {
            String trimmed = paragraph.trim();
            if (!trimmed.isEmpty()) {
                raw.add(trimmed.replaceAll("\\s+", " "));
            }
        }
        if (raw.isEmpty()) {
            return List.of(text);
        }
        List<String> wrapped = SmartTooltipLayout.wrapLines(raw, s -> s.length() * 6, safeWidth);
        return wrapped.isEmpty() ? List.of(text) : Collections.unmodifiableList(wrapped);
    }

    private static int measureText(String text, FontRenderer fontRenderer) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        if (fontRenderer != null) {
            try {
                return fontRenderer.getStringWidth(text);
            } catch (Throwable ignored) {
            }
        }
        return text.length() * 6;
    }

    private static String resolveTitle(List<IncompatibleModRegistry.IncompatibleEntry> incompatible) {
        boolean hasIncompat = incompatible != null && incompatible.stream().anyMatch(e -> e != null);
        return hasIncompat
                ? tr("aureum.compat.title", "Aureum - Incompatible Render Mod(s) Detected")
                : tr("aureum.compat.replaced_title", "Aureum - Redundant Mod(s) Detected");
    }

    private static List<IncompatibleModRegistry.IncompatibleEntry> sanitizeEntries(
            List<IncompatibleModRegistry.IncompatibleEntry> entries
    ) {
        if (entries == null || entries.isEmpty()) {
            return List.of();
        }
        List<IncompatibleModRegistry.IncompatibleEntry> cleaned = new ArrayList<>(entries.size());
        for (IncompatibleModRegistry.IncompatibleEntry entry : entries) {
            if (entry != null) {
                cleaned.add(entry);
            }
        }
        return cleaned.isEmpty() ? List.of() : Collections.unmodifiableList(cleaned);
    }

    private static String safeString(String value) {
        return value != null ? value : "";
    }

    public static String tr(String key, String fallback) {
        return GuiI18n.tr(key, fallback);
    }

    public static void openDirectory(String subFolder) {
        Minecraft mc = Minecraft.getMinecraft();
        File base = mc != null && mc.gameDir != null ? mc.gameDir : new File(".");
        File target = new File(base, subFolder);
        Thread opener = new Thread(() -> openDirectoryAsync(target), "Aureum-OpenDir");
        opener.setDaemon(true);
        opener.start();
    }

    private static void openDirectoryAsync(File target) {
        if (!target.exists()) {
            target.mkdirs();
        }
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(target);
                return;
            }
        } catch (Throwable t) {
            AureumMod.LOGGER.warn("Desktop.open failed for {}", target, t);
        }
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        List<String> cmd = new ArrayList<>(2);
        if (os.contains("win")) {
            cmd.add("explorer");
        } else {
            cmd.add("xdg-open");
        }
        cmd.add(target.getAbsolutePath());
        try {
            new ProcessBuilder(cmd).start();
        } catch (IOException e) {
            AureumMod.LOGGER.warn("Failed opening directory {}", target, e);
        }
    }
}
