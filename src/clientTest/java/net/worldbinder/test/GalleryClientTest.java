package net.worldbinder.test;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.worldbinder.WorldBinder;
import net.worldbinder.client.WorldBinderClient;
import net.worldbinder.compat.ClientCompat;
import net.worldbinder.selection.CaptureBounds;
import net.worldbinder.ui.*;
import java.nio.file.*;
import java.util.*;

/**
 * Remote control for product screenshots: runs the numbered {@code *.txt} files dropped into the control folder
 * inside one real client session and writes a {@code .out} file for each. Development only, asserts nothing.
 */
final class GalleryClientTest {
    private final ClientGameTestContext context;
    private final TestSingleplayerContext world;
    private final StringBuilder out = new StringBuilder();
    private boolean quit;

    private GalleryClientTest(ClientGameTestContext context, TestSingleplayerContext world) { this.context = context; this.world = world; }

    static void run(ClientGameTestContext context) throws Exception {
        Path control = Path.of(System.getProperty("worldbinder.galleryControl"));
        Files.createDirectories(control);
        try (var world = context.worldBuilder().setUseConsistentSettings(false).adjustSettings(state -> {
            state.setName(System.getProperty("worldbinder.galleryWorld", "Gallery"));
            state.setSeed(System.getProperty("worldbinder.gallerySeed", "1"));
            state.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
            state.setAllowCommands(true);
        }).create()) {
            var gallery = new GalleryClientTest(context, world);
            context.waitFor(c -> c.player != null && c.level != null);
            context.runOnClient(BetaUiChecks::prepareImages);
            Files.writeString(control.resolve("ready"), "ready");
            while (!gallery.quit) {
                Path next = null;
                try (var files = Files.list(control)) {
                    next = files.filter(p -> p.toString().endsWith(".txt") && !Files.exists(output(p))).sorted().findFirst().orElse(null);
                }
                if (next == null) { context.waitTicks(4); continue; }
                gallery.out.setLength(0);
                for (String line : Files.readAllLines(next)) {
                    if (line.isBlank() || line.startsWith("#")) continue;
                    try { gallery.execute(line.strip()); }
                    catch (Throwable error) { gallery.out.append("FAILED ").append(line).append(" -> ").append(error).append('\n'); break; }
                }
                Path temporary = control.resolve("out.tmp");
                Files.writeString(temporary, gallery.out + "done\n");
                Files.move(temporary, output(next), StandardCopyOption.ATOMIC_MOVE);
            }
        }
    }
    private static Path output(Path script) { return script.resolveSibling(script.getFileName().toString().replace(".txt", ".out")); }

