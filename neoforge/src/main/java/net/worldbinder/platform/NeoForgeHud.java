package net.worldbinder.platform;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.IEventBus;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.function.BiConsumer;

/**
 * Registers the HUD layer below the chat. NeoForge 26.4.0.6-beta renamed the whole API ({@code GuiLayer} to
 * {@code HudLayer}, {@code RegisterGuiLayersEvent} to {@code RegisterHudLayersEvent}) without keeping the old names,
 * so no single NeoForge version has both. Looking the types up by name lets one jar serve 26.3 through 26.4.1.
 */
final class NeoForgeHud {
    private static final String CLIENT = "net.neoforged.neoforge.client.";

    private NeoForgeHud() {
    }

    static void register(IEventBus modBus, BiConsumer<GuiGraphicsExtractor, DeltaTracker> renderer) {
        try {
            boolean renamed = exists(CLIENT + "gui.HudLayer");
            Class<?> layer = type(renamed ? "gui.HudLayer" : "gui.GuiLayer");
            Class<? extends Event> event = type(renamed ? "event.RegisterHudLayersEvent" : "event.RegisterGuiLayersEvent").asSubclass(Event.class);
            Object chat = type(renamed ? "gui.VanillaHudLayers" : "gui.VanillaGuiLayers").getField("CHAT").get(null);
            Method registerBelow = event.getMethod("registerBelow", Identifier.class, Identifier.class, layer);
            Object hud = layer(layer, renderer);
            listen(modBus, event, received -> {
                try {
                    registerBelow.invoke(received, chat, Identifier.fromNamespaceAndPath("worldbinder", "hud"), hud);
                } catch (InvocationTargetException failure) {
                    throw new IllegalStateException(failure.getCause());
                } catch (IllegalAccessException failure) {
                    throw new IllegalStateException(failure);
                }
            });
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static <T extends Event> void listen(IEventBus bus, Class<T> type, java.util.function.Consumer<Event> action) {
        bus.addListener(type, action::accept);
    }

    /** {@code render(graphics)} since 26.4, {@code render(graphics, delta)} in 26.3. */
    private static Object layer(Class<?> type, BiConsumer<GuiGraphicsExtractor, DeltaTracker> renderer) {
        return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) {
                return switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> "worldbinder:hud";
                };
            }
            if (method.isDefault()) return java.lang.reflect.InvocationHandler.invokeDefault(proxy, method, args);
            renderer.accept((GuiGraphicsExtractor) args[0],
                    args.length > 1 ? (DeltaTracker) args[1] : Minecraft.getInstance().getDeltaTracker());
            return null;
        });
    }

    private static Class<?> type(String name) throws ClassNotFoundException {
        return Class.forName(CLIENT + name, true, NeoForgeHud.class.getClassLoader());
    }

    private static boolean exists(String name) {
        try {
            Class.forName(name, false, NeoForgeHud.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException missing) {
            return false;
        }
    }
}
