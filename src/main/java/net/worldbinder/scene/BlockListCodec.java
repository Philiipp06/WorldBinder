package net.worldbinder.scene;

import com.google.gson.*;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.*;
import net.worldbinder.util.BackgroundWork;
import net.worldbinder.validation.Finding;
import net.worldbinder.validation.FindingIOException;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

/**
 * Binary form of a {@link BlockList}, used by the chunk cache and inside the JSON archive. Positions are stored as
 * differences to the previous block and states as palette numbers, so ordinary terrain compresses to a few percent of
 * the former one-object-per-block JSON. Archives and caches written by older versions stay readable.
 */
public final class BlockListCodec {
    private static final int FORMAT = 1;
    private static final int MAX_STRING_BYTES = 8 * 1024 * 1024;
    /** Upper bound of one compressed archive part after decompression. */
    private static final long MAX_PART_BYTES = 1L << 29;
    private static final int PART_SEGMENTS = 32;

    private BlockListCodec() {}

    // Binary segments

    /** Compressed form of the given segments. */
    public static byte[] pack(List<BlockList.Segment> segments) {
        var output = new Output();
        output.varint(segments.size());
        for (var segment : segments) writeSegment(output, segment);
        var deflater = new Deflater(Deflater.BEST_SPEED);
        try {
            deflater.setInput(output.bytes, 0, output.size); deflater.finish();
            byte[] packed = new byte[Math.max(256, output.size / 4)];
            int size = 0;
            while (!deflater.finished()) {
                if (size == packed.length) packed = Arrays.copyOf(packed, size * 2);
                size += deflater.deflate(packed, size, packed.length - size);
            }
            return Arrays.copyOf(packed, size);
        } finally { deflater.end(); }
    }

    /** Restores {@link #pack}; everything that is not exactly one complete part is refused. */
    public static BlockList unpack(byte[] packed) throws IOException {
        var inflater = new Inflater();
        byte[] bytes; int size = 0;
        try {
            inflater.setInput(packed);
            bytes = new byte[Math.max(256, (int) Math.min(MAX_PART_BYTES, packed.length * 6L))];
            while (!inflater.finished()) {
                if (size == bytes.length) {
                    // A damaged or hostile archive must not expand without bound.
                    if (size >= MAX_PART_BYTES) throw invalid();
                    bytes = Arrays.copyOf(bytes, (int) Math.min(MAX_PART_BYTES, size * 2L));
                }
                int read = inflater.inflate(bytes, size, bytes.length - size);
                if (read == 0 && !inflater.finished() && (inflater.needsInput() || inflater.needsDictionary())) throw invalid();
                size += read;
            }
            if (inflater.getRemaining() != 0) throw invalid();
        } catch (DataFormatException exception) { throw new FindingIOException(Finding.of("worldbinder.error.invalid_block_data"), exception); }
        finally { inflater.end(); }
        var input = new Input(bytes, size);
        var result = new BlockList();
        int count = input.varint();
        if (count < 0) throw invalid();
        for (int i = 0; i < count; i++) readSegment(input, result);
        if (input.position != size) throw invalid();
        return result;
    }

    private static void writeSegment(Output output, BlockList.Segment segment) {
        int size = segment.size();
        output.varint(size);
        output.varint(segment.paletteSize());
        for (int i = 0; i < segment.paletteSize(); i++) output.string(segment.paletteState(i));
        // One column per value: a scan repeats the same step many times, so steps are stored with their run length.
        column(output, size, segment::x); column(output, size, segment::y); column(output, size, segment::z);
        for (int i = 0; i < size; i++) output.varint(segment.stateIndex(i));
        output.varint(segment.blockEntityCount());
        for (int i = segment.nextBlockEntity(0); i >= 0; i = segment.nextBlockEntity(i + 1)) output.varint(i);
        int data = 0;
        if (segment.hasNbt()) for (int i = 0; i < size; i++) if (segment.nbt(i) != null) data++;
        output.varint(data);
        if (data > 0) for (int i = 0; i < size; i++) if (segment.nbt(i) != null) { output.varint(i); output.string(segment.nbt(i)); }
    }

    private static void readSegment(Input input, BlockList target) throws IOException {
        int size = input.varint(), states = input.varint();
        if (size < 1 || size > BlockList.SEGMENT_CAPACITY || states < 1 || states > size) throw invalid();
        String[] palette = new String[states];
        for (int i = 0; i < states; i++) palette[i] = input.string();
        int[] x = column(input, size), y = column(input, size), z = column(input, size);
        char[] state = new char[size];
        for (int i = 0; i < size; i++) { int value = input.varint(); if (value < 0 || value >= states) throw invalid(); state[i] = (char) value; }
        BitSet blockEntities = null;
        for (int i = 0, count = input.varint(); i < count; i++) { if (blockEntities == null) blockEntities = new BitSet(); blockEntities.set(input.index(size)); }
        TreeMap<Integer, String> nbt = null;
        for (int i = 0, count = input.varint(); i < count; i++) { if (nbt == null) nbt = new TreeMap<>(); int index = input.index(size); nbt.put(index, input.string()); }
        target.addColumns(x, y, z, state, palette, blockEntities, nbt);
    }

