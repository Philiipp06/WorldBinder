package net.worldbinder.capture;

import net.minecraft.world.level.ChunkPos;
import net.worldbinder.WorldBinder;
import net.worldbinder.scene.*;
import net.worldbinder.storage.BlockRecordChunkCache;
import java.util.*;
import java.util.function.LongPredicate;

final class CaptureSceneSnapshotFactory {
    /** Share of the preparation spent on reading chunks; the rest combines them with the earlier revision. */
    private static final double READING = 0.6;

    private CaptureSceneSnapshotFactory() {}

    static WorldScene copyForStorage(WorldScene source, boolean completedOnly, BlockRecordChunkCache cache,
            Map<Long, List<BlockRecord>> staged, Map<Long, List<BlockRecord>> hot,
            Map<Long, Map<String, EntityRecord>> hotEntities, LongPredicate exportable) {
        return copyForStorage(source, cache, hot, hotEntities, null);
    }

    static WorldScene copyForStorage(WorldScene source, BlockRecordChunkCache cache, Map<Long, List<BlockRecord>> hot,
            Map<Long, Map<String, EntityRecord>> hotEntities, java.util.function.DoubleConsumer progress) {
        Map<Long, List<BlockRecord>> committed = new LinkedHashMap<>();
        if (cache != null) {
            int total = Math.max(1, source.chunkSnapshots.size());
            try { committed = cache.readAll(progress == null ? null : read -> progress.accept(Math.min(1, read / (double) total) * READING)); }
            catch (java.io.IOException e) { throw new IllegalStateException(e.getMessage(), e); }
            cache.verifyHealthy();
        }
        return copyFromCommitted(source,committed,hot,hotEntities,progress);
    }

    static WorldScene copyFromCommitted(WorldScene source,Map<Long,List<BlockRecord>> cached,
            Map<Long,List<BlockRecord>> hot,Map<Long,Map<String,EntityRecord>> hotEntities) {
        return copyFromCommitted(source,cached,hot,hotEntities,null);
    }

    private static WorldScene copyFromCommitted(WorldScene source,Map<Long,List<BlockRecord>> cached,
            Map<Long,List<BlockRecord>> hot,Map<Long,Map<String,EntityRecord>> hotEntities,java.util.function.DoubleConsumer progress) {
        WorldScene copy = ProjectData.metadataCopy(source);
        Map<Long, List<BlockRecord>> chunks = new LinkedHashMap<>(BlockList.of(source.blocks).byChunk(source.originX, source.originZ));
        Map<Long,List<BlockRecord>> committed=new LinkedHashMap<>(cached);
        committed.putAll(hot);
        record Merge(long key, List<BlockRecord> previous, List<BlockRecord> current, ChunkSnapshot snapshot) {}
        List<Merge> merges = new ArrayList<>();
        for (var entry : committed.entrySet()) {
            long key = entry.getKey();
            ChunkSnapshot snapshot = source.chunkSnapshots.get(ChunkPos.getX(key) + "," + ChunkPos.getZ(key));
            if (snapshot != null && snapshot.isDone()) merges.add(new Merge(key, chunks.getOrDefault(key, List.of()), entry.getValue(), snapshot));
        }
        int[] merged = {0};
        try {
            net.worldbinder.util.BackgroundWork.ordered(merges, merge -> Map.entry(merge.key, ProjectData.mergeChunk(source, merge.previous, merge.current, merge.snapshot)), entry -> {
                chunks.put(entry.getKey(), entry.getValue());
                if (progress != null) progress.accept(READING + (1 - READING) * ++merged[0] / merges.size());
            });
        } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
        copy.blocks = new BlockList();
        chunks.values().forEach(copy.blocks::addAll);
        // Entities are updated by UUID, not appended repeatedly on every resume.
        Map<String, EntityRecord> entities = new LinkedHashMap<>();
        for (EntityRecord entity : source.entities) if (entity != null) entities.put(entity.uuid, entity);
        for (var group : hotEntities.entrySet()) {
            if (source.chunkSnapshots.containsKey(ChunkPos.getX(group.getKey()) + "," + ChunkPos.getZ(group.getKey())))
                for (EntityRecord entity : group.getValue().values()) {
                    EntityRecord before = entities.get(entity.uuid);
                    if (before == null || entity.fullNbt != null && !entity.fullNbt.isBlank()) entities.put(entity.uuid, entity);
                }
        }
        copy.entities = new ArrayList<>(entities.values());
        copy.chunkSnapshots = new LinkedHashMap<>();
        for (var entry : source.chunkSnapshots.entrySet()) {
            ChunkSnapshot snapshot = entry.getValue();
            // The committed snapshot remains exportable even while its next revision is being scanned.
            if (snapshot != null)
                copy.chunkSnapshots.put(entry.getKey(), snapshot.copy());
        }
        copy.pendingChunks = source.pendingChunks == null ? new LinkedHashMap<>()
                : new LinkedHashMap<>(source.pendingChunks);
        // Unknown or partial staged scans never enter an exported chunk.
        copy.chunkCacheFolder = null;
        copy.updatedAt = java.time.Instant.now().toString();
        return copy;
    }
}
