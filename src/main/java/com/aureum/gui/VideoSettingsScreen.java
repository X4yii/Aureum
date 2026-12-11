package com.aureum.gui;

import com.aureum.AureumMod;
import com.aureum.gui.components.ClippedLabel;
import com.aureum.gui.components.CommitSliderFloat;
import com.aureum.gui.components.CommitSliderInt;
import com.aureum.gui.recommendation.OptionRecommendation;
import com.aureum.gui.settings.OptionDescriptor;
import com.aureum.gui.settings.SettingsCategory;
import com.aureum.gui.settings.SettingsContext;
import com.aureum.gui.settings.SettingsRegistry;
import com.x4yi.x4ui.client.gui.base.GuiBaseScreen;
import com.x4yi.x4ui.client.gui.component.GuiButton;
import com.x4yi.x4ui.client.gui.component.GuiComponent;
import com.x4yi.x4ui.client.gui.component.GuiLabel;
import com.x4yi.x4ui.client.gui.component.GuiPanel;
import com.x4yi.x4ui.client.gui.component.GuiScrollPanel;
import com.x4yi.x4ui.client.gui.component.GuiTextInput;
import com.x4yi.x4ui.client.gui.component.layout.FlexAlign;
import com.x4yi.x4ui.client.gui.component.layout.FlexDirection;
import com.x4yi.x4ui.client.gui.utils.GuiBuilder;
import com.x4yi.x4ui.client.gui.utils.Insets;
import com.x4yi.x4ui.client.gui.utils.ScreenBackdrop;
import com.x4yi.x4ui.common.State;
import net.minecraft.client.gui.GuiScreen;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class VideoSettingsScreen extends GuiBaseScreen {
    private static final int TAB_GAP = 4;

    private SettingsCategory activeCategory = SettingsCategory.GENERAL;
    private String searchQuery = "";
    private GuiPanel window;
    private GuiPanel divider;
    private GuiScrollPanel contentScroll;
    private GuiPanel tabsRow;
    private int scrollViewWidth = 400;
    private boolean internalsRevealed = false;
    private final List<SettingsCategory> visibleCategories = new ArrayList<>();
    private final List<GuiButton> tabButtons = new ArrayList<>();
    private final List<OptionDescriptor> allOptions = new ArrayList<>();
    private final List<Runnable> activeCommitters = new ArrayList<>();
    private final IdentityHashMap<GuiComponent, SmartTooltipLayout.Placement> tilePlacements = new IdentityHashMap<>();
    private final IdentityHashMap<GuiComponent, OptionRecommendation.Level> tileRecLevels = new IdentityHashMap<>();
    private final List<Runnable> recommendationRefreshers = new ArrayList<>();
    private boolean closingScreen = false;

    public VideoSettingsScreen(GuiScreen parent) {
        this(parent, SettingsCategory.GENERAL, "");
    }

    public VideoSettingsScreen(GuiScreen parent, SettingsCategory initialCategory, String initialSearch) {
        super(parent, GuiI18n.tr("aureum.gui.title", "Video Settings"));
        this.activeCategory = initialCategory != null ? initialCategory : SettingsCategory.GENERAL;
        this.searchQuery = initialSearch != null ? initialSearch : "";
        setTheme(UiTheme.INSTANCE);
        setDimColor(UiTheme.INSTANCE.getWindowBackdropDimColor());
        setBackdrop(ScreenBackdrop.THEME_DEFAULT);
    }

    private static int computeWinW(int screenW) {
        if (screenW <= 0) {
            return 480;
        }
        return Math.min(Math.max(120, screenW - 8), Math.max(260, Math.min(screenW - 16, 560)));
    }

    private static int computeWinH(int screenH) {
        if (screenH <= 0) {
            return 280;
        }
        return Math.min(Math.max(120, screenH - 8), Math.max(190, Math.min(screenH - 16, 330)));
    }

    static int[] computeTabWidths(int availableWidth, int tabCount, int gap) {
        if (tabCount <= 0) {
            return new int[0];
        }
        long safeGap = Math.max(0L, gap);
        long totalGap = safeGap * (long) (tabCount - 1);
        long usableLong = Math.max(0L, (long) availableWidth - totalGap);
        int usable = (int) Math.min(Integer.MAX_VALUE, usableLong);
        int base = usable / tabCount;
        int rem = usable % tabCount;
        int[] widths = new int[tabCount];
        for (int i = 0; i < tabCount; i++) {
            widths[i] = base + (i < rem ? 1 : 0);
        }
        return widths;
    }

    static List<SettingsCategory> resolveVisibleCategories(SettingsCategory activeCategory, boolean leftCtrlHeld) {
        SettingsCategory[] all = SettingsCategory.values();
        List<SettingsCategory> visible = new ArrayList<>(all.length);
        for (SettingsCategory cat : all) {
            if (!cat.isHiddenByDefault() || leftCtrlHeld || cat == activeCategory) {
                visible.add(cat);
            }
        }
        return visible;
    }

    static boolean isOptionVisibleInSearch(OptionDescriptor entry, SettingsCategory activeCategory, boolean leftCtrlHeld) {
        if (entry == null) {
            return false;
        }
        SettingsCategory cat = entry.category();
        return !cat.isHiddenByDefault() || leftCtrlHeld || cat == activeCategory;
    }

    private static boolean isLeftCtrlHeld() {
        return ModifierKeyProbe.isLeftCtrlHeld();
    }

    private int measureButtonWidth(String text, int minW) {
        int textW = this.fontRenderer != null ? this.fontRenderer.getStringWidth(text) : text.length() * 6;
        return Math.max(minW, textW + 16);
    }

    @Override
    protected void initComponents() {
        setTheme(UiTheme.INSTANCE);
        visibleCategories.clear();
        tabButtons.clear();
        allOptions.clear();
        activeCommitters.clear();
        tilePlacements.clear();
        tileRecLevels.clear();
        recommendationRefreshers.clear();
        closingScreen = false;

        int winW = computeWinW(this.width);
        int winH = computeWinH(this.height);
        this.window = createCenteredWindow(winW, winH);
        this.window.setTheme(UiTheme.INSTANCE);
        this.window.setBackgroundColor(UiTheme.INSTANCE.getBackgroundColor());
        this.window.setBorderColor(UiTheme.INSTANCE.getWindowBorderColor());
        this.window.setBorderWidth(1);
        this.window.setCornerRadius(4);
        this.window.setPadding(new Insets(8));
        this.window.setGap(6);

        GuiPanel header = GuiPanel.row(6);
        header.addChild(GuiLabel.of(GuiI18n.tr("aureum.gui.title", "Video Settings"), UiTheme.INSTANCE.getPrimaryColor()));
        header.addChild(GuiPanel.spacer());

        int searchW = winW < 360 ? 96 : 136;
        GuiTextInput searchInput = new GuiTextInput(0, 0, searchW, 16);
        searchInput.setPlaceholder(GuiI18n.tr("aureum.gui.search", "Search..."));
        if (!this.searchQuery.isEmpty()) {
            searchInput.setText(this.searchQuery);
        }
        searchInput.setOnTextChanged(q -> {
            this.searchQuery = q != null ? q.trim().toLowerCase(Locale.ROOT) : "";
            rebuildGrid();
        });
        header.addChild(searchInput);
        window.addChild(header);

        this.tabsRow = GuiPanel.row(TAB_GAP);
        this.internalsRevealed = isLeftCtrlHeld() || this.activeCategory.isHiddenByDefault();
        rebuildTabsRow(winW, this.internalsRevealed);
        window.addChild(tabsRow);

        this.divider = new GuiPanel(0, 0, winW - 16, 1);
        this.divider.setBackgroundColor(UiTheme.INSTANCE.getDividerColor());
        window.addChild(this.divider);

        this.scrollViewWidth = winW - 16;
        int scrollH = Math.max(80, winH - 97);
        this.contentScroll = new GuiScrollPanel(0, 0, this.scrollViewWidth, scrollH);
        this.contentScroll.setFlexGrow(1.0f);
        window.addChild(this.contentScroll);

        GuiPanel footer = GuiPanel.row(6);
        String resetLbl = GuiI18n.tr("aureum.gui.reset", "Reset");
        String reloadLbl = GuiI18n.tr("aureum.gui.reload", "Reload");
        String doneLbl = GuiI18n.tr("aureum.gui.done", "Done");
        GuiButton resetBtn = GuiButton.of(measureButtonWidth(resetLbl, 62), 18, resetLbl, this::resetDefaults);
        GuiButton reloadBtn = GuiButton.of(measureButtonWidth(reloadLbl, 62), 18, reloadLbl, this::recalculateHardwareDefaults);
        footer.addChild(resetBtn);
        footer.addChild(reloadBtn);
        footer.addChild(GuiPanel.spacer());
        GuiButton doneBtn = GuiButton.of(measureButtonWidth(doneLbl, 76), 18, doneLbl, this::closeScreen)
                .withVariant(GuiButton.Variant.PRIMARY);
        footer.addChild(doneBtn);
        window.addChild(footer);

        SettingsContext ctx = new SettingsContext(
                this.mc != null ? this.mc.gameSettings : null,
                AureumMod.getConfig(),
                () -> {
                    if (!this.closingScreen) {
                        GuiBuilder.open(new VideoSettingsScreen(this.parentScreen, this.activeCategory, this.searchQuery));
                    }
                }
        );
        allOptions.addAll(SettingsRegistry.collectAll(ctx));
        updateTabButtons();
        rebuildGrid();
    }

    private void rebuildTabsRow(int winW, boolean showHidden) {
        if (this.tabsRow == null) {
            return;
        }
        this.tabsRow.clearChildren();
        this.tabButtons.clear();
        this.visibleCategories.clear();
        this.visibleCategories.addAll(resolveVisibleCategories(this.activeCategory, showHidden));
        int[] tabWidths = computeTabWidths(winW - 16, this.visibleCategories.size(), TAB_GAP);
        for (int i = 0; i < this.visibleCategories.size(); i++) {
            SettingsCategory cat = this.visibleCategories.get(i);
            GuiButton tabBtn = new GuiButton(0, 0, tabWidths[i], 18, cat.label(), () -> {
                this.activeCategory = cat;
                syncHiddenCategoryVisibility();
                updateTabButtons();
                rebuildGrid();
            }).withVariant(GuiButton.Variant.SECONDARY);
            this.tabButtons.add(tabBtn);
            this.tabsRow.addChild(tabBtn);
        }
        updateTabButtons();
    }

    private void syncHiddenCategoryVisibility() {
        boolean shouldShow = isLeftCtrlHeld() || this.activeCategory.isHiddenByDefault();
        if (shouldShow == this.internalsRevealed) {
            return;
        }
        this.internalsRevealed = shouldShow;
        int winW = this.window != null ? this.window.getWidth() : computeWinW(this.width);
        rebuildTabsRow(winW, shouldShow);
        if (!this.searchQuery.isEmpty()) {
            rebuildGrid();
        }
        if (this.rootPanel != null) {
            this.rootPanel.requestLayout();
        }
    }

    @Override
    protected void onScreenResize(int newWidth, int newHeight) {
        if (this.window == null) {
            return;
        }
        int winW = computeWinW(newWidth);
        int winH = computeWinH(newHeight);
        this.window.setWidth(winW);
        this.window.setHeight(winH);
        this.window.setX((newWidth - winW) / 2);
        this.window.setY((newHeight - winH) / 2);

        int[] tabWidths = computeTabWidths(winW - 16, tabButtons.size(), TAB_GAP);
        for (int i = 0; i < tabButtons.size(); i++) {
            tabButtons.get(i).setWidth(tabWidths[i]);
        }

        this.scrollViewWidth = winW - 16;
        if (this.divider != null) {
            this.divider.setWidth(this.scrollViewWidth);
        }
        if (this.contentScroll != null) {
            this.contentScroll.setWidth(this.scrollViewWidth);
            this.contentScroll.setHeight(Math.max(80, winH - 97));
        }
        rebuildGrid();
        this.rootPanel.requestLayout();
    }

    private GuiComponent buildControl(OptionDescriptor.ControlSpec spec, Runnable onStateChanged) {
        if (spec instanceof OptionDescriptor.ToggleSpec toggle) {
            boolean initial = toggle.getter().getAsBoolean();
            GuiButton btn = new GuiButton(0, 0, 54, 18, initial ? "ON" : "OFF", null);
            btn.withVariant(initial ? GuiButton.Variant.SUCCESS : GuiButton.Variant.DEFAULT);
            btn.setOnClick(() -> {
                toggle.onToggle().run();
                boolean now = toggle.getter().getAsBoolean();
                btn.setText(now ? "ON" : "OFF");
                btn.withVariant(now ? GuiButton.Variant.SUCCESS : GuiButton.Variant.DEFAULT);
                if (onStateChanged != null) {
                    onStateChanged.run();
                }
            });
            return btn;
        }
        if (spec instanceof OptionDescriptor.CycleSpec cycle) {
            GuiButton btn = new GuiButton(0, 0, 86, 18, cycle.labelGetter().get(), null);
            btn.setOnClick(() -> {
                cycle.onCycle().run();
                btn.setText(cycle.labelGetter().get());
                if (onStateChanged != null) {
                    onStateChanged.run();
                }
            });
            return btn;
        }
        if (spec instanceof OptionDescriptor.IntSliderSpec sliderSpec) {
            int clamped = Math.max(sliderSpec.min(), Math.min(sliderSpec.max(), sliderSpec.getter().getAsInt()));
            State<Integer> state = new State<>(clamped);
            ClippedLabel valLabel = new ClippedLabel(36, 14, sliderSpec.formatter().apply(state.get()), UiTheme.INSTANCE.getPrimaryColor())
                    .withRightAligned(true);
            CommitSliderInt slider = new CommitSliderInt(
                    76, 14, state, sliderSpec.min(), sliderSpec.max(), sliderSpec.step(),
                    v -> valLabel.setText(sliderSpec.formatter().apply(v)),
                    v -> {
                        sliderSpec.onCommit().accept(v);
                        if (onStateChanged != null) {
                            onStateChanged.run();
                        }
                    }
            );
            activeCommitters.add(slider::commitIfChanged);
            return wrapSlider(slider, valLabel);
        }
        OptionDescriptor.FloatSliderSpec floatSpec = (OptionDescriptor.FloatSliderSpec) spec;
        float raw = floatSpec.getter().get();
        float clamped = Float.isFinite(raw) ? Math.max(floatSpec.min(), Math.min(floatSpec.max(), raw)) : floatSpec.min();
        State<Float> state = new State<>(clamped);
        ClippedLabel valLabel = new ClippedLabel(36, 14, floatSpec.formatter().apply(state.get()), UiTheme.INSTANCE.getPrimaryColor())
                .withRightAligned(true);
        CommitSliderFloat slider = new CommitSliderFloat(
                76, 14, state, floatSpec.min(), floatSpec.max(), floatSpec.step(),
                v -> valLabel.setText(floatSpec.formatter().apply(v)),
                v -> {
                    floatSpec.onCommit().accept(v);
                    if (onStateChanged != null) {
                        onStateChanged.run();
                    }
                }
        );
        activeCommitters.add(slider::commitIfChanged);
        return wrapSlider(slider, valLabel);
    }

    private static GuiPanel wrapSlider(GuiComponent slider, ClippedLabel valLabel) {
        GuiPanel controlRow = GuiPanel.row(4);
        controlRow.setHugContent(false);
        controlRow.withPercentWidth(-1.0f);
        controlRow.setWidth(116);
        controlRow.setHeight(18);
        controlRow.addChild(slider);
        controlRow.addChild(valLabel);
        return controlRow;
    }

    private void flushPendingCommits() {
        for (int i = 0, n = activeCommitters.size(); i < n; i++) {
            activeCommitters.get(i).run();
        }
    }

    @Override
    public void onGuiClosed() {
        closingScreen = true;
        flushPendingCommits();
        super.onGuiClosed();
    }

    @Override
    protected void onScreenTick() {
        syncHiddenCategoryVisibility();
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        syncHiddenCategoryVisibility();
        UiTheme.INSTANCE.setActiveTooltipContextProvider(this::resolveTooltipContext);
        try {
            super.drawScreen(mouseX, mouseY, partialTicks);
        } finally {
            UiTheme.INSTANCE.resetTooltipContext();
        }
    }

    private UiTheme.TooltipContext resolveTooltipContext(int mouseX, int mouseY) {
        GuiComponent source = this.rootPanel != null ? this.rootPanel.getTooltipSource(mouseX, mouseY) : null;
        if (source == null) {
            return null;
        }
        return new UiTheme.TooltipContext(tilePlacements.get(source), tileRecLevels.get(source));
    }

    private void rebuildGrid() {
        flushPendingCommits();
        activeCommitters.clear();
        tilePlacements.clear();
        tileRecLevels.clear();
        recommendationRefreshers.clear();
        GuiPanel content = this.contentScroll.getContentPanel();
        content.clearChildren();
        content.setGap(5);

        int usableW = Math.max(200, this.scrollViewWidth - 10);
        boolean twoColumns = usableW >= 430;
        int cardW = twoColumns ? (usableW - 6) / 2 : usableW;

        if (!searchQuery.isEmpty()) {
            boolean leftCtrl = isLeftCtrlHeld();
            List<OptionDescriptor> filtered = new ArrayList<>();
            for (OptionDescriptor entry : allOptions) {
                if (isOptionVisibleInSearch(entry, activeCategory, leftCtrl)
                        && entry.searchText().contains(searchQuery)) {
                    filtered.add(entry);
                }
            }
            addOptionRows(filtered, usableW, cardW, twoColumns);
        } else if (activeCategory == SettingsCategory.HARDWARE) {
            HardwareDiagnosticsPanel.populate(
                    this.contentScroll,
                    usableW,
                    AureumMod.getHardwareReport(),
                    this::recalculateHardwareDefaults
            );
        } else {
            if (activeCategory == SettingsCategory.INTERNALS) {
                this.contentScroll.addChild(buildInternalsWarningBanner(usableW));
            }
            Map<String, List<OptionDescriptor>> bySection = new LinkedHashMap<>();
            for (OptionDescriptor entry : allOptions) {
                if (entry.category() == activeCategory) {
                    bySection.computeIfAbsent(entry.section(), k -> new ArrayList<>()).add(entry);
                }
            }
            boolean showHeaders = bySection.size() > 1;
            for (Map.Entry<String, List<OptionDescriptor>> group : bySection.entrySet()) {
                if (showHeaders) {
                    this.contentScroll.addChild(buildSectionHeader(group.getKey(), usableW));
                }
                addOptionRows(group.getValue(), usableW, cardW, twoColumns);
            }
        }
        this.contentScroll.setScrollY(0);
        this.contentScroll.setTargetScrollY(0);
        this.contentScroll.requestLayout();
    }

    private GuiPanel buildInternalsWarningBanner(int width) {
        GuiPanel card = new GuiPanel(0, 0, width, 40);
        card.setFlexDirection(FlexDirection.VERTICAL);
        card.setHugContent(true);
        card.setPadding(new Insets(6, 8, 6, 8));
        card.setGap(4);
        card.setBackgroundColor(UiTheme.INSTANCE.getCardBackgroundColor());
        card.setBorderColor(UiTheme.INSTANCE.getStatusWarnColor());
        card.setBorderWidth(1);
        card.setCornerRadius(4);

        int innerW = Math.max(120, width - 16);
        String resetText = GuiI18n.tr("aureum.gui.internals.reset", "Reset Internals");
        int btnW = measureButtonWidth(resetText, 96);
        String warnTitle = "! " + GuiI18n.tr("aureum.gui.internals.warn_title", "TECHNICAL INTERNALS - ADVANCED USERS ONLY");

        GuiPanel topRow = GuiPanel.row(6);
        topRow.setAlignItems(FlexAlign.CENTER);
        ClippedLabel titleLbl = new ClippedLabel(
                Math.max(60, innerW - btnW - 8), 14,
                warnTitle,
                UiTheme.INSTANCE.getStatusWarnColor()
        );
        titleLbl.setFlexGrow(1.0f);
        GuiButton resetBtn = new GuiButton(0, 0, btnW, 18, resetText, this::resetInternals)
                .withVariant(GuiButton.Variant.DANGER);
        topRow.addChild(titleLbl);
        topRow.addChild(resetBtn);
        card.addChild(topRow);

        String warnBody = GuiI18n.tr(
                "aureum.gui.internals.warn_body",
                "Surgical scheduler, budget, and integration parameters. Incorrect values may cause stutter, high CPU usage, or broken visuals."
        );
        ClippedLabel bodyLbl = new ClippedLabel(innerW, 12, warnBody, UiTheme.INSTANCE.getMutedTextColor());
        bodyLbl.setTooltip(warnBody);
        card.addChild(bodyLbl);
        return card;
    }

    private void addOptionRows(List<OptionDescriptor> items, int usableW, int cardW, boolean twoColumns) {
        if (twoColumns) {
            for (int i = 0; i < items.size(); i += 2) {
                GuiPanel pairRow = GuiPanel.row(6);
                pairRow.setHugContent(false);
                pairRow.withPercentWidth(-1.0f);
                pairRow.setWidth(usableW);
                pairRow.setHeight(29);
                GuiPanel leftTile = buildOptionTile(items.get(i), cardW);
                tilePlacements.put(leftTile, SmartTooltipLayout.Placement.RIGHT);
                pairRow.addChild(leftTile);
                if (i + 1 < items.size()) {
                    GuiPanel rightTile = buildOptionTile(items.get(i + 1), cardW);
                    tilePlacements.put(rightTile, SmartTooltipLayout.Placement.LEFT);
                    pairRow.addChild(rightTile);
                }
                this.contentScroll.addChild(pairRow);
            }
        } else {
            for (OptionDescriptor entry : items) {
                GuiPanel tile = buildOptionTile(entry, cardW);
                tilePlacements.put(tile, SmartTooltipLayout.Placement.AUTO);
                this.contentScroll.addChild(tile);
            }
        }
    }

    private static GuiPanel buildSectionHeader(String title, int width) {
        GuiPanel row = new GuiPanel(0, 0, width, 14);
        row.setFlexDirection(FlexDirection.HORIZONTAL);
        row.setAlignItems(FlexAlign.CENTER);
        row.setPadding(new Insets(2, 4, 0, 4));
        GuiLabel lbl = new GuiLabel(0, 0, title.toUpperCase(Locale.ROOT), UiTheme.INSTANCE.getPrimaryColor());
        lbl.setWidth(width - 8);
        row.addChild(lbl);
        return row;
    }

    private GuiPanel buildOptionTile(OptionDescriptor entry, int cardW) {
        GuiPanel tile = new GuiPanel(0, 0, cardW, 29);
        tile.setFlexDirection(FlexDirection.HORIZONTAL);
        tile.setAlignItems(FlexAlign.CENTER);
        tile.setPadding(new Insets(4, 8, 4, 8));
        tile.setGap(6);
        tile.setBackgroundColor(UiTheme.INSTANCE.getCardBackgroundColor());
        tile.setBorderColor(UiTheme.INSTANCE.getCardBorderColor());
        tile.setBorderWidth(1);
        tile.setCornerRadius(4);
        tile.setTooltip(entry.tooltip());

        ClippedLabel lbl = new ClippedLabel(Math.max(40, cardW - 120), 14, entry.title(), UiTheme.INSTANCE.getTextColor());
        Runnable refreshRecommendation = () -> applyRecommendationVisuals(tile, lbl, entry);
        recommendationRefreshers.add(refreshRecommendation);
        GuiComponent control = buildControl(entry.control(), this::refreshAllRecommendations);
        lbl.setFlexGrow(1.0f);
        lbl.setWidth(Math.max(40, cardW - control.getWidth() - 22));
        tile.addChild(lbl);
        tile.addChild(control);
        refreshRecommendation.run();
        return tile;
    }

    private void refreshAllRecommendations() {
        for (int i = 0, n = recommendationRefreshers.size(); i < n; i++) {
            recommendationRefreshers.get(i).run();
        }
    }

    private void applyRecommendationVisuals(GuiPanel tile, ClippedLabel lbl, OptionDescriptor entry) {
        OptionRecommendation rec = entry.recommendationSupplier() != null ? entry.recommendationSupplier().get() : null;
        if (rec == null || !rec.isActive()) {
            tileRecLevels.remove(tile);
            tile.setBorderColor(UiTheme.INSTANCE.getCardBorderColor());
            lbl.setText(entry.title());
            lbl.setColor(UiTheme.INSTANCE.getTextColor());
            tile.setTooltip(entry.tooltip());
            return;
        }
        tileRecLevels.put(tile, rec.level());
        String tooltip = entry.tooltip() + rec.formatTooltipSuffix();
        tile.setTooltip(tooltip);
        switch (rec.level()) {
            case OPTIMAL -> {
                tile.setBorderColor(UiTheme.INSTANCE.getRecommendationOptimalColor());
                lbl.setText(entry.title());
                lbl.setColor(UiTheme.INSTANCE.getTextColor());
            }
            case TIP -> {
                int color = UiTheme.INSTANCE.getRecommendationTipColor();
                tile.setBorderColor(UiTheme.INSTANCE.getRecommendationTipBorderColor());
                lbl.setText("i " + entry.title());
                lbl.setColor(color);
            }
            case WARN -> {
                int color = UiTheme.INSTANCE.getRecommendationWarnColor();
                tile.setBorderColor(color);
                lbl.setText("! " + entry.title());
                lbl.setColor(color);
            }
            case FALLBACK -> {
                int color = UiTheme.INSTANCE.getRecommendationFallbackColor();
                tile.setBorderColor(color);
                lbl.setText("! " + entry.title());
                lbl.setColor(color);
            }
            case NONE -> {
                tile.setBorderColor(UiTheme.INSTANCE.getCardBorderColor());
                lbl.setText(entry.title());
                lbl.setColor(UiTheme.INSTANCE.getTextColor());
            }
        }
    }

    private void updateTabButtons() {
        for (int i = 0; i < tabButtons.size() && i < visibleCategories.size(); i++) {
            SettingsCategory cat = visibleCategories.get(i);
            boolean active = cat == activeCategory;
            GuiButton btn = tabButtons.get(i);
            btn.setSelected(false);
            if (active) {
                btn.withVariant(cat == SettingsCategory.INTERNALS ? GuiButton.Variant.DANGER : GuiButton.Variant.PRIMARY);
            } else {
                btn.withVariant(GuiButton.Variant.SECONDARY);
            }
        }
    }

    private void recalculateHardwareDefaults() {
        activeCommitters.clear();
        VideoHotReloadCoordinator.recalculateHardwareDefaults();
        GuiBuilder.open(new VideoSettingsScreen(this.parentScreen, this.activeCategory, this.searchQuery));
    }

    private void resetInternals() {
        activeCommitters.clear();
        VideoHotReloadCoordinator.resetInternals();
        GuiBuilder.open(new VideoSettingsScreen(this.parentScreen, SettingsCategory.INTERNALS, this.searchQuery));
    }

    private void resetDefaults() {
        activeCommitters.clear();
        VideoHotReloadCoordinator.resetDefaults();
        GuiBuilder.open(new VideoSettingsScreen(this.parentScreen, this.activeCategory, this.searchQuery));
    }
}
