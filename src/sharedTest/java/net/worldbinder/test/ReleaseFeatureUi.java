package net.worldbinder.test;

import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.worldbinder.WorldBinder;
import net.worldbinder.client.WorldBinderClient;
import net.worldbinder.compat.ClientCompat;
import net.worldbinder.compat.UiCompat;
import net.worldbinder.config.WorldBinderConfig;
import net.worldbinder.placement.PlacementCheck;
import net.worldbinder.placement.ScenePlacementService;
import net.worldbinder.scene.RevisionComparison;
import net.worldbinder.scene.RevisionReport;
import net.worldbinder.status.OperationStatus;
import net.worldbinder.storage.ProjectRevisions;
import net.worldbinder.ui.*;
import net.worldbinder.ui.component.WbLayout;
import net.worldbinder.util.Lang;

/** The menus that are new in 1.9.0, used through their real buttons and photographed in every language. */
final class ReleaseFeatureUi {
    private final FeatureDriver driver;
    private final RecordedDataChecks data;
    int checks;

    ReleaseFeatureUi(FeatureDriver driver, RecordedDataChecks data) { this.driver = driver; this.data = data; }

    private void check(boolean condition, String message) { checks++; if (!condition) throw new AssertionError(message); }

    private static Button button(Minecraft client, String label) {
        Screen screen = ClientCompat.screen(client);
        if (screen != null) for (var child : screen.children())
            if (child instanceof Button button && UiCompat.visible(button) && button.getMessage().getString().equals(label)) return button;
        return null;
    }

