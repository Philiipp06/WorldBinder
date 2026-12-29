package net.worldbinder.scene;

import net.worldbinder.WorldBinder;
import java.util.*;

/** Archive operations do not depend on an active server connection. */
public final class ProjectData {
    private ProjectData() {}

    public static WorldScene metadataCopy(WorldScene source) {
        // Copy new metadata here as well: explicit field-by-field copies used to silently drop additions.
        var json = new com.google.gson.JsonObject();
        Set<String> payloads = Set.of("blocks", "entities", "chunkSnapshots", "pendingChunks", "dimensions");
        try {
            for (var field : WorldScene.class.getFields()) {
                if (!payloads.contains(field.getName())&&!java.lang.reflect.Modifier.isTransient(field.getModifiers())) json.add(field.getName(), WorldBinder.GSON.toJsonTree(field.get(source)));
            }
        } catch (IllegalAccessException exception) { throw new IllegalStateException(exception); }
        WorldScene copy=WorldBinder.GSON.fromJson(json, WorldScene.class);copy.resourcePackSource=source.resourcePackSource;
        copy.dimensions=new LinkedHashMap<>(source.dimensions==null?Map.of():source.dimensions);
        copy.exportNotices=new ArrayList<>(source.exportNotices==null?List.of():source.exportNotices);
        return copy;
    }

    public static long chunkKey(int x, int z) { return (x & 0xffffffffL) | ((long) z << 32); }
    public static long chunkKey(WorldScene scene, BlockRecord block) {
        return chunkKey((scene.originX + block.x) >> 4, (scene.originZ + block.z) >> 4);
    }

    /** Replace only a successfully captured vertical range; absence inside that range represents air. */
    public static List<BlockRecord> mergeChunk(WorldScene scene, List<BlockRecord> previous,
                                               List<BlockRecord> current, ChunkSnapshot snapshot) {
        BlockList incoming = unique(BlockList.of(current));
        if (previous.isEmpty()) return incoming;
        int[][] ranges = snapshot.replacementRanges == null ? new int[0][] : snapshot.replacementRanges.stream().filter(r -> r.length == 2).toArray(int[][]::new);
        var box = snapshot.captureBox == null ? null : net.worldbinder.selection.CaptureBounds.from(snapshot.captureBox);
        var taken = new Positions(incoming);
        BlockList result = new BlockList();
        // Only earlier blocks with their own data can add something to a newly received block.
        Map<Long, BlockRecord> oldData = new HashMap<>();
        for (var segment : BlockList.segments(previous)) {
            if (segment.hasNbt()) for (int i = segment.nextBlockEntity(0); i >= 0; i = segment.nextBlockEntity(i + 1))
                if (segment.nbt(i) != null) oldData.put(position(segment.x(i), segment.y(i), segment.z(i)), segment.record(i));
            if (box == null && replaced(ranges, snapshot, scene.originY + segment.minY(), scene.originY + segment.maxY())) continue;
            for (int i = 0; i < segment.size(); i++) {
                int x = segment.x(i), y = segment.y(i), z = segment.z(i), absoluteY = scene.originY + y;
                boolean replaced = box != null ? box.contains(scene.originX + x, absoluteY, scene.originZ + z) : replaced(ranges, snapshot, absoluteY, absoluteY);
                if (!replaced && !taken.contains(x, y, z)) result.copy(segment, i);
            }
        }
        for (var segment : incoming.segments()) {
            if (!segment.hasBlockEntities() && !segment.hasNbt() || oldData.isEmpty()) { result.addSegment(segment); continue; }
            for (int i = 0; i < segment.size(); i++) {
                BlockRecord before = segment.hasBlockEntity(i) || segment.nbt(i) != null ? oldData.get(position(segment.x(i), segment.y(i), segment.z(i))) : null;
                if (before == null) result.copy(segment, i); else result.add(mergeBlockEntity(segment.record(i), before));
            }
        }
        return result;
    }

    /** True when one captured range covers {@code minY..maxY} completely. */
    private static boolean replaced(int[][] ranges, ChunkSnapshot snapshot, int minY, int maxY) {
        if (snapshot.captureMinY != Integer.MIN_VALUE && minY >= snapshot.captureMinY && maxY <= snapshot.captureMaxY) return true;
        for (int[] range : ranges) if (minY >= range[0] && maxY <= range[1]) return true;
        return false;
    }

