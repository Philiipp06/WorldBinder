package net.worldbinder.scene;

import net.worldbinder.selection.RecordedCoverage;
import net.worldbinder.util.BackgroundWork;
import net.worldbinder.util.BlockStateStrings;

import java.io.IOException;
import java.util.*;
import java.util.function.DoubleConsumer;

/**
 * What was built, torn down or replaced between two revisions of one project. Only positions recorded in both
 * revisions count: a chunk that was visited for the first time is new to the recording, not new in the world.
 */
public final class RevisionComparison {
    /** Entities that come and go by themselves. */
    private static final Set<String> PASSING_ENTITIES = Set.of("item", "experience_orb", "arrow", "spectral_arrow", "trident", "snowball", "egg",
            "ender_pearl", "potion", "splash_potion", "lingering_potion", "experience_bottle", "fireball", "small_fireball", "dragon_fireball",
            "wither_skull", "wind_charge", "breeze_wind_charge", "shulker_bullet", "llama_spit", "firework_rocket", "fishing_bobber",
            "eye_of_ender", "evoker_fangs", "falling_block", "tnt", "lightning_bolt", "area_effect_cloud", "player");
    /** Block entity values that run on their own. */
    private static final Set<String> PASSING_DATA = Set.of("Delay", "TransferCooldown", "OutputSignal", "LastExecution", "SuccessCount",
            "CookingTimes", "Bees", "bees", "last_vibration_frequency", "listener", "cooldown_ticks_remaining", "Age", "ticks_since_song_started");

    public static final class Counts {
        public long built, removed, replaced, adjusted, contents;
        public long changes() { return built + removed + replaced + adjusted + contents; }
        void add(Counts other) {
            built += other.built; removed += other.removed; replaced += other.replaced; adjusted += other.adjusted; contents += other.contents;
        }
    }

    /** Blocks of one type; a replaced block counts as the old one removed and the new one built. */
    public record BlockChange(String id, long built, long removed) {
        public long total() { return built + removed; }
    }

    /** Neighbouring changed chunks as one place with the box around the changed blocks. */
    public record Area(int chunks, Counts counts, int minX, int minY, int minZ, int maxX, int maxY, int maxZ, List<BlockChange> blocks) {
        public int centerX() { return (int) Math.floorDiv((long) minX + maxX, 2L); }
        public int centerZ() { return (int) Math.floorDiv((long) minZ + maxZ, 2L); }
    }

    public static final class Dimension {
        public String id;
        public int comparedChunks, changedChunks, newChunks, missingChunks;
        public final Counts counts = new Counts();
        public List<BlockChange> blocks = List.of();
        public List<Area> areas = List.of();
        /** Entity types with the number added and removed. */
        public Map<String, int[]> entities = new TreeMap<>();
        /** Compared chunks with their counts, for the overview map. */
        public final Map<Long, Counts> chunks = new HashMap<>();
        public int entitiesAdded() { return entities.values().stream().mapToInt(count -> count[0]).sum(); }
        public int entitiesRemoved() { return entities.values().stream().mapToInt(count -> count[1]).sum(); }
        public boolean unchanged() { return counts.changes() == 0 && entities.isEmpty(); }
    }

    public final List<Dimension> dimensions = new ArrayList<>();
    /** Block names and properties can differ between game versions, so renamed blocks may show up as replaced. */
    public boolean differentVersions;

    private RevisionComparison() {}

    public boolean unchanged() { return dimensions.stream().allMatch(Dimension::unchanged); }

    public static RevisionComparison compare(WorldScene older, WorldScene newer, DoubleConsumer progress) throws IOException {
        var result = new RevisionComparison();
        result.differentVersions = !Objects.equals(older.minecraftVersion, newer.minecraftVersion);
        var pairs = new ArrayList<WorldScene[]>();
        for (WorldScene now : ProjectDimensions.all(newer)) pairs.add(new WorldScene[] { find(older, now.dimension), now });
        for (WorldScene before : ProjectDimensions.all(older)) if (find(newer, before.dimension) == null) pairs.add(new WorldScene[] { before, null });
        long total = Math.max(1, pairs.stream().mapToLong(pair -> pair[1] == null ? 0 : pair[1].chunkSnapshotCount()).sum());
        long[] done = new long[1];
        for (WorldScene[] pair : pairs) {
            var dimension = new Dimension();
            WorldScene before = pair[0], now = pair[1];
            dimension.id = Objects.toString(ProjectDimensions.canonical((now == null ? before : now).dimension), "?");
            if (before == null) dimension.newChunks = (int) now.chunkSnapshots.values().stream().filter(RevisionComparison::recorded).count();
            else if (now == null) dimension.missingChunks = (int) before.chunkSnapshots.values().stream().filter(RevisionComparison::recorded).count();
            else dimension(dimension, before, now, () -> { if (progress != null) progress.accept(Math.min(1.0D, ++done[0] / (double) total)); });
            result.dimensions.add(dimension);
        }
        result.dimensions.sort(Comparator.comparingLong((Dimension d) -> d.counts.changes()).reversed().thenComparing(d -> d.id));
        return result;
    }

