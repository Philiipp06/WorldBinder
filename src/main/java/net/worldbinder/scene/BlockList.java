package net.worldbinder.scene;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * Recorded blocks in about six bytes each instead of one object per block. Records are stored in segments with a
 * shared palette; {@link #addAll} of another BlockList shares complete segments instead of copying them.
 *
 * <p>Returned {@link BlockRecord}s are detached copies: change a block with {@link #set}, never through the record.
 */
public final class BlockList extends AbstractList<BlockRecord> {
    static final int SEGMENT_CAPACITY = 4096;
    /** Offsets inside a segment: 10 bits x, 12 bits y, 10 bits z. */
    private static final int SPAN_XZ = 1024, SPAN_Y = 4096;

    private final List<Segment> segments = new ArrayList<>();
    private int size;
    /** Index of each segment's first record; rebuilt on demand for random access. */
    private int[] starts;

    public BlockList() {}

    public BlockList(Collection<BlockRecord> records) { addAll(records); }

    /** An independent list; later changes to {@code source} do not reach it. */
    public static BlockList copyOf(Collection<BlockRecord> source) { return new BlockList(source); }

    /** A run of blocks sharing one palette. Read-only for everyone except the list that is still filling it. */
    public static final class Segment {
        private int baseX, baseY, baseZ;
        private int minX, minY, minZ, maxX, maxY, maxZ;
        private int size;
        private int[] positions;
        private char[] states;
        private String[] palette = new String[4];
        private int paletteSize;
        private Map<String, Integer> paletteIndex;
        private BitSet blockEntities;
        private TreeMap<Integer, String> nbt;
        private boolean sealed;

        private Segment(int capacity) { positions = new int[capacity]; states = new char[capacity]; }

        public int size() { return size; }
        public int x(int index) { return baseX + (positions[index] >>> 22); }
        public int y(int index) { return baseY + (positions[index] >>> 10 & 0xfff); }
        public int z(int index) { return baseZ + (positions[index] & 0x3ff); }
        public int stateIndex(int index) { return states[index]; }
        public int paletteSize() { return paletteSize; }
        public String paletteState(int index) { return palette[index]; }
        public String state(int index) { return palette[states[index]]; }
        public boolean hasBlockEntity(int index) { return blockEntities != null && blockEntities.get(index); }
        public String nbt(int index) { return nbt == null ? null : nbt.get(index); }
        public boolean hasBlockEntities() { return blockEntities != null; }
        public boolean hasNbt() { return nbt != null; }
        public int blockEntityCount() { return blockEntities == null ? 0 : blockEntities.cardinality(); }
        /** Next record at or after {@code from} that has a block entity, or -1. */
        public int nextBlockEntity(int from) { return blockEntities == null ? -1 : blockEntities.nextSetBit(from); }
        public int minX() { return minX; }
        public int minY() { return minY; }
        public int minZ() { return minZ; }
        public int maxX() { return maxX; }
        public int maxY() { return maxY; }
        public int maxZ() { return maxZ; }

        /** Number of records per palette entry. */
        public int[] stateCounts() {
            int[] counts = new int[paletteSize];
            for (int i = 0; i < size; i++) counts[states[i]]++;
            return counts;
        }

        public BlockRecord record(int index) {
            return new BlockRecord(x(index), y(index), z(index), state(index), hasBlockEntity(index), nbt(index));
        }

        private boolean accepts(int x, int y, int z) {
            if (sealed || size >= SEGMENT_CAPACITY) return false;
            return x >= baseX && x - baseX < SPAN_XZ && y >= baseY && y - baseY < SPAN_Y && z >= baseZ && z - baseZ < SPAN_XZ;
        }

        private void start(int x, int y, int z) {
            // Leave room in every direction: neighbouring blocks usually follow in any scan order.
            baseX = x - SPAN_XZ / 2; baseY = y - SPAN_Y / 2; baseZ = z - SPAN_XZ / 2;
            minX = maxX = x; minY = maxY = y; minZ = maxZ = z;
        }

        private void add(int x, int y, int z, String state, boolean blockEntity, String data) {
            if (size == positions.length) {
                int capacity = Math.min(SEGMENT_CAPACITY, Math.max(64, size * 4));
                positions = Arrays.copyOf(positions, capacity); states = Arrays.copyOf(states, capacity);
            }
            positions[size] = x - baseX << 22 | y - baseY << 10 | z - baseZ;
            states[size] = (char) index(state);
            if (blockEntity) { if (blockEntities == null) blockEntities = new BitSet(); blockEntities.set(size); }
            if (data != null) { if (nbt == null) nbt = new TreeMap<>(); nbt.put(size, data); }
            if (x < minX) minX = x; else if (x > maxX) maxX = x;
            if (y < minY) minY = y; else if (y > maxY) maxY = y;
            if (z < minZ) minZ = z; else if (z > maxZ) maxZ = z;
            size++;
        }

        private int index(String state) {
            if (size > 0 && palette[states[size - 1]] == state) return states[size - 1];
            if (paletteIndex == null) {
                for (int i = 0; i < paletteSize; i++) if (Objects.equals(palette[i], state)) return i;
                if (paletteSize >= 8) {
                    paletteIndex = new HashMap<>();
                    for (int i = 0; i < paletteSize; i++) paletteIndex.put(palette[i], i);
                }
            } else {
                Integer known = paletteIndex.get(state);
                if (known != null) return known;
            }
            if (paletteSize == palette.length) palette = Arrays.copyOf(palette, paletteSize * 2);
            // Every list shares one instance per state; a server knows a few ten thousand of them at most.
            palette[paletteSize] = state == null ? null : state.intern();
            if (paletteIndex != null) paletteIndex.put(palette[paletteSize], paletteSize);
            return paletteSize++;
        }

        /** Shared from now on: nobody may append, and unused capacity is released. */
        private void seal() {
            if (sealed) return;
            sealed = true; paletteIndex = null;
            if (positions.length > size) { positions = Arrays.copyOf(positions, size); states = Arrays.copyOf(states, size); }
        }
    }

    /** The backing segments in list order. Do not modify the returned list. */
    public List<Segment> segments() { return java.util.Collections.unmodifiableList(segments); }

    /** Segments of any block collection; plain lists are packed first. */
    public static List<Segment> segments(List<BlockRecord> blocks) {
        return blocks == null ? List.of() : (blocks instanceof BlockList packed ? packed : copyOf(blocks)).segments();
    }

    public static BlockList of(List<BlockRecord> blocks) {
        return blocks instanceof BlockList packed ? packed : blocks == null ? new BlockList() : copyOf(blocks);
    }

    public void add(int x, int y, int z, String state, boolean blockEntity, String nbt) {
        Segment last = segments.isEmpty() ? null : segments.getLast();
        if (last == null || !last.accepts(x, y, z)) {
            if (last != null) last.seal();
            last = new Segment(64); last.start(x, y, z); segments.add(last);
        }
        last.add(x, y, z, state, blockEntity, nbt);
        size++; starts = null; modCount++;
    }

    @Override public boolean add(BlockRecord record) {
        add(record.x, record.y, record.z, record.state, record.hasBlockEntity, record.blockEntityNbt);
        return true;
    }

    @Override public void add(int index, BlockRecord record) {
        if (index == size) { add(record); return; }
        rebuild(checked(index), (list, old) -> { list.add(record); list.add(old); });
    }

    @Override public boolean addAll(Collection<? extends BlockRecord> records) {
        if (records instanceof BlockList other) {
            for (Segment segment : List.copyOf(other.segments)) addSegment(segment);
            return !other.isEmpty();
        }
        for (BlockRecord record : records) add(record);
        return !records.isEmpty();
    }

    public void addSegment(Segment segment) {
        if (segment.size == 0) return;
        if (segment.size < 256) { for (int i = 0; i < segment.size; i++) copy(segment, i); return; }
        if (!segments.isEmpty()) segments.getLast().seal();
        segment.seal(); segments.add(segment);
        size += segment.size; starts = null; modCount++;
    }

    /** Appends complete decoded columns as one segment. The arrays belong to this list afterwards. */
    void addColumns(int[] x, int[] y, int[] z, char[] states, String[] palette, BitSet blockEntities, TreeMap<Integer, String> nbt) {
        int count = x.length;
        var segment = new Segment(count);
        segment.start(x[0], y[0], z[0]);
        for (int i = 1; i < count; i++) {
            if (x[i] < segment.minX) segment.minX = x[i]; else if (x[i] > segment.maxX) segment.maxX = x[i];
            if (y[i] < segment.minY) segment.minY = y[i]; else if (y[i] > segment.maxY) segment.maxY = y[i];
            if (z[i] < segment.minZ) segment.minZ = z[i]; else if (z[i] > segment.maxZ) segment.maxZ = z[i];
        }
        if ((long) segment.maxX - segment.minX >= SPAN_XZ || (long) segment.maxY - segment.minY >= SPAN_Y || (long) segment.maxZ - segment.minZ >= SPAN_XZ) {
            for (int i = 0; i < count; i++) add(x[i], y[i], z[i], palette[states[i]], blockEntities != null && blockEntities.get(i), nbt == null ? null : nbt.get(i));
            return;
        }
        segment.baseX = segment.minX; segment.baseY = segment.minY; segment.baseZ = segment.minZ;
        for (int i = 0; i < count; i++) segment.positions[i] = x[i] - segment.baseX << 22 | y[i] - segment.baseY << 10 | z[i] - segment.baseZ;
        for (int i = 0; i < palette.length; i++) if (palette[i] != null) palette[i] = palette[i].intern();
        segment.states = states; segment.palette = palette; segment.paletteSize = palette.length;
        segment.blockEntities = blockEntities; segment.nbt = nbt; segment.size = count;
        addSegment(segment);
    }

    /** Appends one record of another list's segment. */
    public void copy(Segment source, int index) {
        add(source.x(index), source.y(index), source.z(index), source.state(index), source.hasBlockEntity(index), source.nbt(index));
    }

    @Override public int size() { return size; }

    @Override public BlockRecord get(int index) {
        checked(index);
        int segment = segmentOf(index);
        return segments.get(segment).record(index - starts[segment]);
    }

    @Override public BlockRecord set(int index, BlockRecord record) {
        BlockRecord previous = get(index);
        rebuild(index, (list, old) -> list.add(record));
        return previous;
    }

    @Override public BlockRecord remove(int index) {
        BlockRecord previous = get(index);
        rebuild(index, (list, old) -> {});
        return previous;
    }

    @Override public boolean removeIf(Predicate<? super BlockRecord> filter) {
        var kept = new BlockList();
        for (Segment segment : segments) {
            BitSet removed = new BitSet();
            for (int i = 0; i < segment.size; i++) if (filter.test(segment.record(i))) removed.set(i);
            if (removed.isEmpty()) kept.addSegment(segment);
            else for (int i = 0; i < segment.size; i++) if (!removed.get(i)) kept.copy(segment, i);
        }
        if (kept.size == size) return false;
        replaceWith(kept);
        return true;
    }

    @Override public void clear() { replaceWith(new BlockList()); }

    private void replaceWith(BlockList other) {
        segments.clear(); segments.addAll(other.segments); size = other.size; starts = null; modCount++;
    }

    private interface Edit { void apply(BlockList target, BlockRecord old); }

    private void rebuild(int index, Edit edit) {
        int target = segmentOf(index), local = index - starts[target];
        var changed = new BlockList();
        for (int i = 0; i < segments.size(); i++) {
            Segment segment = segments.get(i);
            if (i != target) { segment.seal(); changed.segments.add(segment); changed.size += segment.size; continue; }
            var middle = new BlockList();
            for (int n = 0; n < segment.size; n++) if (n == local) edit.apply(middle, segment.record(n)); else middle.copy(segment, n);
            middle.segments.forEach(Segment::seal);
            changed.segments.addAll(middle.segments); changed.size += middle.size;
        }
        replaceWith(changed);
    }

    private int checked(int index) { return Objects.checkIndex(index, size); }

    private int segmentOf(int index) {
        if (starts == null) {
            int[] offsets = new int[segments.size()];
            for (int i = 1; i < offsets.length; i++) offsets[i] = offsets[i - 1] + segments.get(i - 1).size;
            starts = offsets;
        }
        int found = Arrays.binarySearch(starts, index);
        return found >= 0 ? found : -found - 2;
    }

    @Override public Iterator<BlockRecord> iterator() {
        return new Iterator<>() {
            private final int expected = modCount;
            private int segment, index;
            @Override public boolean hasNext() { return segment < segments.size(); }
            @Override public BlockRecord next() {
                if (expected != modCount) throw new java.util.ConcurrentModificationException();
                if (!hasNext()) throw new NoSuchElementException();
                Segment current = segments.get(segment);
                BlockRecord record = current.record(index);
                if (++index == current.size) { segment++; index = 0; }
                return record;
            }
        };
    }

    public int blockEntityCount() {
        int count = 0;
        for (Segment segment : segments) count += segment.blockEntityCount();
        return count;
    }

    /** Blocks per state. The visited states are far fewer than the blocks, so policies should run on this map. */
    public Map<String, Integer> stateCounts() {
        Map<String, Integer> result = new LinkedHashMap<>();
        for (Segment segment : segments) {
            int[] counts = segment.stateCounts();
            for (int i = 0; i < counts.length; i++) if (counts[i] > 0) result.merge(segment.palette[i], counts[i], Integer::sum);
        }
        return result;
    }

    /** Groups by absolute chunk, sharing every segment that lies inside one chunk. Keys: {@link ProjectData#chunkKey}. */
    public Map<Long, BlockList> byChunk(int originX, int originZ) {
        Map<Long, BlockList> chunks = new LinkedHashMap<>();
        long lastKey = 0; BlockList last = null;
        for (Segment segment : segments) {
            int x = originX + segment.minX >> 4, z = originZ + segment.minZ >> 4;
            if (x == originX + segment.maxX >> 4 && z == originZ + segment.maxZ >> 4) {
                chunks.computeIfAbsent(ProjectData.chunkKey(x, z), k -> new BlockList()).addSegment(segment);
                continue;
            }
            for (int i = 0; i < segment.size; i++) {
                long key = ProjectData.chunkKey(originX + segment.x(i) >> 4, originZ + segment.z(i) >> 4);
                if (last == null || key != lastKey) { last = chunks.computeIfAbsent(key, k -> new BlockList()); lastKey = key; }
                last.copy(segment, i);
            }
        }
        return chunks;
    }

    /** Absolute chunk keys that contain at least one block. */
    public java.util.Set<Long> chunkKeys(int originX, int originZ) {
        var keys = new java.util.LinkedHashSet<Long>();
        for (Segment segment : segments) {
            int minX = originX + segment.minX >> 4, minZ = originZ + segment.minZ >> 4;
            if (minX == originX + segment.maxX >> 4 && minZ == originZ + segment.maxZ >> 4) { keys.add(ProjectData.chunkKey(minX, minZ)); continue; }
            long previous = 0; boolean first = true;
            for (int i = 0; i < segment.size; i++) {
                long key = ProjectData.chunkKey(originX + segment.x(i) >> 4, originZ + segment.z(i) >> 4);
                if (first || key != previous) keys.add(key);
                previous = key; first = false;
            }
        }
        return keys;
    }
}
