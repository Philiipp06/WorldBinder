package net.worldbinder.ui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.worldbinder.WorldBinder;
import net.worldbinder.compat.ClientCompat;
import net.worldbinder.io.WorldBinderPaths;
import net.worldbinder.scene.*;
import net.worldbinder.storage.ProjectRevisions.Revision;
import net.worldbinder.ui.component.*;
import net.worldbinder.util.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** What was built and torn down between two revisions, with a small map of the changed chunks. */
public final class WorldBinderComparisonScreen extends WbScaledScreen {
    private static final int LINE = 12, MAP_CELLS = 64;
    private static final String[] TABS = { "overview", "blocks", "places", "entities" };
    private final Screen parent;
    private final Revision older, newer;
    private RevisionComparison comparison;
    private Throwable failure;
    private volatile double progress;
    private int tab, dimension, offset;
    private List<RevisionReport.Line> lines = List.of();
    private int[] mapColors;
    private int mapWidth, mapHeight, mapDimension = -1;

    public WorldBinderComparisonScreen(Screen parent, SceneLibrary library, Revision older, Revision newer) {
        super(Lang.text("worldbinder.compare.title"));
        this.parent = parent; this.older = older; this.newer = newer;
        CompletableFuture.supplyAsync(() -> {
            try {
                WorldScene before = library.read(older.path());
                progress = 0.3D;
                WorldScene now = library.read(newer.path());
                progress = 0.6D;
                return RevisionComparison.compare(before, now, value -> progress = 0.6D + 0.4D * value);
            } catch (java.io.IOException exception) { throw new java.util.concurrent.CompletionException(exception); }
        }).whenComplete((result, error) -> net.minecraft.client.Minecraft.getInstance().execute(() -> {
            comparison = result; failure = error;
            if (error != null) WorldBinder.LOGGER.warn("Could not compare revisions", error);
            if (minecraft != null && ClientCompat.screen(minecraft) == this) rebuild();
        }));
    }

    private int panelWidth() { return Math.min(700, width - 20); }
    private int left() { return (width - panelWidth()) / 2 + 12; }
    private int contentWidth() { return panelWidth() - 24; }
    private boolean showsMap() { return tab == 0 && current() != null && !current().chunks.isEmpty(); }
    private int mapSize() { return Math.min(Math.min(220, contentWidth() / 3), height - 164); }
    private int textWidth() { return showsMap() ? contentWidth() - mapSize() - 14 : contentWidth(); }
    private int listTop() { return 80; }
    private int visibleLines() { return Math.max(1, (height - 46 - listTop()) / LINE); }
    private RevisionComparison.Dimension current() { return comparison == null || comparison.dimensions.isEmpty() ? null : comparison.dimensions.get(dimension); }

    @Override protected void initContent() {
        int x = left(), w = contentWidth(), bottom = height - 36;
        var data = current();
        if (data != null) {
            int dimensionW = comparison.dimensions.size() > 1 ? 150 : 0, tabW = (w - dimensionW - 18) / 4;
            for (int i = 0; i < TABS.length; i++) {
                int index = i;
                addRenderableWidget(WbButton.tab(WbButton.create(x + i * (tabW + 6), 50, tabW, 20, Lang.text("worldbinder.compare.tab." + TABS[i]), null, b -> { tab = index; offset = 0; rebuild(); }), WbTheme.ACCENT, tab == i));
            }
            if (dimensionW > 0) addRenderableWidget(WbButton.create(x + w - dimensionW + 6, 50, dimensionW - 6, 20, data.id, Lang.text("worldbinder.compare.next_dimension"), b -> { dimension = (dimension + 1) % comparison.dimensions.size(); offset = 0; rebuild(); }));
            lines = wrap(switch (tab) {
                case 1 -> RevisionReport.blocks(data);
                case 2 -> RevisionReport.places(data);
                case 3 -> RevisionReport.entities(data);
                default -> RevisionReport.overview(comparison, data);
            });
            offset = Math.max(0, Math.min(offset, lines.size() - visibleLines()));
            var previous = addRenderableWidget(WbButton.create(x, bottom, 32, 20, "‹", null, b -> { offset -= visibleLines(); rebuild(); }));
            previous.active = offset > 0;
            var next = addRenderableWidget(WbButton.create(x + 36, bottom, 32, 20, "›", null, b -> { offset += visibleLines(); rebuild(); }));
            next.active = offset + visibleLines() < lines.size();
            addRenderableWidget(WbButton.create(x + w - 266, bottom, 140, 20, Lang.text("worldbinder.compare.save"), Lang.text("worldbinder.compare.save_help"), b -> saveReport()));
        }
        addRenderableWidget(WbButton.create(x + w - 120, bottom, 120, 20, Lang.text("worldbinder.gui.back"), null, b -> onClose()));
    }

    /** Long overview sentences wrap; list rows stay on one line. */
    private List<RevisionReport.Line> wrap(List<RevisionReport.Line> source) {
        if (tab != 0) return source;
        var result = new ArrayList<RevisionReport.Line>();
        for (var line : source) {
            var words = new StringBuilder();
            for (String word : line.text().split(" ")) {
                if (!words.isEmpty() && font.width(words + " " + word) > textWidth()) { result.add(new RevisionReport.Line(words.toString(), line.tone())); words.setLength(0); }
                if (!words.isEmpty()) words.append(' ');
                words.append(word);
            }
            result.add(new RevisionReport.Line(words.toString(), line.tone()));
        }
        return result;
    }