    private static WorldScene find(WorldScene root, String dimension) {
        String id = ProjectDimensions.canonical(dimension);
        return ProjectDimensions.all(root).stream().filter(scene -> Objects.equals(ProjectDimensions.canonical(scene.dimension), id)).findFirst().orElse(null);
    }

    private static boolean recorded(ChunkSnapshot snapshot) { return snapshot != null && snapshot.isDone(); }

    private static void dimension(Dimension result, WorldScene before, WorldScene now, Runnable step) throws IOException {
        var shared = new ArrayList<ChunkSnapshot[]>();
        for (ChunkSnapshot snapshot : now.chunkSnapshots.values()) {
            if (!recorded(snapshot)) continue;
            ChunkSnapshot old = before.chunkSnapshots.get(snapshot.chunkX + "," + snapshot.chunkZ);
            if (recorded(old)) shared.add(new ChunkSnapshot[] { old, snapshot }); else result.newChunks++;
        }
        for (ChunkSnapshot snapshot : before.chunkSnapshots.values())
            if (recorded(snapshot) && !recorded(now.chunkSnapshots.get(snapshot.chunkX + "," + snapshot.chunkZ))) result.missingChunks++;
        result.comparedChunks = shared.size();

        var oldBlocks = BlockList.of(before.blocks).byChunk(before.originX, before.originZ);
        var newBlocks = BlockList.of(now.blocks).byChunk(now.originX, now.originZ);
        var states = new States();
        var changed = new LinkedHashMap<Long, Change>();
        BackgroundWork.ordered(shared, pair -> {
            long key = ProjectData.chunkKey(pair[1].chunkX, pair[1].chunkZ);
            return chunk(key, before, now, pair[0], pair[1], oldBlocks.get(key), newBlocks.get(key), states);
        }, change -> {
            step.run();
            result.chunks.put(change.key, change.counts);
            if (change.counts.changes() == 0) return;
            result.counts.add(change.counts);
            changed.put(change.key, change);
        });
        result.changedChunks = changed.size();
        var blocks = new HashMap<String, long[]>();
        for (Change change : changed.values()) change.addBlocks(blocks);
        result.blocks = sorted(blocks);
        result.areas = areas(changed);
        entities(result, before, now);
    }

    private static final class Change {
        final long key;
        final Counts counts = new Counts();
        final Map<String, long[]> blocks = new HashMap<>();
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        Change(long key) { this.key = key; }
        void include(int x, int y, int z) {
            minX = Math.min(minX, x); minY = Math.min(minY, y); minZ = Math.min(minZ, z);
            maxX = Math.max(maxX, x); maxY = Math.max(maxY, y); maxZ = Math.max(maxZ, z);
        }
        void count(String block, int index) { blocks.computeIfAbsent(block, id -> new long[2])[index]++; }
        void addBlocks(Map<String, long[]> target) {
            blocks.forEach((id, count) -> { long[] sum = target.computeIfAbsent(id, key -> new long[2]); sum[0] += count[0]; sum[1] += count[1]; });
        }
    }

