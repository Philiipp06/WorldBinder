package net.worldbinder.capture;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.worldbinder.scene.ChunkSnapshot;
import net.worldbinder.scene.WorldScene;

/**
 * Finds captured chunks whose blocks changed afterwards. Block changes in loaded chunks are seen directly;
 * chunks that were out of view are compared by fingerprint once they are loaded again. The mark itself lives on
 * the committed {@link ChunkSnapshot}, so a new capture of the chunk clears it and a saved project keeps it.
 */
final class StaleChunks {
    /** A chunk is recorded again once building pauses, and a redstone clock cannot keep the scanner busy. */
    static final long QUIET_MILLIS = 4_000L;
    static final long RESCAN_INTERVAL_MILLIS = 30_000L;
    private static final int CHECKS_PER_TICK = 4;
    private static final Set<String> TRANSIENT = net.worldbinder.util.BlockStateStrings.PASSING_PROPERTIES;
    private static int[] canonicalIds = new int[0];

    private final Map<Long, Long> changed = new HashMap<>();
    private final ArrayDeque<Long> checks = new ArrayDeque<>();
    private final Set<Long> checkKeys = new HashSet<>();
    private boolean requested;

    void clear() {
        changed.clear();
        checks.clear();
        checkKeys.clear();
        requested = false;
    }

    /** Marks the committed and the running capture of a chunk. Returns true when the mark is new. */
    boolean mark(WorldScene scene, ChunkSnapshot live, int x, int z, long now) {
        ChunkSnapshot committed = scene.chunkSnapshots.get(x + "," + z);
        if (committed == null && live == null) return false;
        changed.put(net.minecraft.world.level.ChunkPos.pack(x, z), now);
        boolean added = committed != null && committed.staleSinceMillis == 0L;
        if (added) committed.staleSinceMillis = now;
        if (live != null && live != committed && live.staleSinceMillis == 0L) live.staleSinceMillis = now;
        return added;
    }

    /** Compares a chunk that was just received with what was recorded. */
    void check(long key) {
        if (checkKeys.add(key)) checks.addLast(key);
    }

    /** Drains the pending comparisons; returns true when a chunk turned out to be outdated. */
    boolean check(WorldScene scene, java.util.function.LongFunction<LevelChunk> loaded, long now) {
        boolean added = false;
        for (int i = 0; i < CHECKS_PER_TICK && !checks.isEmpty(); i++) {
            long key = checks.removeFirst();
            checkKeys.remove(key);
            int x = net.minecraft.world.level.ChunkPos.getX(key), z = net.minecraft.world.level.ChunkPos.getZ(key);
            ChunkSnapshot snapshot = scene.chunkSnapshots.get(x + "," + z);
            LevelChunk chunk = snapshot == null || !snapshot.isDone() ? null : loaded.apply(key);
            if (chunk == null) continue;
            if (snapshot.staleSinceMillis != 0L) changed.putIfAbsent(key, 0L);
            else if (differs(snapshot.fingerprint, fingerprint(chunk))) added |= mark(scene, null, x, z, now);
        }
        return added;
    }

    /** Rescans every outdated loaded chunk once, without waiting for a quiet moment. */
    void requestRescan() { requested = true; }

    /** Next chunk to record again, or null. */
    Long nextRescan(WorldScene scene, boolean automatic, java.util.function.LongPredicate loaded, long now) {
        for (Iterator<Map.Entry<Long, Long>> entries = changed.entrySet().iterator(); entries.hasNext(); ) {
            var entry = entries.next();
            long key = entry.getKey();
            ChunkSnapshot snapshot = scene.chunkSnapshots.get(net.minecraft.world.level.ChunkPos.getX(key) + "," + net.minecraft.world.level.ChunkPos.getZ(key));
            if (snapshot == null || snapshot.staleSinceMillis == 0L || !loaded.test(key)) {
                entries.remove(); // Recorded meanwhile, or out of view: compared again when it returns.
                continue;
            }
            if (requested || automatic && now - entry.getValue() >= QUIET_MILLIS && now - snapshot.lastScannedAtMillis >= RESCAN_INTERVAL_MILLIS) {
                entries.remove();
                return key;
            }
        }
        requested = false;
        return null;
    }

    static int count(WorldScene scene) {
        int count = 0;
        if (scene != null) for (ChunkSnapshot snapshot : scene.chunkSnapshots.values()) if (snapshot != null && snapshot.isStale()) count++;
        return count;
    }

    static boolean significant(BlockState before, BlockState after) {
        if (before == after || before.isAir() && after.isAir()) return false;
        if (before.getBlock() != after.getBlock()) return true;
        for (Property<?> property : before.getProperties())
            if (!TRANSIENT.contains(property.getName()) && !before.getValue(property).equals(after.getValue(property))) return true;
        return false;
    }

    /** Unknown or foreign fingerprints prove nothing. */
    static boolean differs(String recorded, String current) {
        if (recorded == null || current == null) return false;
        int split = recorded.indexOf('/');
        return split > 0 && current.startsWith(recorded.substring(0, split + 1)) && !recorded.equals(current);
    }

    /** Block content of a loaded chunk. State numbers only compare within one game version and block registry. */
    static String fingerprint(LevelChunk chunk) {
        long hash = 1125899906842597L;
        for (LevelChunkSection section : chunk.getSections()) {
            if (section == null || section.hasOnlyAir()) {
                hash = hash * 31 + 7;
                continue;
            }
            for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++)
                hash = (hash ^ canonicalId(section.getBlockState(x, y, z))) * 0x100000001B3L;
        }
        return SharedConstants.getCurrentVersion().dataVersion().version() + "-" + Block.BLOCK_STATE_REGISTRY.size() + "/" + Long.toHexString(hash);
    }

    private static int canonicalId(BlockState state) {
        int id = Block.BLOCK_STATE_REGISTRY.getId(state);
        if (id < 0) return 0;
        if (canonicalIds.length < Block.BLOCK_STATE_REGISTRY.size()) canonicalIds = new int[Block.BLOCK_STATE_REGISTRY.size()];
        int known = canonicalIds[id];
        if (known == 0) canonicalIds[id] = known = 1 + (state.isAir() ? 0 : Block.BLOCK_STATE_REGISTRY.getId(canonical(state)));
        return known;
    }

    private static BlockState canonical(BlockState state) {
        for (Property<?> property : state.getProperties())
            if (TRANSIENT.contains(property.getName())) state = first(state, property);
        return state;
    }

    private static <T extends Comparable<T>> BlockState first(BlockState state, Property<T> property) {
        return state.setValue(property, property.getPossibleValues().iterator().next());
    }
}
