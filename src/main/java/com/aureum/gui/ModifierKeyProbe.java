package com.aureum.gui;

import org.lwjgl.input.Keyboard;

final class ModifierKeyProbe {
    private ModifierKeyProbe() {
    }

    static boolean isLeftCtrlHeld() {
        return Keyboard.isCreated() && Keyboard.isKeyDown(Keyboard.KEY_LCONTROL);
    }
}
