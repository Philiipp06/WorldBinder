package net.worldbinder.ui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.worldbinder.WorldBinder;
import net.worldbinder.compat.ClientCompat;
import net.worldbinder.scene.RevisionReport;
import net.worldbinder.scene.SceneLibrary;
import net.worldbinder.storage.ProjectRevisions;
import net.worldbinder.storage.ProjectRevisions.*;
import net.worldbinder.ui.component.*;
import net.worldbinder.util.*;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** All saved revisions of one project: their size, a comparison of two of them and the limit for old ones. */
public final class WorldBinderRevisionsScreen extends WbScaledScreen {
    private static final int ROW = 22;
    private static final int[] LIMITS = { 0, 1, 2, 3, 5, 10, 20, 50 };
    private enum Deletion { OLD, SELECTED }
    private final Screen parent;
    private final SceneLibrary library;
    private final Path origin;
    private List<Revision> revisions;
    private Path selected, base;
    private int offset;
    private boolean busy, failed;
    private Deletion armed;
    private long armedAt;

    public WorldBinderRevisionsScreen(Screen parent, SceneLibrary library, Path origin) {
        super(Lang.text("worldbinder.revisions.title"));
        this.parent = parent; this.library = library; this.origin = origin; this.selected = origin;
        load();
    }

    private void load() {
        busy = true; failed = false;
        CompletableFuture.supplyAsync(() -> {
            library.refresh();
            Revision start = ProjectRevisions.read(library, origin);
            String project = start != null ? start.projectId() : revisions == null || revisions.isEmpty() ? null : revisions.getFirst().projectId();
            return project == null ? List.<Revision>of() : ProjectRevisions.of(library, project);
        }).whenComplete((result, failure) -> onClient(() -> {
            busy = false; failed = failure != null || result.isEmpty();
            if (failure != null) WorldBinder.LOGGER.warn("Could not list revisions", failure);
            revisions = failure == null ? result : List.of();
            if (find(selected) == null) selected = revisions.isEmpty() ? null : revisions.getFirst().path();
            if (find(base) == null || base.equals(selected)) base = neighbour();
            refreshWidgets();
        }));
    }

    private void onClient(Runnable action) { net.minecraft.client.Minecraft.getInstance().execute(action); }
    private void refreshWidgets() { if (minecraft != null && ClientCompat.screen(minecraft) == this) rebuild(); }

    private Revision find(Path path) {
        return path == null || revisions == null ? null : revisions.stream().filter(revision -> revision.path().equals(path)).findFirst().orElse(null);
    }

    /** The next older revision, or the next newer one for the oldest. */
    private Path neighbour() {
        Revision current = find(selected);
        if (current == null || revisions.size() < 2) return null;
        int index = revisions.indexOf(current);
        return revisions.get(index + 1 < revisions.size() ? index + 1 : index - 1).path();
    }

    private int panelWidth() { return Math.min(640, width - 20); }
    private int left() { return (width - panelWidth()) / 2 + 12; }
    private int contentWidth() { return panelWidth() - 24; }
    private int listTop() { return 54; }
    private int visibleRows() { return Math.max(1, (height - 100 - listTop()) / ROW); }
    private List<Revision> surplus() {
        if (revisions == null || revisions.isEmpty()) return List.of();
        return ProjectRevisions.surplus(revisions, revisions.getFirst().projectId(), WorldBinder.config().keepRevisions, ProjectRevisions.linkedProjects());
    }

    private boolean armed(Deletion action) { return action == armed && System.currentTimeMillis() - armedAt < 5_000L; }
    /** The first click only arms a deletion; the second one within five seconds runs it. */
    private boolean confirm(Deletion action) {
        if (armed(action)) { armed = null; return true; }
        armed = action; armedAt = System.currentTimeMillis();
        rebuild();
        return false;
    }