    private static void column(Output output, int size, java.util.function.IntUnaryOperator value) {
        int last = 0, step = 0, run = 0;
        for (int i = 0; i < size; i++) {
            int current = value.applyAsInt(i), next = current - last;
            if (run > 0 && next != step) { output.varint(step << 1 ^ step >> 31); output.varint(run); run = 0; }
            step = next; run++; last = current;
        }
        output.varint(step << 1 ^ step >> 31); output.varint(run);
    }

    private static int[] column(Input input, int size) throws IOException {
        int[] values = new int[size];
        for (int i = 0, last = 0; i < size;) {
            int raw = input.varint(), step = raw >>> 1 ^ -(raw & 1), run = input.varint();
            if (run < 1 || run > size - i) throw invalid();
            for (int end = i + run; i < end; i++) values[i] = last += step;
        }
        return values;
    }

    private static final class Output {
        private byte[] bytes = new byte[64 * 1024];
        private int size;
        private void ensure(int more) { if (bytes.length - size < more) bytes = Arrays.copyOf(bytes, Math.max(bytes.length * 2, Math.addExact(size, more))); }
        private void varint(int value) {
            ensure(5);
            while ((value & ~0x7f) != 0) { bytes[size++] = (byte) (value & 0x7f | 0x80); value >>>= 7; }
            bytes[size++] = (byte) value;
        }
        /** Length + 1, so 0 means null. */
        private void string(String value) {
            if (value == null) { varint(0); return; }
            byte[] text = value.getBytes(StandardCharsets.UTF_8);
            varint(text.length + 1); ensure(text.length); System.arraycopy(text, 0, bytes, size, text.length); size += text.length;
        }
    }

    private static final class Input {
        private final byte[] bytes; private final int size; private int position;
        private Input(byte[] bytes, int size) { this.bytes = bytes; this.size = size; }
        private int varint() throws IOException {
            int result = 0;
            for (int shift = 0; shift < 35; shift += 7) {
                if (position >= size) throw new EOFException();
                int next = bytes[position++];
                result |= (next & 0x7f) << shift;
                if (next >= 0) return result;
            }
            throw invalid();
        }
        private int index(int limit) throws IOException { int value = varint(); if (value < 0 || value >= limit) throw invalid(); return value; }
        private String string() throws IOException {
            int length = varint() - 1;
            if (length == -1) return null;
            if (length < 0 || length > MAX_STRING_BYTES) throw invalid();
            if (length > size - position) throw new EOFException();
            position += length;
            return new String(bytes, position - length, length, StandardCharsets.UTF_8);
        }
    }

    private static IOException invalid() { return new FindingIOException(Finding.of("worldbinder.error.invalid_block_data")); }

    // Archive JSON

    static final TypeAdapterFactory ARCHIVE = new TypeAdapterFactory() {
        @SuppressWarnings("unchecked")
        @Override public <T> TypeAdapter<T> create(Gson gson, TypeToken<T> type) {
            boolean blocks = type.getRawType() == BlockList.class
                    || type.equals(TypeToken.getParameterized(List.class, BlockRecord.class));
            return blocks ? (TypeAdapter<T>) adapter(gson.getAdapter(BlockRecord.class)).nullSafe() : null;
        }
    };

    private static TypeAdapter<List<BlockRecord>> adapter(TypeAdapter<BlockRecord> records) {
        return new TypeAdapter<>() {
            @Override public void write(JsonWriter writer, List<BlockRecord> blocks) throws IOException {
                var segments = BlockList.segments(blocks);
                writer.beginObject();
                writer.name("format").value(FORMAT);
                writer.name("count").value(blocks.size());
                writer.name("parts").beginArray();
                var parts = new ArrayList<List<BlockList.Segment>>();
                for (int i = 0; i < segments.size(); i += PART_SEGMENTS) parts.add(segments.subList(i, Math.min(segments.size(), i + PART_SEGMENTS)));
                BackgroundWork.ordered(parts, BlockListCodec::encode, writer::value);
                writer.endArray().endObject();
            }

            @Override public List<BlockRecord> read(JsonReader reader) throws IOException {
                var result = new BlockList();
                if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                    // One object per block, written up to WorldBinder 1.8.1.
                    reader.beginArray();
                    while (reader.hasNext()) { BlockRecord record = records.read(reader); if (record != null) result.add(record); }
                    reader.endArray();
                    return result;
                }
                long expected = -1;
                var encoded = new ArrayList<String>();
                reader.beginObject();
                while (reader.hasNext()) switch (reader.nextName()) {
                    case "format" -> { if (reader.nextInt() != FORMAT) throw invalid(); }
                    case "count" -> expected = reader.nextLong();
                    case "parts" -> { reader.beginArray(); while (reader.hasNext()) encoded.add(reader.nextString()); reader.endArray(); }
                    default -> reader.skipValue();
                }
                reader.endObject();
                BackgroundWork.ordered(encoded, BlockListCodec::decode, result::addAll);
                if (result.size() != expected) throw invalid();
                return result;
            }
        };
    }

    private static String encode(List<BlockList.Segment> segments) { return Base64.getEncoder().encodeToString(pack(segments)); }

    private static BlockList decode(String part) throws IOException {
        try { return unpack(Base64.getDecoder().decode(part)); }
        catch (IllegalArgumentException exception) { throw new FindingIOException(Finding.of("worldbinder.error.invalid_block_data"), exception); }
    }
}
