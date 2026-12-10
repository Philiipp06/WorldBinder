package net.worldbinder.compat;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;

/**
 * Bridges the GUI render signatures of Minecraft 26.1–26.3 ({@code extract…(graphics, mouseX, mouseY, partial)})
 * and 26.4+ ({@code extract…(graphics)}, where the extractor carries mouse and partial tick).
 * The same source compiles against both, and one jar picks the matching path at runtime.
 */
public final class UiCompat {
    private static final MethodType LEGACY = MethodType.methodType(void.class, GuiGraphicsExtractor.class, int.class, int.class, float.class);
    private static final MethodType MODERN_TYPE = MethodType.methodType(void.class, GuiGraphicsExtractor.class);
    private static final MethodHandles.Lookup PUBLIC = MethodHandles.publicLookup();
    private static final MethodHandle MOUSE_X = getter("mouseX", int.class);
    private static final MethodHandle MOUSE_Y = getter("mouseY", int.class);
    private static final MethodHandle PARTIAL = getter("partialTicks", float.class);
    /** True on Minecraft 26.4+, where render methods no longer receive mouse coordinates. */
    public static final boolean MODERN = MOUSE_X != null;
    private static final MethodHandle SCREEN_RENDER = virtual(Screen.class, "extractRenderState");
    private static final MethodHandle WIDGET_RENDER = virtual(AbstractWidget.class, "extractRenderState");
    private static final Field VISIBLE = visibleField();

    private UiCompat() {}

    public static int mouseX(GuiGraphicsExtractor graphics) { return (int) invokeGetter(MOUSE_X, graphics, 0); }
    public static int mouseY(GuiGraphicsExtractor graphics) { return (int) invokeGetter(MOUSE_Y, graphics, 0); }
    public static float partial(GuiGraphicsExtractor graphics) { return (float) invokeGetter(PARTIAL, graphics, 0.0F); }

    /**
     * Runs {@code action} while the extractor reports the given (for example virtual, scaled) mouse position.
     * On 26.4+ widgets read hover state from the extractor, so scaled screens must translate it there.
     */
    public static void withMouse(GuiGraphicsExtractor graphics, int mouseX, int mouseY, Runnable action) {
        if (!MODERN) { action.run(); return; }
        int oldX = mouseX(graphics), oldY = mouseY(graphics);
        try {
            setMouse(graphics, mouseX, mouseY);
            action.run();
        } finally {
            setMouse(graphics, oldX, oldY);
        }
    }

    private static void setMouse(GuiGraphicsExtractor graphics, int x, int y) {
        var accessor = (net.worldbinder.mixin.GuiGraphicsExtractorAccessor) graphics;
        accessor.worldbinder$setMouseX(x);
        accessor.worldbinder$setMouseY(y);
    }

    /** Renders any screen with the signature of the running Minecraft version. */
    public static void extractScreen(Screen screen, GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partial) {
        invoke(SCREEN_RENDER, screen, graphics, mouseX, mouseY, partial);
    }

    /** Renders any widget with the signature of the running Minecraft version. */
    public static void extractWidget(AbstractWidget widget, GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partial) {
        invoke(WIDGET_RENDER, widget, graphics, mouseX, mouseY, partial);
    }

    /**
     * A {@code super.name(...)} call usable from {@code caller}, with the running
     * version's signature; call it through {@link #invokeSpecial}.
     */
    public static MethodHandle special(MethodHandles.Lookup lookup, Class<?> owner, String name, Class<?> caller) {
        try {
            return lookup.findSpecial(owner, name, MODERN ? MODERN_TYPE : LEGACY, caller);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Missing render method " + owner.getName() + "." + name, error);
        }
    }

    /** Calls a handle from {@link #special} with the arguments the running version expects. */
    public static void invokeSpecial(MethodHandle handle, Object self, GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partial) {
        invoke(handle, self, graphics, mouseX, mouseY, partial);
    }

    public static boolean visible(AbstractWidget widget) {
        try { return VISIBLE.getBoolean(widget); } catch (IllegalAccessException error) { throw new IllegalStateException(error); }
    }

    public static void setVisible(AbstractWidget widget, boolean visible) {
        try { VISIBLE.setBoolean(widget, visible); } catch (IllegalAccessException error) { throw new IllegalStateException(error); }
    }

    /** Hovered or keyboard focused; 26.4 removed the combined vanilla helper. */
    public static boolean highlighted(AbstractWidget widget) {
        return widget.isHovered() || widget.isFocused();
    }

    private static void invoke(MethodHandle handle, Object self, GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partial) {
        try {
            if (MODERN) handle.invoke(self, graphics);
            else handle.invoke(self, graphics, mouseX, mouseY, partial);
        } catch (RuntimeException | Error error) {
            throw error;
        } catch (Throwable error) {
            throw new IllegalStateException(error);
        }
    }

    private static Object invokeGetter(MethodHandle handle, GuiGraphicsExtractor graphics, Object fallback) {
        if (handle == null) return fallback;
        try { return handle.invoke(graphics); } catch (Throwable error) { throw new IllegalStateException(error); }
    }

    private static MethodHandle getter(String name, Class<?> type) {
        try { return PUBLIC.findVirtual(GuiGraphicsExtractor.class, name, MethodType.methodType(type)); }
        catch (ReflectiveOperationException absent) { return null; }
    }

    private static MethodHandle virtual(Class<?> owner, String name) {
        try { return PUBLIC.findVirtual(owner, name, MODERN ? MODERN_TYPE : LEGACY); }
        catch (ReflectiveOperationException error) { throw new IllegalStateException("Missing render method " + owner.getName() + "." + name, error); }
    }

    private static Field visibleField() {
        Field field = field(AbstractWidget.class, "visible");
        if (field == null) throw new IllegalStateException("Missing AbstractWidget.visible");
        return field;
    }

    private static Field field(Class<?> owner, String name) {
        try { Field field = owner.getDeclaredField(name); field.setAccessible(true); return field; }
        catch (ReflectiveOperationException | RuntimeException absent) { return null; }
    }
}
