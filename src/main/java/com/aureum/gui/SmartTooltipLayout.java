package com.aureum.gui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.ToIntFunction;

public final class SmartTooltipLayout {
    public static final int CURSOR_OFFSET = 12;
    public static final int SCREEN_MARGIN = 4;

    public enum Placement {
        AUTO,
        RIGHT,
        LEFT
    }

    public record Position(int x, int y) {
    }

    private SmartTooltipLayout() {
    }

    public static int computeMaxTextWidth(int screenWidth) {
        if (screenWidth <= 0) {
            return 160;
        }
        return Math.min(210, Math.max(130, screenWidth / 3));
    }

    public static List<String> wrapLines(List<String> rawLines, ToIntFunction<String> widthMeasure, int maxWidthPx) {
        if (rawLines == null || rawLines.isEmpty()) {
            return Collections.emptyList();
        }
        ToIntFunction<String> measure = widthMeasure != null ? widthMeasure : String::length;
        int limit = Math.max(1, maxWidthPx);
        List<String> out = new ArrayList<>(rawLines.size() * 2);
        StringBuilder current = new StringBuilder(64);

        for (int i = 0, n = rawLines.size(); i < n; i++) {
            String raw = rawLines.get(i);
            if (raw == null || raw.isEmpty()) {
                out.add("");
                continue;
            }
            if (measure.applyAsInt(raw) <= limit) {
                out.add(raw);
                continue;
            }
            current.setLength(0);
            int len = raw.length();
            int pos = 0;
            boolean emittedAny = false;
            while (pos < len) {
                while (pos < len && raw.charAt(pos) == ' ') {
                    pos++;
                }
                if (pos >= len) {
                    break;
                }
                int wordEnd = pos;
                while (wordEnd < len && raw.charAt(wordEnd) != ' ') {
                    wordEnd++;
                }
                String word = raw.substring(pos, wordEnd);
                if (measure.applyAsInt(word) > limit) {
                    if (current.length() > 0) {
                        out.add(current.toString());
                        emittedAny = true;
                        current.setLength(0);
                    }
                    int wPos = 0;
                    int wLen = word.length();
                    while (wPos < wLen) {
                        int cut = wPos + 1;
                        while (cut < wLen && measure.applyAsInt(word.substring(wPos, cut + 1)) <= limit) {
                            cut++;
                        }
                        out.add(word.substring(wPos, cut));
                        emittedAny = true;
                        wPos = cut;
                    }
                } else if (current.length() == 0) {
                    current.append(word);
                } else {
                    String candidate = current + " " + word;
                    if (measure.applyAsInt(candidate) <= limit) {
                        current.append(' ').append(word);
                    } else {
                        out.add(current.toString());
                        emittedAny = true;
                        current.setLength(0);
                        current.append(word);
                    }
                }
                pos = wordEnd;
            }
            if (current.length() > 0) {
                out.add(current.toString());
            } else if (!emittedAny) {
                out.add("");
            }
        }
        return out;
    }

    public static Position computePosition(
            int boxW,
            int boxH,
            int mouseX,
            int mouseY,
            int screenW,
            int screenH,
            Placement placement
    ) {
        Placement resolved = placement != null ? placement : Placement.AUTO;
        long safeBoxW = Math.max(0L, boxW);
        long safeBoxH = Math.max(0L, boxH);
        long margin = SCREEN_MARGIN;
        long maxX = Math.max(margin, (long) screenW - safeBoxW - margin);
        long maxY = Math.max(margin, (long) screenH - safeBoxH - margin);

        long rightX = (long) mouseX + CURSOR_OFFSET;
        long leftX = (long) mouseX - CURSOR_OFFSET - safeBoxW;
        boolean rightFits = rightX + safeBoxW <= (long) screenW - margin;
        boolean leftFits = leftX >= margin;

        long x;
        if (resolved == Placement.LEFT) {
            if (leftFits) {
                x = leftX;
            } else {
                x = rightFits ? rightX : margin;
            }
        } else if (resolved == Placement.RIGHT) {
            if (rightFits) {
                x = rightX;
            } else {
                x = leftFits ? leftX : maxX;
            }
        } else {
            boolean preferLeft = (long) mouseX * 2L > (long) screenW;
            if (preferLeft) {
                if (leftFits) {
                    x = leftX;
                } else if (rightFits) {
                    x = rightX;
                } else {
                    x = ((long) mouseX - margin) >= ((long) screenW - margin - (long) mouseX) ? margin : maxX;
                }
            } else {
                if (rightFits) {
                    x = rightX;
                } else if (leftFits) {
                    x = leftX;
                } else {
                    x = ((long) screenW - margin - (long) mouseX) >= ((long) mouseX - margin) ? maxX : margin;
                }
            }
        }
        x = Math.max(margin, Math.min(maxX, x));

        long y = (long) mouseY - CURSOR_OFFSET;
        if (y + safeBoxH > (long) screenH - margin) {
            y = (long) screenH - safeBoxH - margin;
        }
        y = Math.max(margin, Math.min(maxY, y));
        return new Position((int) x, (int) y);
    }
}
