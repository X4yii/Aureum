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
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.resources.I18n;

import java.awt.Desktop;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class CompatibilityScreen extends GuiBaseScreen {
    private static final int ACCENT_INCOMPAT = 0xFFE05252;
    private static final int ACCENT_REPLACED = 0xFFE5B842;
    private static final int CARD_BORDER_INCOMPAT = 0xFF6B2B2B;
    private static final int CARD_BORDER_REPLACED = 0xFF3E4E68;
    private static final int BADGE_BG_INCOMPAT = 0x55E05252;
    private static final int BADGE_BG_REPLACED = 0x55E5B842;
    private static final int BADGE_FEATURE = 0xFF4FB3E8;
    private static final int TEXT_SUBTITLE = 0xFFA2AEC0;
    private static final int TEXT_BODY = 0xFFD0D8E4;
    private static final int TEXT_ACTION = 0xFFE8C872;
    private static final int DIVIDER_COLOR = 0xFF262C3A;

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
        this.dimColor = 0xD8080A10;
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
        setTheme(AureumTheme.INSTANCE);

        int winW = computeWindowWidth(this.width);
        int winH = computeWindowHeight(this.height);
        int innerW = Math.max(200, winW - 20);
        int accentColor = this.blocking ? ACCENT_INCOMPAT : ACCENT_REPLACED;

        this.window = createCenteredWindow(winW, winH);
        this.window.setTheme(AureumTheme.INSTANCE);
        this.window.setPadding(new Insets(10));
        this.window.setGap(8);

        this.accentBar = new GuiPanel(0, 0, innerW, 3);
        this.accentBar.setBackgroundColor(accentColor);
        this.accentBar.setCornerRadius(2);
        this.window.addChild(this.accentBar);

        this.headerColumn = GuiPanel.column(3);
        this.headerColumn.setWidth(innerW);
        this.window.addChild(this.headerColumn);

        this.divider = new GuiPanel(0, 0, innerW, 1);
        this.divider.setBackgroundColor(DIVIDER_COLOR);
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
        int accentColor = this.blocking ? ACCENT_INCOMPAT : ACCENT_REPLACED;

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

    @Override
    protected void keyTyped(char typedChar, int keyCode) throws IOException {
        if (keyCode == 1 && this.blocking) {
            return;
        }
        super.keyTyped(typedChar, keyCode);
    }

    private void rebuildHeader(int innerW, int accentColor) {
        this.headerColumn.clearChildren();
        String titleText = this.blocking
                ? tr("aureum.compat.title", "Aureum - Incompatible Render Mod(s) Detected")
                : tr("aureum.compat.replaced_title", "Aureum - Redundant Mod(s) Detected");
        String subtitleText = this.blocking
                ? tr("aureum.compat.subtitle", "Resolve the conflicts below before starting Minecraft with Aureum.")
                : tr("aureum.compat.replaced_subtitle", "These mods provide features already built into Aureum and can be safely removed.");

        GuiLabel titleLabel = new GuiLabel(0, 0, titleText, accentColor);
        titleLabel.setWidth(innerW);
        this.headerColumn.addChild(titleLabel);

        for (String line : wrapText(subtitleText, innerW, this.fontRenderer)) {
            GuiLabel subLabel = new GuiLabel(0, 0, line, TEXT_SUBTITLE);
            subLabel.setWidth(innerW);
            this.headerColumn.addChild(subLabel);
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
            this.contentScroll.addChild(buildSectionHeader(sectionTitle, cardW, ACCENT_INCOMPAT));
            for (IncompatibleModRegistry.IncompatibleEntry entry : this.incompatible) {
                this.contentScroll.addChild(buildEntryCard(entry, cardW));
            }
        }

        if (!this.replaced.isEmpty()) {
            String sectionTitle = tr("aureum.compat.section.replaced", "Replaced by Aureum (Recommended to Remove)")
                    + " (" + this.replaced.size() + ")";
            this.contentScroll.addChild(buildSectionHeader(sectionTitle, cardW, ACCENT_REPLACED));
            for (IncompatibleModRegistry.IncompatibleEntry entry : this.replaced) {
                this.contentScroll.addChild(buildEntryCard(entry, cardW));
            }
        }

        this.contentScroll.setScrollY(0);
        this.contentScroll.requestLayout();
    }

    private GuiPanel buildSectionHeader(String text, int width, int color) {
        GuiPanel row = new GuiPanel(0, 0, width, 14);
        row.setFlexDirection(FlexDirection.HORIZONTAL);
        row.setAlignItems(FlexAlign.CENTER);
        row.setPadding(new Insets(2, 2, 0, 2));
        GuiLabel lbl = new GuiLabel(0, 0, text, color);
        lbl.setWidth(Math.max(40, width - 4));
        row.addChild(lbl);
        return row;
    }

    private GuiPanel buildEntryCard(IncompatibleModRegistry.IncompatibleEntry entry, int cardW) {
        boolean isIncompat = entry.isIncompatible();
        int accentColor = isIncompat ? ACCENT_INCOMPAT : ACCENT_REPLACED;
        int borderColor = isIncompat ? CARD_BORDER_INCOMPAT : CARD_BORDER_REPLACED;
        int badgeBg = isIncompat ? BADGE_BG_INCOMPAT : BADGE_BG_REPLACED;

        int innerW = Math.max(120, cardW - 16);
        List<String> reasonLines = wrapText(entry.reason(), innerW, this.fontRenderer);
        List<String> actionLines = wrapText(entry.action(), innerW, this.fontRenderer);
        boolean hasFeature = entry.replacedFeature() != null && !entry.replacedFeature().isBlank();

        int cardH = 12 + 14 + (hasFeature ? 13 : 0)
                + Math.max(1, reasonLines.size()) * 11
                + Math.max(1, actionLines.size()) * 11
                + 10;

        GuiPanel card = new GuiPanel(0, 0, cardW, cardH);
        card.setFlexDirection(FlexDirection.VERTICAL);
        card.setPadding(new Insets(6, 8, 6, 8));
        card.setGap(3);
        card.setBackgroundColor(AureumTheme.INSTANCE.getCardBackgroundColor());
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
        GuiLabel nameLabel = new GuiLabel(0, 0, headerText, AureumTheme.INSTANCE.getTextColor());
        nameLabel.setFlexGrow(1.0f);
        nameLabel.setWidth(Math.max(40, innerW - badgeW - 8));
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
            String featureText = tr("aureum.compat.covered_by", "Covered by: ") + entry.replacedFeature();
            GuiLabel featureLabel = new GuiLabel(0, 0, featureText, BADGE_FEATURE);
            featureLabel.setWidth(innerW);
            card.addChild(featureLabel);
        }

        for (String line : reasonLines) {
            GuiLabel lineLabel = new GuiLabel(0, 0, line, TEXT_BODY);
            lineLabel.setWidth(innerW);
            card.addChild(lineLabel);
        }

        for (String line : actionLines) {
            GuiLabel lineLabel = new GuiLabel(0, 0, line, TEXT_ACTION);
            lineLabel.setWidth(innerW);
            card.addChild(lineLabel);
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

            this.footerRow.addChild(new GuiButton(0, 0, cfgW, 20, openCfgLbl, () -> openDirectory("config"))
                    .withVariant(GuiButton.Variant.SECONDARY));
            this.footerRow.addChild(new GuiButton(0, 0, modsW, 20, openModsLbl, () -> openDirectory("mods"))
                    .withVariant(GuiButton.Variant.DEFAULT));
            this.footerRow.addChild(GuiPanel.spacer());
            this.footerRow.addChild(new GuiButton(0, 0, quitW, 20, quitLbl, this::quitGame)
                    .withVariant(GuiButton.Variant.DANGER));
        } else {
            String openModsLbl = tr("aureum.compat.btn.open_mods", "Open Mods Folder");
            String dontShowLbl = tr("aureum.compat.btn.dont_show", "Don't Show Again");
            String continueLbl = tr("aureum.compat.btn.continue", "Continue");

            int modsW = buttonWidth(openModsLbl, innerW);
            int dontShowW = buttonWidth(dontShowLbl, innerW);
            int continueW = buttonWidth(continueLbl, innerW);

            this.footerRow.addChild(new GuiButton(0, 0, modsW, 20, openModsLbl, () -> openDirectory("mods"))
                    .withVariant(GuiButton.Variant.DEFAULT));
            this.footerRow.addChild(new GuiButton(0, 0, dontShowW, 20, dontShowLbl, this::suppressAndContinue)
                    .withVariant(GuiButton.Variant.GHOST));
            this.footerRow.addChild(GuiPanel.spacer());
            this.footerRow.addChild(new GuiButton(0, 0, continueW, 20, continueLbl, this::closeScreen)
                    .withVariant(GuiButton.Variant.PRIMARY));
        }
    }

    private int buttonWidth(String label, int innerW) {
        int measured = measureText(label, this.fontRenderer) + 18;
        int maxBtnW = Math.max(70, (innerW - 16) / 3);
        return Math.max(70, Math.min(maxBtnW, measured));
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
        if (screenWidth <= 304) {
            return 280;
        }
        return Math.min(screenWidth - 24, 540);
    }

    public static int computeWindowHeight(int screenHeight) {
        if (screenHeight <= 214) {
            return 190;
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
        int maxChars = Math.max(8, safeWidth / 6);
        List<String> lines = new ArrayList<>();
        for (String paragraph : text.split("\\R")) {
            String trimmed = paragraph.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String[] words = trimmed.split("\\s+");
            StringBuilder current = new StringBuilder();
            for (String word : words) {
                if (word.length() > maxChars) {
                    if (current.length() > 0) {
                        lines.add(current.toString());
                        current.setLength(0);
                    }
                    int offset = 0;
                    while (offset < word.length()) {
                        int end = Math.min(word.length(), offset + maxChars);
                        lines.add(word.substring(offset, end));
                        offset = end;
                    }
                    continue;
                }
                if (current.length() == 0) {
                    current.append(word);
                } else if (current.length() + 1 + word.length() <= maxChars) {
                    current.append(' ').append(word);
                } else {
                    lines.add(current.toString());
                    current.setLength(0);
                    current.append(word);
                }
            }
            if (current.length() > 0) {
                lines.add(current.toString());
            }
        }
        return lines.isEmpty() ? List.of(text) : Collections.unmodifiableList(lines);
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
        try {
            String value = I18n.format(key);
            if (value != null && !value.equals(key)) {
                return value;
            }
        } catch (Throwable ignored) {
        }
        return fallback;
    }

    public static void openDirectory(String subFolder) {
        Minecraft mc = Minecraft.getMinecraft();
        File base = mc != null && mc.gameDir != null ? mc.gameDir : new File(".");
        File target = new File(base, subFolder);
        if (!target.exists()) {
            target.mkdirs();
        }
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(target);
                return;
            }
        } catch (Throwable ignored) {
        }
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        List<String> cmd = new ArrayList<>(2);
        if (os.contains("win")) {
            cmd.add("explorer");
        } else if (os.contains("mac")) {
            cmd.add("open");
        } else {
            cmd.add("xdg-open");
        }
        cmd.add(target.getAbsolutePath());
        try {
            new ProcessBuilder(cmd).start();
        } catch (IOException ignored) {
        }
    }
}
