package net.worldbinder.validation;

import net.minecraft.nbt.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Independent, read-only Anvil reader: validation must never create/repair the files it inspects. */
public final class RegionReadback {
    private RegionReadback() {}
    public static Map<Long, CompoundTag> read(Path directory, List<Finding> errors) {
        Map<Long, CompoundTag> chunks = new LinkedHashMap<>();
        visit(directory, errors, chunks::put);
        return chunks;
    }

    /** Validate/decompress one chunk at a time; large worlds must not retain all decoded NBT. */
    public static Set<Long> visit(Path directory, List<Finding> errors, java.util.function.BiConsumer<Long,CompoundTag> visitor) {
        Set<Long> chunks = new LinkedHashSet<>();
        for (var files = regionFiles(directory, errors).iterator(); files.hasNext();) for (Entry entry : entries(files.next())) {
            CompoundTag nbt = entry.decode(errors);
            if (nbt == null) continue;
            chunks.add(entry.key); visitor.accept(entry.key, nbt);
        }
        return chunks;
    }

    /** Checks one decoded chunk on a worker thread and returns what is wrong with it. */
    public interface Check { List<Finding> run(long key, CompoundTag nbt); }

    /** Like {@link #visit}, but decodes and checks several chunks at once. Findings keep their file order. */
    public static Set<Long> check(Path directory, List<Finding> errors, Check check, Runnable finished) {
        Set<Long> chunks = new LinkedHashSet<>();
        var files = regionFiles(directory, errors).iterator();
        // One region file is opened at a time and only when workers are free for its chunks.
        Iterable<Entry> entries = () -> new Iterator<>() {
            private Iterator<Entry> current = Collections.emptyIterator();
            @Override public boolean hasNext() { while (!current.hasNext() && files.hasNext()) current = entries(files.next()).iterator(); return current.hasNext(); }
            @Override public Entry next() { if (!hasNext()) throw new NoSuchElementException(); return current.next(); }
        };
        try {
            net.worldbinder.util.BackgroundWork.ordered(entries, entry -> {
                List<Finding> findings = new ArrayList<>();
                CompoundTag nbt = entry.decode(findings);
                if (nbt != null) findings.addAll(check.run(entry.key, nbt));
                return new Checked(entry.key, nbt != null, findings);
            }, result -> {
                errors.addAll(result.findings);
                if (result.readable) chunks.add(result.key);
                if (finished != null) finished.run();
            });
        } catch (IOException exception) { errors.add(Finding.of("worldbinder.finding.value_value", directory, Finding.detail(exception))); }
        return chunks;
    }

    private record Checked(long key, boolean readable, List<Finding> findings) {}

    private static List<Path> regionFiles(Path directory, List<Finding> errors) {
        if (directory == null || !Files.isDirectory(directory)) return List.of();
        try (var files = Files.list(directory)) { return files.filter(p -> p.getFileName().toString().endsWith(".mca")).toList(); }
        catch (IOException exception) { errors.add(Finding.of("worldbinder.finding.value_value", directory, Finding.detail(exception))); return List.of(); }
    }

    /** One stored chunk, or only a finding when its place in the file is already wrong. */
    private static final class Entry {
        private final Path path; private final String label; private final int x, z; private final long key;
        private byte[] region; private final int offset, length; private final Finding broken;

        private Entry(Path path, String label, int x, int z, byte[] region, int offset, int length, Finding broken) {
            this.path = path; this.label = label; this.x = x; this.z = z; this.key = net.worldbinder.scene.ProjectData.chunkKey(x, z);
            this.region = region; this.offset = offset; this.length = length; this.broken = broken;
        }