    static boolean click(Minecraft client, String label) {
        Button button = button(client, label);
        if (button == null || !button.active) return false;
        button.onPress(ClientCompat.keyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_RETURN, 0, 0));
        return true;
    }

    private void press(String key, Object... arguments) {
        driver.run(client -> check(click(client, Lang.string(key, arguments)), "Button is available: " + Lang.string(key, arguments) + " on " + ClientCompat.screen(client)));
    }

    /** Every control is translated, inside the window and not covered by another one. */
    private void picture(String language, String name) {
        driver.ticks(4);
        driver.run(client -> {
            Screen screen = ClientCompat.screen(client);
            check(!screen.getTitle().getString().contains("worldbinder."), language + " " + name + ": translated title");
            List<AbstractWidget> widgets = screen.children().stream().filter(AbstractWidget.class::isInstance).map(AbstractWidget.class::cast).filter(UiCompat::visible).toList();
            check(!widgets.isEmpty(), language + " " + name + ": controls exist");
            var area = WbLayout.uiScale(screen.width, screen.height); // These menus place their controls in virtual coordinates.
            for (var widget : widgets) {
                check(widget.getX() >= 0 && widget.getY() >= 0 && widget.getRight() <= area.virtualWidth() && widget.getBottom() <= area.virtualHeight(), language + " " + name + ": control fits the window: " + widget.getMessage().getString());
                check(!widget.getMessage().getString().contains("worldbinder."), language + " " + name + ": translated control " + widget.getMessage().getString());
                if (widget instanceof Button) check(client.font.width(widget.getMessage()) + 8 <= widget.getWidth(), language + " " + name + ": label is not cut off: " + widget.getMessage().getString());
            }
            for (int i = 0; i < widgets.size(); i++) for (int j = i + 1; j < widgets.size(); j++) {
                var a = widgets.get(i); var b = widgets.get(j);
                check(a.getX() >= b.getRight() || a.getRight() <= b.getX() || a.getY() >= b.getBottom() || a.getBottom() <= b.getY(),
                        language + " " + name + ": controls do not overlap: " + a.getMessage().getString() + " / " + b.getMessage().getString());
            }
        });
        driver.shot("feature-" + language.substring(0, 2) + "-" + name);
    }

    void language(String language) {
        var reload = new AtomicReference<CompletableFuture<?>>();
        driver.run(client -> { client.options.languageCode = language; client.getLanguageManager().setSelected(language); reload.set(client.reloadResourcePacks()); });
        driver.until("resource reload for " + language, 1200, client -> reload.get().isDone());
        reload.get().join();
        driver.run(client -> check(Lang.language().equals(language), "The menus use " + language));
        driver.ticks(10);
    }

    /** Runs after both revisions exist, in the world they were recorded from. */
    void run() {
        comparison();
        for (String language : Lang.LANGUAGES) {
            language(language);
            screens(language);
        }
        language("en_us");
        placement();
        cleanup();
        driver.run(client -> { ClientCompat.setScreen(client, null); RecordedDataChecks.settings(); WorldBinder.saveConfig(); });
    }

    private void comparison() {
        var library = WorldBinderClient.scenes();
        try {
            var result = RevisionComparison.compare(library.read(data.first), library.read(data.second), null);
            var world = result.dimensions.getFirst();
            var counts = world.counts;
            String text = "built " + counts.built + ", removed " + counts.removed + ", replaced " + counts.replaced + ", adjusted " + counts.adjusted + ", contents " + counts.contents;
            check(result.dimensions.size() == 1 && world.changedChunks == 1 && !result.differentVersions, "Exactly the changed chunk is reported: " + world.changedChunks);
            check(counts.built == 9 && counts.removed == 1 && counts.replaced == 1 && counts.adjusted == 1 && counts.contents == 1, "The comparison finds exactly the changes made in the game: " + text);
            check(world.blocks.stream().anyMatch(block -> block.id().equals("minecraft:emerald_block") && block.built() == 9 && block.removed() == 0), "Block types are counted: " + world.blocks);
            check(world.entitiesAdded() == 1 && world.entitiesRemoved() == 0, "Only the new armor stand counts as an added entity: +" + world.entitiesAdded() + " -" + world.entitiesRemoved());
            var same = RevisionComparison.compare(library.read(data.second), library.read(data.second), null);
            check(same.unchanged(), "A revision does not differ from itself");
        } catch (java.io.IOException error) { throw new AssertionError(error); }
    }

    private void openRevisions() {
        driver.run(client -> ClientCompat.setScreen(client, new WorldBinderRevisionsScreen(null, WorldBinderClient.scenes(), data.second)));
        driver.until("list of revisions", 400, client -> { Button compare = button(client, Lang.string("worldbinder.revisions.compare")); return compare != null && compare.active; });
    }

    private void screens(String language) {
        driver.run(client -> { WorldBinder.config().keepRevisions = 0; ClientCompat.setScreen(client, new WorldBinderScreen(WorldBinderClient.selections(), WorldBinderClient.capture(), WorldBinderClient.placement(), WorldBinderClient.scenes())); });
        driver.run(client -> {
            for (var child : ClientCompat.screen(client).children()) if (child instanceof Button button && List.of(Lang.string("worldbinder.section.archives"), Lang.string("worldbinder.section.archives.short")).contains(button.getMessage().getString()) && click(client, button.getMessage().getString())) return;
            throw new AssertionError("Missing archive page");
        });
        driver.until("Revisions button on the archive page", 100, client -> click(client, Lang.string("worldbinder.gui.revisions")));
        driver.run(client -> check(ClientCompat.screen(client) instanceof WorldBinderRevisionsScreen, "The archive page opens the revisions"));

        openRevisions();
        picture(language, "revisions");
        driver.run(client -> check(button(client, Lang.string("worldbinder.revisions.keep_all")) != null, "All revisions are kept by default"));
        press("worldbinder.revisions.keep_all");
        driver.run(client -> check(WorldBinder.config().keepRevisions == 1 && Files.isDirectory(data.first), "Choosing a limit does not delete anything yet"));
        press("worldbinder.gui.delete");
        picture(language, "revisions-delete-armed");
        driver.run(client -> check(Files.isDirectory(data.second), "The first click never deletes a revision"));

        openRevisions();
        press("worldbinder.revisions.compare");
        driver.until("comparison", 600, client -> button(client, Lang.string("worldbinder.compare.tab.overview")) != null);
        for (String tab : List.of("overview", "blocks", "places", "entities")) {
            press("worldbinder.compare.tab." + tab);
            picture(language, "comparison-" + tab);
        }
        driver.run(client -> {
            check(button(client, Lang.string("worldbinder.compare.save")).active, "The report can be saved");
            try {
                String report = RevisionReport.text(RevisionComparison.compare(WorldBinderClient.scenes().read(data.first), WorldBinderClient.scenes().read(data.second), null), data.name, "1", "2");
                check(!report.contains("worldbinder.") && report.contains(Blocks.EMERALD_BLOCK.getName().getString()), "The report is complete in " + language + ": " + report);
            } catch (java.io.IOException error) { throw new AssertionError(error); }
        });

        driver.run(client -> ClientCompat.setScreen(client, WorldBinderConfigScreen.safety(null)));
        intervalField(language);
        photo(language, "settings-safety", "worldbinder.config.auto_rescan");
        driver.run(client -> ClientCompat.setScreen(client, WorldBinderConfigScreen.safetyExport(null)));
        photo(language, "settings-safety-export", "worldbinder.config.scoreboard", "worldbinder.config.world_border");

        openPlacement();
        operator(false);
        picture(language, "placement-permission");
        operator(true);
        driver.until("operator rights", 100, client -> ScenePlacementService.permitted());
        picture(language, "placement");
        press("worldbinder.placement.mode.keep");
        picture(language, "placement-replace");
        press("worldbinder.gui.cancel");
        driver.run(client -> check(!WorldBinderClient.placement().active(), "Cancelling sends no command"));
    }

    /** Settings pages scroll, so controls may lie outside the visible part. */
    private void photo(String language, String name, String... options) {
        driver.ticks(4);
        driver.run(client -> {
            for (String option : options) check(ClientCompat.screen(client).children().stream().anyMatch(child -> child instanceof Button button && button.getMessage().getString().startsWith(Lang.string(option))), language + ": option exists: " + Lang.string(option));
        });
        driver.shot("feature-" + language.substring(0, 2) + "-" + name);
        for (String option : options) {
            driver.until("option scrolled into view: " + option, 40, client -> {
                Screen screen = ClientCompat.screen(client);
                if (inView(client, option)) return true;
                screen.mouseScrolled(screen.width * 0.6, screen.height * 0.7, 0, -1);
                return false;
            });
            driver.shot("feature-" + language.substring(0, 2) + "-" + name + "-" + option.substring(option.lastIndexOf('.') + 1));
        }
    }

    private static boolean inView(Minecraft client, String option) {
        return ClientCompat.screen(client).children().stream().anyMatch(child -> child instanceof Button button && UiCompat.visible(button) && button.getMessage().getString().startsWith(Lang.string(option)));
    }

    /** The recovery interval is typed next to its label, which starts at the same edge as the switches below. */
    private void intervalField(String language) {
        driver.run(client -> {
            var children = ClientCompat.screen(client).children();
            int left = children.stream().filter(child -> child instanceof Button button && button.getMessage().getString().startsWith(Lang.string("worldbinder.config.auto_rescan"))).mapToInt(child -> ((Button) child).getX()).findFirst().orElseThrow();
            var fields = children.stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).toList();
            check(fields.size() == 1 && fields.getFirst().getX() >= left + client.font.width(Lang.string("worldbinder.config.recovery_interval")), language + ": the recovery interval field does not cover its label");
        });
    }

    /** Worlds with cheats keep their rights; in others the player starts without them and sees the warning. */
    private void operator(boolean allowed) {
        data.server(server -> {
            for (var player : server.getPlayerList().getPlayers())
                if (allowed) server.getPlayerList().op(player.nameAndId()); else server.getPlayerList().deop(player.nameAndId());
            return true;
        });
        driver.ticks(5);
    }

    private void openPlacement() {
        driver.run(client -> { ClientCompat.setScreen(client, null); WorldBinderClient.placement().placeAtPlayer(data.second); });
        driver.until("placement confirmation", 400, client -> ClientCompat.screen(client) instanceof WorldBinderPlacementScreen);
    }

    /** Emerald blocks of the second revision relative to the player, who stands 60 blocks above the recorded area. */
    private void placement() {
        BlockPos[] target = {null, null};
        data.commands("setblock 328 160 328 glass", "tp @a 328.5 161 328.5 0 0");
        driver.until("player above the recorded area", 200, client -> client.player.blockPosition().equals(new BlockPos(328, 161, 328)));
        driver.run(client -> {
            try {
                var scene = WorldBinderClient.scenes().read(data.second);
                var emeralds = scene.blocks.stream().filter(block -> block.state.equals("minecraft:emerald_block")).toList();
                for (int i = 0; i < 2; i++) target[i] = client.player.blockPosition().offset(emeralds.get(i).x, emeralds.get(i).y, emeralds.get(i).z);
            } catch (java.io.IOException error) { throw new AssertionError(error); }
        });
        data.commands("setblock " + target[0].getX() + " " + target[0].getY() + " " + target[0].getZ() + " bedrock");

        driver.run(client -> { WorldBinder.config().performancePreset = WorldBinderConfig.PerformancePreset.CUSTOM; WorldBinder.config().commandsPerTick = 2; });
        openPlacement();
        press("worldbinder.placement.start");
        driver.until("running placement", 100, client -> WorldBinderClient.placement().active() && WorldBinderClient.placement().queuedCommands() > 0);
        driver.ticks(4);
        driver.run(client -> {
            check(WorldBinderClient.placement().active(), "The configured speed limits the commands per tick");
            WorldBinderClient.placement().cancel();
            check(!WorldBinderClient.placement().active() && client.level.getBlockState(target[1]).isAir(), "A stopped placement sends nothing more");
            WorldBinder.config().performancePreset = WorldBinderConfig.PerformancePreset.BALANCED;
        });

        data.commands("tp @a 328.5 700 328.5 0 0");
        driver.until("player above the build height", 100, client -> client.player.getY() > 600);
        rejected("above the build height");
        operator(false);
        boolean[] permitted = {false};
        driver.run(client -> permitted[0] = ScenePlacementService.permitted());
        data.commands("tp @a 328.5 161 328.5 0 0");
        driver.until("player back above the recorded area", 200, client -> client.player.blockPosition().equals(new BlockPos(328, 161, 328)));
        if (!permitted[0]) rejected("without operator rights"); // The owner of a world with cheats cannot lose them.
        operator(true);
        driver.until("operator rights", 100, client -> ScenePlacementService.permitted());

        openPlacement();
        press("worldbinder.placement.start");
        var filled = placed("placement into air");
        driver.run(client -> check(client.level.getBlockState(target[1]).is(Blocks.EMERALD_BLOCK) && filled.outcome() == PlacementCheck.Outcome.PARTIAL && filled.missing() == 0 && filled.kept() >= 1 && filled.unseen() == 0,
                "Occupied positions are named and everything else is placed: " + filled));
        driver.run(client -> check(client.level.getBlockState(target[0]).is(Blocks.BEDROCK), "Filling air keeps existing blocks"));

        openPlacement();
        press("worldbinder.placement.mode.keep");
        press("worldbinder.placement.start");
        var replaced = placed("replacing placement");
        driver.run(client -> {
            check(client.level.getBlockState(target[0]).is(Blocks.EMERALD_BLOCK) && replaced.outcome() == PlacementCheck.Outcome.COMPLETE && replaced.placed() > 2000, "The complete project is confirmed in the world: " + replaced);
            check(OperationStatus.detail().equals(Lang.string("worldbinder.status.placement_complete")) && OperationStatus.result() == OperationStatus.Result.SUCCESS && OperationStatus.progress() == 1, "Only a confirmed placement is called complete: " + OperationStatus.detail());
        });
        driver.shot("feature-placed-project");
    }

    private void rejected(String reason) {
        openPlacement();
        press("worldbinder.placement.start");
        var result = placed("rejected placement " + reason);
        driver.run(client -> {
            check(result.outcome() == PlacementCheck.Outcome.REJECTED && result.placed() == result.before() && result.missing() > 2000, "Commands rejected " + reason + " are never reported as placed: " + result);
            check(OperationStatus.detail().equals(Lang.string("worldbinder.placement.result.rejected")) && OperationStatus.result() == OperationStatus.Result.FAILED && OperationStatus.progress() == 0, "The status names the rejection: " + OperationStatus.detail());
        });
        driver.shot("feature-placement-rejected");
    }

    /** Waits until the placement was compared with the world. */
    private PlacementCheck.Result placed(String what) {
        PlacementCheck.Result[] result = {null};
        driver.until(what, 900, client -> {
            var placement = WorldBinderClient.placement();
            result[0] = placement.active() || placement.checking() ? null : placement.result();
            return result[0] != null;
        });
        return result[0];
    }

    private void cleanup() {
        driver.run(client -> WorldBinder.config().keepRevisions = 1);
        openRevisions();
        String[] label = {null};
        driver.run(client -> {
            var old = ProjectRevisions.read(WorldBinderClient.scenes(), data.first);
            check(old != null && !old.used(), "An exported world that was never opened may be cleaned up");
            label[0] = Lang.string("worldbinder.revisions.clean", 1, ProjectRevisions.formatBytes(old.bytes()));
            check(click(client, label[0]), "One revision exceeds the limit: " + label[0]);
            check(Files.isDirectory(data.first), "The first click only asks for confirmation");
        });
        press("worldbinder.gui.confirm_delete");
        driver.until("deleted old revision", 400, client -> !Files.exists(data.first));
        driver.run(client -> check(Files.isDirectory(data.second), "The newest revision stays"));
        driver.ticks(10);
    }

    /** Runs while the second revision is open in Minecraft. */
    void openedWorldIsProtected() {
        driver.run(client -> {
            var library = WorldBinderClient.scenes();
            library.refresh();
            var opened = ProjectRevisions.read(library, data.second);
            check(opened != null && opened.used(), "A world opened in Minecraft is recognized");
            check(ProjectRevisions.surplus(List.of(opened, opened), opened.projectId(), 1, List.of()).isEmpty(), "An opened world never counts as an old revision");
            try { check(ProjectRevisions.delete(library, List.of(opened)) == 0 && Files.isDirectory(data.second), "An opened world is never cleaned up"); }
            catch (java.io.IOException error) { throw new AssertionError(error); }
            ClientCompat.setScreen(client, new WorldBinderRevisionsScreen(null, library, data.second));
        });
        driver.until("revision of the opened world", 400, client -> ClientCompat.screen(client).children().stream()
                .anyMatch(child -> child instanceof Button button && button.getMessage().getString().contains(Lang.string("worldbinder.revisions.state.used"))));
        driver.run(client -> check(!button(client, Lang.string("worldbinder.gui.delete")).active, "The world being played cannot be deleted"));
        driver.shot("feature-revision-opened");
        driver.run(client -> ClientCompat.setScreen(client, null));
    }
}