    private static BlockRecord mergeBlockEntity(BlockRecord block, BlockRecord before) {
        if (!sameBlockType(block, before) || before.blockEntityNbt.isBlank()) return block;
        // Unavailable block entity payload must never erase an older payload for the same block.
        if (block.hasBlockEntity && (block.blockEntityNbt == null || block.blockEntityNbt.isBlank())) block.blockEntityNbt = before.blockEntityNbt;
        if (block.blockEntityNbt == null) return block;
        try {
            var prior = net.minecraft.nbt.TagParser.parseCompoundFully(before.blockEntityNbt).copy();
            var currentNbt = net.minecraft.nbt.TagParser.parseCompoundFully(block.blockEntityNbt).copy();
            // Client block entity defaults are not an authoritative menu inventory update.
            if (prior.get("Items") != null) currentNbt.put("Items", prior.get("Items").copy());
            block.blockEntityNbt = prior.merge(currentNbt).toString();
            return block;
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException exception) { throw new net.worldbinder.validation.FindingException(net.worldbinder.validation.Finding.of("worldbinder.error.invalid_archived_block_entity"), exception); }
    }

    /** The last record wins when a position was staged twice. */
    private static BlockList unique(BlockList blocks) {
        var seen = new Positions();
        int duplicates = 0;
        for (var segment : blocks.segments()) for (int i = 0; i < segment.size(); i++) if (!seen.add(segment.x(i), segment.y(i), segment.z(i))) duplicates++;
        if (duplicates == 0) return blocks;
        Map<Long, BlockRecord> result = new LinkedHashMap<>();
        for (BlockRecord block : blocks) result.put(position(block.x, block.y, block.z), block);
        return new BlockList(result.values());
    }

    /** Set of block positions, stored as bits per 16×16×16 cell. */
    private static final class Positions {
        private final Map<Long, long[]> cells = new HashMap<>();
        private long lastKey; private long[] last;
        private Positions() {}
        private Positions(BlockList blocks) { for (var segment : blocks.segments()) for (int i = 0; i < segment.size(); i++) add(segment.x(i), segment.y(i), segment.z(i)); }
        private boolean add(int x, int y, int z) {
            long key = position(x >> 4, y >> 4, z >> 4);
            if (last == null || key != lastKey) { last = cells.computeIfAbsent(key, k -> new long[64]); lastKey = key; }
            int bit = (y & 15) << 8 | (z & 15) << 4 | x & 15; long mask = 1L << bit;
            if ((last[bit >> 6] & mask) != 0) return false;
            last[bit >> 6] |= mask; return true;
        }
        private boolean contains(int x, int y, int z) {
            long[] cell = cells.get(position(x >> 4, y >> 4, z >> 4));
            int bit = (y & 15) << 8 | (z & 15) << 4 | x & 15;
            return cell != null && (cell[bit >> 6] & 1L << bit) != 0;
        }
    }

    /** 26 bits x and z, 12 bits y, like the game's own packed positions. */
    private static long position(int x, int y, int z) { return (x & 0x3ffffffL) << 38 | (z & 0x3ffffffL) << 12 | y & 0xfffL; }

    private static boolean sameBlockType(BlockRecord a, BlockRecord b) {
        return net.worldbinder.export.common.ExportCompatibility.id(a.state).equals(net.worldbinder.export.common.ExportCompatibility.id(b.state));
    }

    public static void discoverMapIds(WorldScene scene) {
        if(scene.dimensions!=null)scene.dimensions.values().forEach(ProjectData::discoverMapIds);
        for (var segment : BlockList.segments(scene.blocks)) for (int i = segment.nextBlockEntity(0); i >= 0; i = segment.nextBlockEntity(i + 1)) observeMaps(scene, segment.nbt(i));
        for (EntityRecord entity : scene.entities) observeMaps(scene, entity.fullNbt);
        for (ContainerRecord container : scene.containers.values()) for (String item : container.items) observeMaps(scene, item);
        for (TradeRecord trade : scene.trades.values()) observeMaps(scene, trade.offers);
        if (scene.player != null) { observeMaps(scene, scene.player.nbt); if (scene.player.enderChest != null)
            for (String item : scene.player.enderChest.items) observeMaps(scene, item); }
    }
    private static void observeMaps(WorldScene scene, String snbt) {
        if (snbt == null || !snbt.contains("map")) return;
        try { observeMaps(scene, net.minecraft.nbt.TagParser.parseCompoundFully(snbt)); }
        catch (com.mojang.brigadier.exceptions.CommandSyntaxException exception) { throw new net.worldbinder.validation.FindingException(net.worldbinder.validation.Finding.of("worldbinder.error.cannot_inspect_captured_item_data"), exception); }
    }
    private static void observeMaps(WorldScene scene, net.minecraft.nbt.Tag tag) {
        if (tag instanceof net.minecraft.nbt.CompoundTag compound) {
            if (compound.get("components") instanceof net.minecraft.nbt.CompoundTag components) {
                Integer id = components.getInt("minecraft:map_id").orElse(null);
                if (id != null && !scene.mapIds.contains(id)) scene.mapIds.add(id);
            }
            if (compound.getString("id").orElse("").equals("minecraft:filled_map") && compound.get("tag") instanceof net.minecraft.nbt.CompoundTag legacy) {
                Integer id = legacy.getInt("map").orElse(null); if (id != null && !scene.mapIds.contains(id)) scene.mapIds.add(id);
            }
            for (String key : compound.keySet()) observeMaps(scene,compound.get(key));
        } else if (tag instanceof net.minecraft.nbt.ListTag list) for (var entry : list) observeMaps(scene,entry);
    }

