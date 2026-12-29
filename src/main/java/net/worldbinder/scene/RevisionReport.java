package net.worldbinder.scene;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.worldbinder.util.Lang;

import java.text.NumberFormat;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.*;

/** Readable text of a {@link RevisionComparison}, shared by the screen and the saved report. */
public final class RevisionReport {
    public enum Tone { PLAIN, MUTED, ADDED, REMOVED, NOTE }
    public record Line(String text, Tone tone) {}

    private RevisionReport() {}

    public static List<Line> overview(RevisionComparison comparison, RevisionComparison.Dimension dimension) {
        var lines = new ArrayList<Line>();
        if (dimension.comparedChunks == 0) lines.add(new Line(Lang.string("worldbinder.compare.nothing_shared"), Tone.NOTE));
        else if (dimension.unchanged()) lines.add(new Line(Lang.string("worldbinder.compare.unchanged"), Tone.PLAIN));
        var counts = dimension.counts;
        if (dimension.comparedChunks > 0) {
            lines.add(new Line(Lang.string("worldbinder.compare.built", number(counts.built)), Tone.ADDED));
            lines.add(new Line(Lang.string("worldbinder.compare.removed", number(counts.removed)), Tone.REMOVED));
            lines.add(new Line(Lang.string("worldbinder.compare.replaced", number(counts.replaced)), Tone.PLAIN));
            lines.add(new Line(Lang.string("worldbinder.compare.adjusted", number(counts.adjusted)), Tone.PLAIN));
            lines.add(new Line(Lang.string("worldbinder.compare.contents", number(counts.contents)), Tone.PLAIN));
            lines.add(new Line(Lang.string("worldbinder.compare.entities", number(dimension.entitiesAdded()), number(dimension.entitiesRemoved())), Tone.PLAIN));
            lines.add(new Line(Lang.string("worldbinder.compare.chunks", number(dimension.comparedChunks), number(dimension.changedChunks)), Tone.MUTED));
        }
        if (dimension.newChunks > 0) lines.add(new Line(Lang.string("worldbinder.compare.new_chunks", number(dimension.newChunks)), Tone.MUTED));
        if (dimension.missingChunks > 0) lines.add(new Line(Lang.string("worldbinder.compare.missing_chunks", number(dimension.missingChunks)), Tone.MUTED));
        if (comparison.differentVersions) lines.add(new Line(Lang.string("worldbinder.compare.versions"), Tone.NOTE));
        return lines;
    }

    public static List<Line> blocks(RevisionComparison.Dimension dimension) {
        var lines = new ArrayList<Line>();
        for (var block : dimension.blocks) lines.add(new Line(Lang.string("worldbinder.compare.block_line", blockName(block.id()), number(block.built()), number(block.removed())),
                block.removed() == 0 ? Tone.ADDED : block.built() == 0 ? Tone.REMOVED : Tone.PLAIN));
        return none(lines);
    }

    public static List<Line> places(RevisionComparison.Dimension dimension) {
        var lines = new ArrayList<Line>();
        for (var area : dimension.areas) {
            lines.add(new Line(Lang.string("worldbinder.compare.place", area.centerX(), area.centerZ(), area.minY(), area.maxY(), number(area.chunks())), Tone.PLAIN));
            var counts = area.counts();
            String blocks = String.join(", ", area.blocks().stream().limit(3).map(block -> blockName(block.id())).toList());
            lines.add(new Line("    " + Lang.string("worldbinder.compare.place_counts", number(counts.built), number(counts.removed), number(counts.replaced + counts.adjusted + counts.contents))
                    + (blocks.isEmpty() ? "" : " · " + blocks), Tone.MUTED));
        }
        return none(lines);
    }

    public static List<Line> entities(RevisionComparison.Dimension dimension) {
        var lines = new ArrayList<Line>();
        dimension.entities.entrySet().stream().sorted(Comparator.comparingInt((Map.Entry<String, int[]> entry) -> entry.getValue()[0] + entry.getValue()[1]).reversed())
                .forEach(entry -> lines.add(new Line(Lang.string("worldbinder.compare.block_line", entityName(entry.getKey()), number(entry.getValue()[0]), number(entry.getValue()[1])),
                        entry.getValue()[1] == 0 ? Tone.ADDED : entry.getValue()[0] == 0 ? Tone.REMOVED : Tone.PLAIN)));
        return none(lines);
    }

    private static List<Line> none(List<Line> lines) {
        return lines.isEmpty() ? List.of(new Line(Lang.string("worldbinder.compare.none"), Tone.MUTED)) : lines;
    }

    public static String text(RevisionComparison comparison, String project, String older, String newer) {
        var text = new StringBuilder(Lang.string("worldbinder.compare.report_title", project)).append('\n')
                .append(Lang.string("worldbinder.compare.range", older, newer)).append("\n");
        for (var dimension : comparison.dimensions) {
            text.append("\n== ").append(dimension.id).append(" ==\n");
            section(text, null, overview(comparison, dimension));
            if (!dimension.blocks.isEmpty()) section(text, "worldbinder.compare.tab.blocks", blocks(dimension));
            if (!dimension.areas.isEmpty()) section(text, "worldbinder.compare.tab.places", places(dimension));
            if (!dimension.entities.isEmpty()) section(text, "worldbinder.compare.tab.entities", entities(dimension));
        }
        return text.append('\n').append(Lang.string("worldbinder.compare.scope")).append('\n').toString();
    }

    private static void section(StringBuilder text, String title, List<Line> lines) {
        if (title != null) text.append('\n').append(Lang.string(title)).append('\n');
        for (Line line : lines) text.append(line.text).append('\n');
    }

    public static String number(long value) { return NumberFormat.getIntegerInstance(locale()).format(value).replace('\u202f', ' ').replace('\u00a0', ' '); }

    public static String time(long millis) {
        return DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale()).withZone(ZoneId.systemDefault())
                .format(Instant.ofEpochMilli(millis)).replace('\u202f', ' ').replace('\u00a0', ' ');
    }

    private static Locale locale() {
        return switch (Lang.language()) { case "de_de" -> Locale.GERMANY; case "fr_fr" -> Locale.FRANCE; default -> Locale.US; };
    }

    private static String blockName(String id) {
        Identifier key = Identifier.tryParse(id);
        return key != null && BuiltInRegistries.BLOCK.containsKey(key) ? BuiltInRegistries.BLOCK.getValue(key).getName().getString() : id;
    }

    private static String entityName(String id) {
        Identifier key = Identifier.tryParse(id);
        return key != null && BuiltInRegistries.ENTITY_TYPE.containsKey(key) ? BuiltInRegistries.ENTITY_TYPE.getValue(key).getDescription().getString() : id;
    }
}
