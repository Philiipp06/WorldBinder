package net.worldbinder.ui.component;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.worldbinder.compat.UiCompat;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;

/**
 * Base of every WorldBinder screen. Minecraft 26.4 dropped mouse and partial-tick parameters from
 * {@code extractRenderState}; both entry points end in {@link #extractFrame}, so one jar runs on 26.1–26.4.
 */
public abstract class WbScreen extends Screen {
    private static final MethodHandle SUPER_RENDER = UiCompat.special(MethodHandles.lookup(), Screen.class, "extractRenderState", WbScreen.class);

    protected WbScreen(Component title) { super(title); }

    /** Minecraft 26.4+ entry point. */
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        extractFrame(graphics, UiCompat.mouseX(graphics), UiCompat.mouseY(graphics), UiCompat.partial(graphics));
    }

    /** Minecraft 26.1–26.3 entry point. */
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partial) {
        extractFrame(graphics, mouseX, mouseY, partial);
    }

    /**
     * Draws this screen. {@code super.extractFrame} draws the vanilla widgets as if the mouse were at the given
     * position, so scaled screens can pass their virtual coordinates on every supported version.
     */
    protected void extractFrame(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partial) {
        UiCompat.withMouse(graphics, mouseX, mouseY, () -> UiCompat.invokeSpecial(SUPER_RENDER, this, graphics, mouseX, mouseY, partial));
    }
}