    private void execute(String line) throws Exception {
        String[] parts = line.split(" ", 2);
        String rest = parts.length > 1 ? parts[1] : "";
        String[] args = rest.split(" ");
        switch (parts[0]) {
            case "server" -> world.getServer().runCommand(rest);
            case "serverout" -> world.getServer().runOnServer(server -> {
                var source = server.createCommandSourceStack().withSource(new net.minecraft.commands.CommandSource() {
                    public void sendSystemMessage(net.minecraft.network.chat.Component message) { out.append(message.getString()).append('\n'); }
                    public boolean acceptsSuccess() { return true; }
                    public boolean acceptsFailure() { return true; }
                    public boolean shouldInformAdmins() { return false; }
                });
                server.getCommands().performPrefixedCommand(source, rest);
            });
            case "wait" -> context.waitTicks(Integer.parseInt(rest));
            case "terrain" -> waitForChunksRender(world);
            case "shot" -> { context.runOnClient(c -> ClientCompat.chat(c).clearMessages(true)); out.append(context.takeScreenshot(rest)).append('\n'); }
            case "option" -> context.runOnClient(c -> {
                switch (args[0]) {
                    case "render" -> { c.options.renderDistance().set(Integer.parseInt(args[1])); c.options.broadcastOptions(); }
                    case "fov" -> c.options.fov().set(Integer.parseInt(args[1]));
                    case "clouds" -> c.options.cloudStatus().set(net.minecraft.client.CloudStatus.valueOf(args[1]));
                    case "scale" -> { c.options.guiScale().set(Integer.parseInt(args[1])); BetaUiChecks.prepareImages(c); c.options.guiScale().set(Integer.parseInt(args[1])); }
                    default -> throw new IllegalArgumentException(rest);
                }
            });
            case "set" -> context.runOnClient(c -> set(WorldBinder.config(), args[0], args[1]));
            case "scene" -> context.runOnClient(c -> set(WorldBinderClient.capture().exportPreview(), args[0], args[1]));
            case "capture" -> context.runOnClient(c -> WorldBinderClient.capture().startRoamingCapture(rest));
            case "status" -> context.runOnClient(c -> {
                var capture = WorldBinderClient.capture();
                out.append("capturing=").append(capture.isCapturing()).append(" saved=").append(capture.downloadedChunksView().size()).append(" queued=").append(capture.queuedChunkCount())
                        .append(" entities=").append(capture.capturedEntities()).append(" at=").append(c.player.blockPosition()).append(" fps=").append(c.getFps()).append('\n');
            });
            case "select" -> context.runOnClient(c -> {
                int[] v = Arrays.stream(args).mapToInt(Integer::parseInt).toArray();
                WorldBinderClient.selections().setSelection(new CaptureBounds(v[0], v[1], v[2], v[3], v[4], v[5]).selection());
            });
            case "use" -> context.runOnClient(c -> {
                var pos = new BlockPos(Integer.parseInt(args[0]), Integer.parseInt(args[1]), Integer.parseInt(args[2]));
                c.gameMode.useItemOn(c.player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
            });
            case "closecontainer" -> context.runOnClient(c -> c.player.closeContainer());
            case "screen" -> context.runOnClient(c -> { if (rest.equals("control")) WorldBinderClient.openControlCenter(); else ClientCompat.setScreen(c, screen(rest)); });
            case "click" -> context.runOnClient(c -> {
                AbstractWidget widget = ClientCompat.screen(c).children().stream().filter(AbstractWidget.class::isInstance).map(AbstractWidget.class::cast)
                        .filter(w -> w.isActive() && w.getMessage().getString().contains(rest)).findFirst().orElseThrow(() -> new IllegalStateException("No widget"));
                press(c, widget.getX() + widget.getWidth() / 2.0, widget.getY() + widget.getHeight() / 2.0, ClientCompat.mouseLeft());
            });
            case "press" -> context.runOnClient(c -> press(c, Double.parseDouble(args[0]), Double.parseDouble(args[1]), args.length > 2 ? ClientCompat.mouseRight() : ClientCompat.mouseLeft()));
            case "scroll" -> context.runOnClient(c -> ClientCompat.screen(c).mouseScrolled(Double.parseDouble(args[0]), Double.parseDouble(args[1]), 0, Double.parseDouble(args[2])));
            case "mouse" -> context.getInput().setCursorPos(Double.parseDouble(args[0]), Double.parseDouble(args[1]));
            case "key" -> context.getInput().pressKey(ClientCompat.key(rest));
            case "type" -> context.getInput().typeChars(rest);
            case "widgets" -> context.runOnClient(c -> {
                Screen screen = ClientCompat.screen(c);
                out.append(screen == null ? "no screen" : screen.getClass().getSimpleName() + " " + screen.width + "x" + screen.height).append('\n');
                if (screen != null) for (var child : screen.children()) if (child instanceof AbstractWidget w)
                    out.append(w.getX()).append(',').append(w.getY()).append(' ').append(w.getWidth()).append('x').append(w.getHeight()).append(w.active ? " " : " (off) ").append(w.getMessage().getString()).append('\n');
            });
            case "quit" -> quit = true;
            default -> throw new IllegalArgumentException("Unknown instruction " + parts[0]);
        }
    }

    private static Screen screen(String name) {
        return switch (name) {
            case "none" -> null;
            case "map" -> new WorldBinderMapScreen(null);
            case "capture-settings" -> new WorldBinderCaptureSettingsScreen(null);
            case "region" -> new WorldBinderRegionScreen(null);
            case "tools" -> new WorldBinderRecordingToolsScreen(null);
            case "projects" -> new WorldBinderNetworkProjectsScreen(null);
            case "profiler" -> new WorldBinderProfilerScreen(null);
            case "general" -> WorldBinderConfigScreen.general(null);
            case "hud" -> WorldBinderConfigScreen.hud(null);
            case "display" -> WorldBinderConfigScreen.display(null);
            case "performance" -> WorldBinderConfigScreen.performance(null);
            case "movement" -> WorldBinderConfigScreen.movement(null);
            case "safety" -> WorldBinderConfigScreen.safety(null);
            case "safety-export" -> WorldBinderConfigScreen.safetyExport(null);
            case "widgets" -> new WorldBinderWidgetEditorScreen(null, WorldBinder.config());
            case "export" -> new WorldBinderExportScreen(null, WorldBinderClient.capture().exportPreview(), WorldBinderClient.capture().projectChangesText(), () -> {});
            default -> throw new IllegalArgumentException("Unknown screen " + name);
        };
    }

    private static void press(net.minecraft.client.Minecraft client, double x, double y, int button) {
        Screen screen = ClientCompat.screen(client);
        var event = new net.minecraft.client.input.MouseButtonEvent(x, y, new net.minecraft.client.input.MouseButtonInfo(button, 0));
        screen.mouseClicked(event, false);
        if (ClientCompat.screen(client) == screen) screen.mouseReleased(event);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void set(Object target, String name, String value) throws ReflectiveOperationException {
        var field = target.getClass().getField(name);
        Class<?> type = field.getType();
        Object parsed = type == boolean.class ? Boolean.parseBoolean(value) : type == int.class ? Integer.decode(value) : type == double.class ? Double.parseDouble(value)
                : type.isEnum() ? Enum.valueOf((Class) type, value) : value;
        field.set(target, parsed);
    }

    /** Fabric API renamed the accessor after 26.1; this class is compiled for every tested version. */
    private static void waitForChunksRender(TestSingleplayerContext world) throws ReflectiveOperationException {
        java.lang.reflect.Method accessor;
        try { accessor = TestSingleplayerContext.class.getMethod("getConnection"); }
        catch (NoSuchMethodException older) { accessor = TestSingleplayerContext.class.getMethod("getClientLevel"); }
        accessor.getReturnType().getMethod("waitForChunksRender").invoke(accessor.invoke(world));
    }
}