    private static Change chunk(long key, WorldScene before, WorldScene now, ChunkSnapshot oldSnapshot, ChunkSnapshot newSnapshot,
                                BlockList oldBlocks, BlockList newBlocks, States states) {
        var change = new Change(key);
        int minY = Math.min(edge(oldBlocks, before.originY, false), edge(newBlocks, now.originY, false));
        int maxY = Math.max(edge(oldBlocks, before.originY, true), edge(newBlocks, now.originY, true));
        if (minY > maxY) return change;
        int[] oldCells = new int[(maxY - minY + 1) * 256], newCells = new int[oldCells.length];
        var oldData = new HashMap<Integer, String>();
        var newData = new HashMap<Integer, String>();
        fill(oldCells, oldData, oldBlocks, before, minY, states);
        fill(newCells, newData, newBlocks, now, minY, states);
        int baseX = newSnapshot.chunkX << 4, baseZ = newSnapshot.chunkZ << 4;
        for (int cell = 0; cell < oldCells.length; cell++) {
            int old = oldCells[cell], current = newCells[cell];
            if (old == current) continue;
            int x = baseX + (cell & 15), z = baseZ + (cell >> 4 & 15), y = minY + (cell >> 8);
            if (!RecordedCoverage.known(oldSnapshot, x, y, z) || !RecordedCoverage.known(newSnapshot, x, y, z)) continue;
            String oldBlock = states.block(old), newBlock = states.block(current);
            if (old == 0) { change.counts.built++; change.count(newBlock, 0); }
            else if (current == 0) { change.counts.removed++; change.count(oldBlock, 1); }
            else if (oldBlock.equals(newBlock)) change.counts.adjusted++;
            else { change.counts.replaced++; change.count(oldBlock, 1); change.count(newBlock, 0); }
            change.include(x, y, z);
        }
        // Signs, banners and opened containers: the block stayed, its content did not.
        for (var entry : newData.entrySet()) {
            int cell = entry.getKey();
            if (!oldData.containsKey(cell) || !states.block(oldCells[cell]).equals(states.block(newCells[cell]))) continue;
            int x = baseX + (cell & 15), z = baseZ + (cell >> 4 & 15), y = minY + (cell >> 8);
            String container = ContainerRecord.blockKey(x, y, z);
            var oldItems = before.containers.get(container);
            var newItems = now.containers.get(container);
            if (contentsDiffer(oldItems, newItems) || dataDiffers(oldData.get(cell), entry.getValue(), oldItems != null || newItems != null)) {
                change.counts.contents++; change.include(x, y, z);
            }
        }
        return change;
    }

    private static int edge(BlockList blocks, int originY, boolean top) {
        int result = top ? Integer.MIN_VALUE : Integer.MAX_VALUE;
        if (blocks != null) for (var segment : blocks.segments()) {
            if (segment.size() == 0) continue;
            result = top ? Math.max(result, originY + segment.maxY()) : Math.min(result, originY + segment.minY());
        }
        return result;
    }

    private static void fill(int[] cells, Map<Integer, String> data, BlockList blocks, WorldScene scene, int minY, States states) {
        if (blocks == null) return;
        for (var segment : blocks.segments()) {
            int[] ids = new int[segment.paletteSize()];
            for (int i = 0; i < ids.length; i++) ids[i] = states.id(segment.paletteState(i));
            for (int i = 0; i < segment.size(); i++) cells[cell(segment, i, scene, minY)] = ids[segment.stateIndex(i)];
            for (int i = segment.nextBlockEntity(0); i >= 0; i = segment.nextBlockEntity(i + 1)) data.put(cell(segment, i, scene, minY), segment.nbt(i));
        }
    }

    private static int cell(BlockList.Segment segment, int index, WorldScene scene, int minY) {
        return scene.originY + segment.y(index) - minY << 8 | (scene.originZ + segment.z(index) & 15) << 4 | scene.originX + segment.x(index) & 15;
    }

    /** Only slots seen in both revisions prove a change. */
    static boolean contentsDiffer(ContainerRecord before, ContainerRecord now) {
        if (before == null || now == null || before.slotCount != now.slotCount) return false;
        if (Objects.equals(before.items, now.items)) return false;
        try {
            var old = items(before);
            var current = items(now);
            for (int slot = 0; slot < now.slotCount; slot++)
                if (before.known(slot) && now.known(slot) && !Objects.equals(old.get(slot), current.get(slot))) return true;
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException | RuntimeException unreadable) {
            return false;
        }
        return false;
    }

