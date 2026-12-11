package com.aureum.gui.recommendation;

public record OptionRecommendation(
        Level level,
        String recommendedValue,
        String reason
) {
    public enum Level {
        NONE,
        OPTIMAL,
        TIP,
        WARN,
        FALLBACK
    }

    public static final OptionRecommendation NONE = new OptionRecommendation(Level.NONE, "", "");

    public OptionRecommendation {
        level = level != null ? level : Level.NONE;
        recommendedValue = recommendedValue != null ? recommendedValue.trim() : "";
        reason = reason != null ? reason.trim() : "";
    }

    public static OptionRecommendation optimal(String reason) {
        return new OptionRecommendation(Level.OPTIMAL, "", reason);
    }

    public static OptionRecommendation tip(String recommendedValue, String reason) {
        return new OptionRecommendation(Level.TIP, recommendedValue, reason);
    }

    public static OptionRecommendation warn(String recommendedValue, String reason) {
        return new OptionRecommendation(Level.WARN, recommendedValue, reason);
    }

    public static OptionRecommendation fallback(String recommendedValue, String reason) {
        return new OptionRecommendation(Level.FALLBACK, recommendedValue, reason);
    }

    public boolean isActive() {
        return level != Level.NONE && (!reason.isEmpty() || !recommendedValue.isEmpty());
    }

    public String formatTooltipSuffix() {
        if (!isActive()) {
            return "";
        }
        String header = switch (level) {
            case OPTIMAL -> com.aureum.gui.GuiI18n.tr("aureum.rec.optimal", "[Recommended]");
            case TIP -> com.aureum.gui.GuiI18n.tr("aureum.rec.tip", "[Hardware Tip]");
            case WARN -> com.aureum.gui.GuiI18n.tr("aureum.rec.warn", "[Warning]");
            case FALLBACK -> com.aureum.gui.GuiI18n.tr("aureum.rec.fallback", "[Fallback]");
            case NONE -> "";
        };
        StringBuilder sb = new StringBuilder();
        sb.append("\n\n").append(header);
        if (!recommendedValue.isEmpty()) {
            sb.append(' ').append(com.aureum.gui.GuiI18n.tr("aureum.rec.suggested", "Suggested: %s", recommendedValue));
        }
        if (!reason.isEmpty()) {
            sb.append(!recommendedValue.isEmpty() ? " - " : " ").append(reason);
        }
        return sb.toString();
    }
}