    @Override protected void initContent() {
        int x = left(), w = contentWidth(), baseW = 74;
        if (revisions != null) {
            offset = Math.max(0, Math.min(offset, revisions.size() - visibleRows()));
            for (int i = 0; i < visibleRows() && offset + i < revisions.size(); i++) {
                Revision revision = revisions.get(offset + i);
                int y = listTop() + i * ROW;
                boolean chosen = revision.path().equals(selected), compared = revision.path().equals(base);
                var row = WbButton.alignLeft(WbButton.create(x, y, w - baseW - 6, 19, label(revision), Lang.text("worldbinder.revisions.row_help", revision.path().getFileName(), state(revision)), b -> {
                    if (revision.path().equals(base)) base = selected;
                    selected = revision.path();
                    if (selected.equals(base)) base = neighbour();
                    armed = null; rebuild();
                }));
                WbButton.selected(row, chosen);
                addRenderableWidget(WbButton.badge(row, ProjectRevisions.formatBytes(revision.bytes())));
                var compare = WbButton.create(x + w - baseW, y, baseW, 19, Lang.text(compared ? "worldbinder.revisions.base_active" : "worldbinder.revisions.base"), Lang.text("worldbinder.revisions.base_help"), b -> { base = revision.path(); rebuild(); });
                compare.active = !chosen && !busy;
                addRenderableWidget(WbButton.selected(compare, compared));
            }
        }
        int y = height - 92, half = (w - 78) / 2;
        var previous = addRenderableWidget(WbButton.create(x, y, 32, 20, "‹", null, b -> { offset -= visibleRows(); rebuild(); }));
        previous.active = offset > 0;
        var next = addRenderableWidget(WbButton.create(x + 36, y, 32, 20, "›", null, b -> { offset += visibleRows(); rebuild(); }));
        next.active = revisions != null && offset + visibleRows() < revisions.size();
        int keep = WorldBinder.config().keepRevisions;
        addRenderableWidget(WbButton.create(x + 74, y, half, 20, keep == 0 ? Lang.text("worldbinder.revisions.keep_all") : Lang.text("worldbinder.revisions.keep", keep), Lang.text("worldbinder.revisions.keep_help"), b -> nextLimit()));
        var surplus = surplus();
        long bytes = surplus.stream().mapToLong(Revision::bytes).sum();
        var clean = WbButton.create(x + 78 + half, y, w - 78 - half, 20,
                armed(Deletion.OLD) ? Lang.text("worldbinder.gui.confirm_delete") : Lang.text("worldbinder.revisions.clean", surplus.size(), ProjectRevisions.formatBytes(bytes)), Lang.text("worldbinder.revisions.clean_help"), b -> clean(surplus));
        clean.active = !busy && !surplus.isEmpty();
        addRenderableWidget(armed(Deletion.OLD) ? WbButton.danger(clean) : clean);

        int bottom = height - 36, cell = (w - 18) / 4;
        var compare = WbButton.primary(WbButton.create(x, bottom, cell, 20, Lang.text("worldbinder.revisions.compare"), Lang.text("worldbinder.revisions.compare_help"), b -> compare()));
        compare.active = !busy && find(selected) != null && find(base) != null;
        addRenderableWidget(compare);
        var open = WbButton.create(x + cell + 6, bottom, cell, 20, Lang.text("worldbinder.gui.folder"), Lang.text("worldbinder.tooltip.open_saves_folder"), b -> PathOpener.open(selected));
        open.active = selected != null;
        addRenderableWidget(open);
        var delete = WbButton.danger(WbButton.create(x + (cell + 6) * 2, bottom, cell, 20, Lang.text(armed(Deletion.SELECTED) ? "worldbinder.revisions.delete_confirm" : "worldbinder.gui.delete"), Lang.text("worldbinder.revisions.delete_help"), b -> delete()));
        delete.active = !busy && find(selected) != null && !current(selected);
        addRenderableWidget(delete);
        addRenderableWidget(WbButton.create(x + (cell + 6) * 3, bottom, w - (cell + 6) * 3, 20, Lang.text("worldbinder.gui.back"), null, b -> onClose()));
    }