    private static String describe(Revision revision) { return Lang.string("worldbinder.revisions.row", revision.number(), RevisionReport.time(revision.savedAt())); }

    private void saveReport() {
        try {
            Path folder = WorldBinderPaths.BASE.resolve("comparisons");
            Files.createDirectories(folder);
            String name = FileNames.archiveFolderName(newer.name(), true);
            Path file = folder.resolve(name + ".txt");
            for (int i = 2; Files.exists(file); i++) file = folder.resolve(name + "_" + i + ".txt");
            Files.writeString(file, RevisionReport.text(comparison, newer.name(), describe(older), describe(newer)), StandardCharsets.UTF_8);
            Chat.infoKey("worldbinder.compare.saved", file.getFileName());
            PathOpener.open(folder);
        } catch (java.io.IOException exception) {
            WorldBinder.LOGGER.warn("Could not save comparison", exception);
            Chat.errorKey("worldbinder.compare.save_failed");
        }
    }

    @Override protected void renderContent(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partial) {
        int x = left(), w = contentWidth();
        WbChrome.drawPanel(graphics, x - 12, 8, panelWidth(), height - 16);
        GuiText.drawCenteredTextWithShadow(graphics, font, title, width / 2, 17, WbTheme.TEXT);
        WbText.drawClipped(graphics, font, Lang.text("worldbinder.compare.range", describe(older), describe(newer)), x, 33, w, WbTheme.TEXT_SOFT);
        if (failure != null) { WbText.drawWrapped(graphics, font, Lang.text("worldbinder.compare.failed"), x, listTop(), w, WbTheme.ERROR, 3); return; }
        if (comparison == null) { WbProgressBar.draw(graphics, font, x, listTop(), w, progress, Lang.string("worldbinder.compare.running")); return; }
        for (int i = 0; i < visibleLines() && offset + i < lines.size(); i++) {
            var line = lines.get(offset + i);
            WbText.drawClipped(graphics, font, line.text(), x, listTop() + i * LINE, textWidth(), switch (line.tone()) {
                case ADDED -> WbTheme.OK; case REMOVED -> WbTheme.ERROR; case NOTE -> WbTheme.WARN; case MUTED -> WbTheme.TEXT_MUTED; default -> WbTheme.TEXT_SOFT;
            });
        }
        if (showsMap()) drawMap(graphics, x + w - mapSize(), listTop(), mapSize());
    }

    private void drawMap(GuiGraphicsExtractor graphics, int x, int y, int size) {
        if (mapDimension != dimension) buildMap();
        graphics.fill(x, y, x + size, y + size, WbTheme.FIELD);
        float cell = size / (float) Math.max(mapWidth, mapHeight);
        float startX = x + (size - cell * mapWidth) / 2, startY = y + (size - cell * mapHeight) / 2;
        for (int row = 0; row < mapHeight; row++) for (int column = 0; column < mapWidth; ) {
            int color = mapColors[row * mapWidth + column], end = column + 1;
            while (end < mapWidth && mapColors[row * mapWidth + end] == color) end++;
            if (color != 0) graphics.fill(Math.round(startX + column * cell), Math.round(startY + row * cell), Math.round(startX + end * cell), Math.round(startY + (row + 1) * cell), color);
            column = end;
        }
        WbText.drawWrapped(graphics, font, Lang.text("worldbinder.compare.map_legend"), x, y + size + 4, size, WbTheme.TEXT_DIM, 3);
    }

    /** One cell stands for one chunk, or for several in a large project. The strongest kind of change decides its colour. */
    private void buildMap() {
        mapDimension = dimension;
        var chunks = current().chunks;
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (long key : chunks.keySet()) { int cx = (int) key, cz = (int) (key >> 32); minX = Math.min(minX, cx); maxX = Math.max(maxX, cx); minZ = Math.min(minZ, cz); maxZ = Math.max(maxZ, cz); }
        long span = Math.max((long) maxX - minX, (long) maxZ - minZ) + 1;
        int step = (int) Math.max(1, (span + MAP_CELLS - 1) / MAP_CELLS);
        mapWidth = (int) (((long) maxX - minX) / step) + 1; mapHeight = (int) (((long) maxZ - minZ) / step) + 1;
        long[][] sums = new long[mapWidth * mapHeight][];
        for (var entry : chunks.entrySet()) {
            int column = (int) (((long) (int) (long) entry.getKey() - minX) / step), row = (int) (((entry.getKey() >> 32) - minZ) / step);
            long[] sum = sums[row * mapWidth + column];
            if (sum == null) sum = sums[row * mapWidth + column] = new long[3];
            var counts = entry.getValue();
            sum[0] += counts.built; sum[1] += counts.removed; sum[2] += counts.replaced + counts.adjusted + counts.contents;
        }
        mapColors = new int[sums.length];
        for (int i = 0; i < sums.length; i++) {
            long[] sum = sums[i];
            if (sum == null) continue;
            long total = sum[0] + sum[1] + sum[2];
            mapColors[i] = total == 0 ? WbTheme.CARD_HOVER : sum[0] >= sum[1] && sum[0] >= sum[2] ? WbTheme.OK : sum[1] >= sum[2] ? WbTheme.ERROR : WbTheme.WARN;
        }
    }

    @Override public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (lines.isEmpty() || vertical == 0) return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
        offset -= (int) Math.signum(vertical) * 3;
        rebuild();
        return true;
    }

    @Override public void onClose() { ClientCompat.setScreen(minecraft, parent); }
}
