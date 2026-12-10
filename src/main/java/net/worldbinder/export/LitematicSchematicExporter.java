package net.worldbinder.export;

import net.minecraft.nbt.*;
import net.worldbinder.export.common.ExportLegalNotice;
import net.worldbinder.scene.WorldScene;
import net.worldbinder.selection.CaptureBounds;
import net.worldbinder.util.Lang;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/**
 * Litematica {@code .litematic}: gzip NBT with one region at the origin. Blocks are a palette of
 * {@code Name}/{@code Properties} states plus a tightly packed long array (Y, then Z, then X; entries may span two longs;
 * at least two bits). Block entities carry relative {@code x/y/z}, entities a relative {@code Pos}.
 * Written from the published format facts; uses the same checked content as the Sponge export.
 */
public final class LitematicSchematicExporter {
    /** Minecraft 1.20.4: current Litematica writes format 6 for it, 7 for newer and the 1.13.2 era format 5 for older. */
    private static final int DATA_VERSION_1_20_4 = 3700;

    private LitematicSchematicExporter() {}

    public record Result(Path file, long blocks, int blockEntities, int entities, List<String> warnings) {}

    /** Litematica schematic format version for an export to {@code dataVersion}. */
    public static int formatVersion(int dataVersion) {
        if (dataVersion < DATA_VERSION_1_20_4) return 5;
        return dataVersion == DATA_VERSION_1_20_4 ? 6 : 7;
    }

    public static Result write(WorldScene original, CaptureBounds bounds, Path target) throws IOException {
        var content = SchematicContent.collect(original, bounds, target, Integer.MAX_VALUE);
        var scene = content.scene;
        int width = bounds.width(), height = bounds.height(), length = bounds.length();

        List<String> palette = new ArrayList<>();
        Map<String, Integer> paletteIndex = new HashMap<>();
        palette.add("minecraft:air");
        paletteIndex.put("minecraft:air", 0);
        int[] ids = new int[content.states.length];
        long nonAir = 0;
        for (int y = 0; y < height; y++) for (int z = 0; z < length; z++) for (int x = 0; x < width; x++) {
            int index = content.index(x, y, z); // Sponge and Litematica share the X/Z/Y order.
            String state = content.states[index];
            if (state == null) continue;
            int id = paletteIndex.computeIfAbsent(state, key -> { palette.add(key); return palette.size() - 1; });
            ids[index] = id;
            if (id != 0) nonAir++;
        }

        ListTag paletteTag = new ListTag();
        for (String state : palette) paletteTag.add(stateTag(state));

        ListTag tileEntities = new ListTag();
        for (var blockEntity : content.blockEntities.values()) {
            CompoundTag data = blockEntity.data().copy();
            data.putString("id", blockEntity.id());
            data.putInt("x", blockEntity.x()); data.putInt("y", blockEntity.y()); data.putInt("z", blockEntity.z());
            tileEntities.add(data);
        }
        ListTag entities = new ListTag();
        for (var entity : content.entities) entities.add(entity.copy());

        CompoundTag region = new CompoundTag();
        region.put("Position", vector(0, 0, 0));
        region.put("Size", vector(width, height, length));
        region.put("BlockStatePalette", paletteTag);
        region.putLongArray("BlockStates", pack(ids, bitsFor(palette.size())));
        region.put("TileEntities", tileEntities);
        region.put("Entities", entities);
        region.put("PendingBlockTicks", new ListTag());
        region.put("PendingFluidTicks", new ListTag());
        CompoundTag regions = new CompoundTag();
        regions.put(regionName(scene.name), region);

        long now = System.currentTimeMillis();
        CompoundTag metadata = new CompoundTag();
        metadata.putString("Name", scene.name);
        metadata.putString("Author", "WorldBinder");
        metadata.putString("Description", Lang.string("worldbinder.litematic.description", bounds.minX(), bounds.minY(), bounds.minZ()));
        metadata.putInt("RegionCount", 1);
        metadata.putInt("TotalVolume", Math.toIntExact(bounds.volume()));
        metadata.putInt("TotalBlocks", Math.toIntExact(nonAir));
        metadata.putLong("TimeCreated", now);
        metadata.putLong("TimeModified", now);
        metadata.put("EnclosingSize", vector(width, height, length));

        int format = formatVersion(content.dataVersion);
        CompoundTag root = new CompoundTag();
        root.putInt("MinecraftDataVersion", content.dataVersion);
        root.putInt("Version", format);
        if (format >= 6) root.putInt("SubVersion", 1);
        root.put("Metadata", metadata);
        root.put("Regions", regions);

        List<String> warnings = new ArrayList<>();
        warnings.add(Lang.string("worldbinder.litematic.extra_data"));
        warnings.addAll(content.warnings);
        String report = Lang.string("worldbinder.litematic.report", width, height, length, format, tileEntities.size(), entities.size())
                + "\n\n" + String.join("\n", warnings) + "\n" + ExportLegalNotice.text();
        SchematicContent.writeAtomically(root, target, report);
        return new Result(target, bounds.volume(), tileEntities.size(), entities.size(), warnings);
    }

    /** Bits per entry: enough for every palette index, never fewer than two. */
    public static int bitsFor(int paletteSize) {
        return Math.max(2, 32 - Integer.numberOfLeadingZeros(Math.max(1, paletteSize - 1)));
    }

    /** Packs entries back to back into longs; an entry may continue in the next long. */
    public static long[] pack(int[] values, int bits) {
        long[] longs = new long[(int) ((values.length * (long) bits + 63) / 64)];
        long mask = (1L << bits) - 1;
        for (int i = 0; i < values.length; i++) {
            long bit = (long) i * bits;
            int start = (int) (bit >>> 6), offset = (int) (bit & 63);
            long value = values[i] & mask;
            longs[start] |= value << offset;
            if (offset + bits > 64) longs[start + 1] |= value >>> (64 - offset);
        }
        return longs;
    }

    /** Reads entry {@code index}; the inverse of {@link #pack}, used for the read-back check and tests. */
    public static int unpack(long[] longs, int bits, int index) {
        long bit = (long) index * bits;
        int start = (int) (bit >>> 6), offset = (int) (bit & 63);
        long mask = (1L << bits) - 1;
        long value = longs[start] >>> offset;
        if (offset + bits > 64) value |= longs[start + 1] << (64 - offset);
        return (int) (value & mask);
    }

    private static CompoundTag stateTag(String state) {
        CompoundTag tag = new CompoundTag();
        int open = state.indexOf('[');
        tag.putString("Name", open < 0 ? state : state.substring(0, open));
        if (open >= 0 && state.endsWith("]") && open + 1 < state.length() - 1) {
            CompoundTag properties = new CompoundTag();
            for (String pair : state.substring(open + 1, state.length() - 1).split(",")) {
                int equals = pair.indexOf('=');
                if (equals > 0) properties.putString(pair.substring(0, equals).trim(), pair.substring(equals + 1).trim());
            }
            if (!properties.isEmpty()) tag.put("Properties", properties);
        }
        return tag;
    }

    private static CompoundTag vector(int x, int y, int z) {
        CompoundTag tag = new CompoundTag();
        tag.putInt("x", x); tag.putInt("y", y); tag.putInt("z", z);
        return tag;
    }

    private static String regionName(String name) {
        return name == null || name.isBlank() ? "WorldBinder" : name;
    }
}