    /** Empty slots are not listed, so the slot number comes from the item itself. */
    private static Map<Integer, net.minecraft.nbt.CompoundTag> items(ContainerRecord record) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var result = new HashMap<Integer, net.minecraft.nbt.CompoundTag>();
        if (record.items != null) for (String text : record.items) {
            var item = net.minecraft.nbt.TagParser.parseCompoundFully(text);
            result.put(item.getByteOr("Slot", (byte) 0) & 255, item);
        }
        return result;
    }

    private static boolean dataDiffers(String before, String now, boolean container) {
        if (before == null || now == null || before.equals(now)) return false;
        try {
            return !lasting(before, container).equals(lasting(now, container));
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException | RuntimeException unreadable) {
            return false;
        }
    }

    private static net.minecraft.nbt.CompoundTag lasting(String nbt, boolean container) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var tag = net.minecraft.nbt.TagParser.parseCompoundFully(nbt);
        PASSING_DATA.forEach(tag::remove);
        if (container) tag.remove("Items");
        return tag;
    }

    private static List<BlockChange> sorted(Map<String, long[]> blocks) {
        return blocks.entrySet().stream().map(entry -> new BlockChange(entry.getKey(), entry.getValue()[0], entry.getValue()[1]))
                .sorted(Comparator.comparingLong(BlockChange::total).reversed().thenComparing(BlockChange::id)).toList();
    }

    private static List<Area> areas(Map<Long, Change> changed) {
        var open = new HashMap<>(changed);
        var areas = new ArrayList<Area>();
        for (Change start : changed.values()) {
            if (open.remove(start.key) == null) continue;
            var queue = new ArrayDeque<Change>(List.of(start));
            var sum = new Change(start.key);
            int chunks = 0;
            while (!queue.isEmpty()) {
                Change next = queue.remove();
                chunks++;
                sum.counts.add(next.counts); next.addBlocks(sum.blocks);
                sum.include(next.minX, next.minY, next.minZ); sum.include(next.maxX, next.maxY, next.maxZ);
                int x = (int) next.key, z = (int) (next.key >> 32);
                for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                    Change neighbour = open.remove(ProjectData.chunkKey(x + dx, z + dz));
                    if (neighbour != null) queue.add(neighbour);
                }
            }
            areas.add(new Area(chunks, sum.counts, sum.minX, sum.minY, sum.minZ, sum.maxX, sum.maxY, sum.maxZ, sorted(sum.blocks)));
        }
        areas.sort(Comparator.comparingLong((Area area) -> area.counts.changes()).reversed());
        return areas;
    }

    private static void entities(Dimension result, WorldScene before, WorldScene now) {
        var old = byUuid(before);
        var current = byUuid(now);
        current.forEach((uuid, entity) -> { if (!old.containsKey(uuid) && covered(before, now, entity)) result.entities.computeIfAbsent(entity.type, type -> new int[2])[0]++; });
        old.forEach((uuid, entity) -> { if (!current.containsKey(uuid) && covered(now, before, entity)) result.entities.computeIfAbsent(entity.type, type -> new int[2])[1]++; });
    }

    private static Map<String, EntityRecord> byUuid(WorldScene scene) {
        var result = new LinkedHashMap<String, EntityRecord>();
        if (scene.entities != null) for (EntityRecord entity : scene.entities) {
            if (entity == null || entity.uuid == null || entity.type == null) continue;
            if (!PASSING_ENTITIES.contains(entity.type.substring(entity.type.indexOf(':') + 1))) result.put(entity.uuid, entity);
        }
        return result;
    }

    /** Whether the other revision recorded the place where {@code owner} saw the entity. */
    private static boolean covered(WorldScene other, WorldScene owner, EntityRecord entity) {
        return RecordedCoverage.known(other, owner.originX + (int) Math.floor(entity.x), owner.originY + (int) Math.floor(entity.y), owner.originZ + (int) Math.floor(entity.z));
    }

    /** Shared numbers for block states of both revisions; 0 is air. */
    private static final class States {
        private final Map<String, Integer> known = new java.util.concurrent.ConcurrentHashMap<>();
        private final Map<String, Integer> lasting = new HashMap<>();
        private volatile String[] blocks = { "minecraft:air" };

        int id(String state) {
            Integer id = known.get(state);
            return id != null ? id : add(state);
        }

        private synchronized int add(String state) {
            String block = BlockStateStrings.blockId(state);
            int id = 0;
            if (!block.equals("minecraft:air") && !block.equals("minecraft:cave_air") && !block.equals("minecraft:void_air")) {
                String key = BlockStateStrings.lasting(state);
                Integer existing = lasting.get(key);
                if (existing == null) {
                    existing = blocks.length;
                    lasting.put(key, existing);
                    String[] next = Arrays.copyOf(blocks, existing + 1); // Only a few hundred states, so growing one by one is fine.
                    next[existing] = block;
                    blocks = next;
                }
                id = existing;
            }
            known.put(state, id);
            return id;
        }

        String block(int id) { return blocks[id]; }
    }
}