        private CompoundTag decode(List<Finding> errors) {
            if (broken != null) { errors.add(broken); return null; }
            try {
                int compression = region[offset + 4] & 255;
                InputStream raw = (compression & 128) != 0 ? Files.newInputStream(path.resolveSibling("c." + x + "." + z + ".mcc"))
                        : new ByteArrayInputStream(region, offset + 5, length - 1);
                try (raw; InputStream decoded = switch (compression & 127) {
                    case 1 -> new GZIPInputStream(raw); case 2 -> new InflaterInputStream(raw, new Inflater(), 8192) { @Override public void close() throws IOException { try { super.close(); } finally { inf.end(); } } }; case 3 -> raw;
                    default -> throw new FindingIOException(Finding.of("worldbinder.error.unsupported_anvil_compression_value", compression));
                }; DataInputStream input = new DataInputStream(new BufferedInputStream(decoded, 16 * 1024))) {
                    CompoundTag nbt = NbtIo.read(input, NbtAccounter.create(64 * 1024 * 1024L));
                    if (nbt == null) throw new FindingIOException(Finding.of("worldbinder.error.missing_chunk_nbt"));
                    return nbt;
                }
            } catch (Exception exception) { errors.add(Finding.of("worldbinder.finding.value_value", label, Finding.detail(exception))); return null; }
            finally { region = null; }
        }
    }

    private static List<Entry> entries(Path path) {
        List<Entry> entries = new ArrayList<>();
        try {
            String[] name = path.getFileName().toString().split("\\.");
            int rx = Integer.parseInt(name[1]), rz = Integer.parseInt(name[2]);
            byte[] bytes = Files.readAllBytes(path);
            if (bytes.length < 8192 || bytes.length % 4096 != 0) throw new FindingIOException(Finding.of("worldbinder.error.invalid_region_size_header"));
            var buffer = java.nio.ByteBuffer.wrap(bytes);
            BitSet allocated = new BitSet(); allocated.set(0, 2);
            for (int index = 0; index < 1024; index++) {
                int location = buffer.getInt(index * 4);
                if (location == 0) continue;
                int x = rx * 32 + index % 32, z = rz * 32 + index / 32, sector = location >>> 8, count = location & 255, length = 0;
                String label = path.getFileName() + " chunk " + x + "," + z, problem = null;
                if (sector < 2 || count == 0 || ((long) sector + count) * 4096 > bytes.length) problem = "worldbinder.error.region_offset_outside_file";
                else {
                    int used = allocated.nextSetBit(sector);
                    if (used >= 0 && used < sector + count) problem = "worldbinder.error.overlapping_chunk_sectors";
                    else {
                        allocated.set(sector, sector + count);
                        length = buffer.getInt(sector * 4096);
                        if (length < 1 || length > count * 4096 - 4) problem = "worldbinder.error.invalid_compressed_chunk_length";
                    }
                }
                entries.add(new Entry(path, label, x, z, bytes, sector * 4096, length, problem == null ? null : Finding.of("worldbinder.finding.value_value", label, Finding.of(problem))));
            }
        } catch (Exception exception) {
            entries.add(new Entry(path, null, 0, 0, null, 0, 0, Finding.of("worldbinder.finding.value_value", path.getFileName(), Finding.detail(exception))));
        }
        return entries;
    }

    public static int[] unpack(long[] data, int count, int bits, boolean contiguous) {
        int expected = contiguous ? (count * bits + 63) / 64 : (count + (64 / bits) - 1) / (64 / bits);
        if (data.length != expected) throw new net.worldbinder.validation.FindingException(net.worldbinder.validation.Finding.of("worldbinder.error.packed_array_length_value_expected_value", data.length, expected));
        int[] values = new int[count]; long mask = (1L << bits) - 1;
        for (int i = 0; i < count; i++) {
            int index, shift;
            if (contiguous) { index = (i * bits) >>> 6; shift = (i * bits) & 63; }
            else { index = i / (64 / bits); shift = (i % (64 / bits)) * bits; }
            long value = data[index] >>> shift;
            if (contiguous && shift + bits > 64) value |= data[index + 1] << (64 - shift);
            values[i] = (int) (value & mask);
        }
        return values;
    }
}
