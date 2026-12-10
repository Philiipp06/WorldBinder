package net.worldbinder.ui.component;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.worldbinder.compat.UiCompat;

/** Custom-drawn button that works with the 26.1–26.3 and the 26.4+ {@code extractContents} signature. */
public abstract class WbButtonBase extends Button {
    protected WbButtonBase(int x, int y, int width, int height, Component message, OnPress onPress, CreateNarration narration) {
        super(x, y, width, height, message, onPress, narration);
    }

    /** Minecraft 26.4+ entry point. */
    protected void extractContents(GuiGraphicsExtractor graphics) {
        extractButton(graphics, UiCompat.mouseX(graphics), UiCompat.mouseY(graphics), UiCompat.partial(graphics));
    }

    /** Minecraft 26.1–26.3 entry point. */
    protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partial) {
        extractButton(graphics, mouseX, mouseY, partial);
    }

    protected abstract void extractButton(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partial);

    protected final boolean highlighted() { return UiCompat.highlighted(this); }
}