    public static void normalize(WorldScene scene, boolean legacy) {
        if (scene == null) throw new net.worldbinder.validation.FindingException(net.worldbinder.validation.Finding.of("worldbinder.error.archive_contains_no_world"));
        if (scene.formatVersion > WorldScene.FORMAT) throw new net.worldbinder.validation.FindingException(net.worldbinder.validation.Finding.of("worldbinder.error.archive_requires_a_newer_worldbinder_version"));
        if (scene.storageNotes == null) scene.storageNotes = new ArrayList<>();
        if (legacy) {
            scene.worldIdentity = null;
            scene.storageNotes.add(net.worldbinder.util.Lang.stored("worldbinder.project.legacy_missing"));
        }
        if (scene.exportSettings == null) scene.exportSettings = new ExportSettings();
        if(scene.exportSettings.filters==null)scene.exportSettings.filters=new ExportFilterSettings();
        if(scene.exportSettings.filters.entityIds==null)scene.exportSettings.filters.entityIds=new LinkedHashSet<>();
        if(scene.exportSettings.filters.blockIds==null)scene.exportSettings.filters.blockIds=new LinkedHashSet<>();
        if (scene.exportSettings.generation == null) scene.exportSettings.generation = ExportSettings.Generation.VOID;
        if (scene.exportSettings.replacements == null) scene.exportSettings.replacements = new LinkedHashMap<>();
        if (scene.exportSettings.seed == null) scene.exportSettings.seed = "";
        if (scene.containers == null) scene.containers = new LinkedHashMap<>();
        if (scene.trades == null) scene.trades = new LinkedHashMap<>();
        scene.trades.values().removeIf(trade -> trade == null || trade.type == null || trade.offers == null);
        if (scene.worldBorder != null && !scene.worldBorder.valid()) scene.worldBorder = null;
        if (scene.seenPlayers == null) scene.seenPlayers = new LinkedHashMap<>();
        if(scene.captureSettings==null)scene.captureSettings=new CaptureSettings();
        scene.captureSettings.normalize();
        if(scene.formatVersion<4)scene.captureSettings.multiDimension=false;
        if(scene.dimensions==null)scene.dimensions=new LinkedHashMap<>();
        if(scene.recordedChunkChanges==null)scene.recordedChunkChanges=new LinkedHashMap<>();
        ProjectDimensions.validateChildren(scene);
        scene.containers.values().forEach(ContainerMerging::validate);
        if (scene.maps == null) scene.maps = new LinkedHashMap<>();
        if (scene.pendingChunks == null) scene.pendingChunks = new LinkedHashMap<>();
        if (scene.chunkSnapshots == null) scene.chunkSnapshots = new LinkedHashMap<>();
        scene.blocks = BlockList.of(scene.blocks);
        if (scene.entities == null) scene.entities = new ArrayList<>();
        if (scene.mapIds == null) scene.mapIds = new ArrayList<>();
        for (CapturedMap map : scene.maps.values()) {
            if (map == null || map.colors == null || map.colors.length != 16384 || map.received == null || map.received.length != 16384)
                throw new net.worldbinder.validation.FindingException(net.worldbinder.validation.Finding.of("worldbinder.error.invalid_map_image_or_coverage_in_archive"));
        }
        for (ChunkSnapshot snapshot : scene.chunkSnapshots.values()) {
            if (snapshot.sections == null) snapshot.sections = new LinkedHashMap<>();
            if (legacy) { snapshot.hasBiomeData = false; snapshot.lightEstimated = true; }
        }
        scene.formatVersion = WorldScene.FORMAT;
    }
}