    /** The world that is being played right now cannot be deleted. */
    private boolean current(Path path) {
        var server = minecraft.getSingleplayerServer();
        return server != null && server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).toAbsolutePath().normalize().equals(path.toAbsolutePath().normalize());
    }

    private String label(Revision revision) {
        String target = revision.target().isBlank() ? "" : " · " + revision.target();
        return Lang.string("worldbinder.revisions.row", revision.number(), RevisionReport.time(revision.savedAt())) + target
                + (revision.kind() == Kind.WORLD && !revision.used() ? "" : " · " + state(revision));
    }

    private static String state(Revision revision) {
        return Lang.string(switch (revision.kind()) {
            case RECOVERY -> "worldbinder.revisions.state.recovery";
            case COPY -> "worldbinder.revisions.state.copy";
            case WORLD -> revision.used() ? "worldbinder.revisions.state.used" : "worldbinder.revisions.state.export";
        });
    }

    private void nextLimit() {
        int index = 0;
        while (index < LIMITS.length && LIMITS[index] <= WorldBinder.config().keepRevisions) index++;
        WorldBinder.config().keepRevisions = index < LIMITS.length ? LIMITS[index] : 0;
        WorldBinder.config().save();
        armed = null; rebuild();
    }

    private void clean(List<Revision> surplus) {
        if (!confirm(Deletion.OLD)) return;
        run(() -> {
            long freed = ProjectRevisions.delete(library, surplus);
            long count = surplus.stream().filter(revision -> !java.nio.file.Files.exists(revision.path())).count();
            onClient(() -> Chat.infoKey("worldbinder.revisions.cleaned", count, ProjectRevisions.formatBytes(freed)));
        });
    }

    private void delete() {
        Revision revision = find(selected);
        if (revision == null || !confirm(Deletion.SELECTED)) return;
        run(() -> {
            ProjectRevisions.deleteSelected(library, revision);
            onClient(() -> Chat.infoKey("worldbinder.chat.archive_deleted", revision.path().getFileName()));
        });
    }

    private interface Action { void run() throws java.io.IOException; }
    private void run(Action action) {
        busy = true; rebuild();
        CompletableFuture.runAsync(() -> {
            try { action.run(); } catch (java.io.IOException exception) { throw new java.util.concurrent.CompletionException(exception); }
        }).whenComplete((ignored, failure) -> onClient(() -> {
            if (failure != null) { Chat.errorKey("worldbinder.revisions.clean_failed"); WorldBinder.LOGGER.warn("Could not delete revisions", failure); }
            load();
        }));
    }

    private void compare() {
        Revision first = find(selected), second = find(base);
        if (first == null || second == null) return;
        boolean newest = revisions.indexOf(first) < revisions.indexOf(second);
        ClientCompat.setScreen(minecraft, new WorldBinderComparisonScreen(this, library, newest ? second : first, newest ? first : second));
    }

    @Override protected void renderContent(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partial) {
        int x = left(), w = contentWidth();
        WbChrome.drawPanel(graphics, x - 12, 8, panelWidth(), height - 16);
        GuiText.drawCenteredTextWithShadow(graphics, font, title, width / 2, 17, WbTheme.TEXT);
        if (armed != null && !armed(armed)) { armed = null; onClient(this::refreshWidgets); }
        if (revisions == null || revisions.isEmpty()) {
            WbText.drawWrapped(graphics, font, Lang.text(failed ? "worldbinder.revisions.failed" : "worldbinder.revisions.loading"), x, listTop(), w, failed ? WbTheme.WARN : WbTheme.TEXT_MUTED, 3);
            return;
        }
        long bytes = revisions.stream().mapToLong(Revision::bytes).sum();
        WbText.drawClipped(graphics, font, Lang.text("worldbinder.revisions.summary", revisions.getFirst().name(), revisions.size(), ProjectRevisions.formatBytes(bytes)), x, 35, w, WbTheme.TEXT_SOFT);
        Revision target = find(selected);
        String hint = armed(Deletion.SELECTED) && target != null ? Lang.string(target.used() ? "worldbinder.revisions.delete_used" : "worldbinder.revisions.delete_armed", target.path().getFileName())
                : armed(Deletion.OLD) ? Lang.string("worldbinder.revisions.clean_armed") : Lang.string("worldbinder.revisions.protected");
        WbText.drawWrapped(graphics, font, hint, x, height - 66, w, armed == null ? WbTheme.TEXT_DIM : WbTheme.ERROR, 2);
    }

    @Override public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (revisions == null || vertical == 0) return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
        offset -= (int) Math.signum(vertical);
        rebuild();
        return true;
    }

    @Override public void onClose() { ClientCompat.setScreen(minecraft, parent); }
}
