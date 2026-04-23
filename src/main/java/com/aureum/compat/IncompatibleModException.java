package com.aureum.compat;

import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiErrorScreen;
import net.minecraftforge.fml.client.CustomModLoadingErrorDisplayException;

import java.util.ArrayList;
import java.util.List;

/**
 * Controlled crash screen displayed when incompatible render mods are present.
 */
public final class IncompatibleModException extends CustomModLoadingErrorDisplayException {
    private final List<IncompatibleModRegistry.IncompatibleEntry> conflicts;

    public IncompatibleModException(List<IncompatibleModRegistry.IncompatibleEntry> conflicts) {
        super(IncompatibleModRegistry.formatConflictSummary(conflicts), null);
        this.conflicts = conflicts;
    }

    @Override
    public void initGui(GuiErrorScreen errorScreen, FontRenderer fontRenderer) {
    }

    @Override
    public void drawScreen(GuiErrorScreen errorScreen, FontRenderer fontRenderer, int mouseX, int mouseY, float partialTicks) {
        errorScreen.drawDefaultBackground();
        int y = 40;
        errorScreen.drawCenteredString(fontRenderer, "Aureum - Incompatible Render Mod(s) Detected", errorScreen.width / 2, y, 0xFF5555);
        y += 22;

        int maxW = Math.max(200, errorScreen.width - 40);
        for (IncompatibleModRegistry.IncompatibleEntry entry : conflicts) {
            String header = "- " + entry.displayName() + " (" + entry.modId() + ")";
            errorScreen.drawCenteredString(fontRenderer, header, errorScreen.width / 2, y, 0xFFAA00);
            y += 12;
            List<String> wrapped = new ArrayList<>(fontRenderer.listFormattedStringToWidth(entry.reason() + " " + entry.action(), maxW));
            for (String line : wrapped) {
                errorScreen.drawCenteredString(fontRenderer, line, errorScreen.width / 2, y, 0xDDDDDD);
                y += 11;
            }
            y += 6;
        }
    }
}
