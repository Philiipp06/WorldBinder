package net.worldbinder.export;

import net.minecraft.nbt.*;
import net.worldbinder.export.common.*;
import net.worldbinder.scene.*;
import net.worldbinder.selection.*;
import net.worldbinder.util.Lang;
import net.worldbinder.version.TargetMinecraftVersion;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/**
 * Format-independent contents of one schematic area: target-mapped block states, converted block entities with their
 * received inventories, relocated entities and the shared limitation warnings. Sponge and Litematica exports serialize
 * the same content, so both formats keep identical safety rules (no unreceived positions, filters, container data).
 */
final class SchematicContent {
    final WorldScene original;
    final WorldScene scene;
    final CaptureBounds bounds;
    final int dataVersion;
    /** Target block state per relative X/Z/Y index ({@code x + z*width + y*width*length}); null means air. */
    final String[] states;
    /** Converted block entities, keyed by relative index; data without id and position. */
    final Map<Integer, BlockEntity> blockEntities = new LinkedHashMap<>();
    /** Entities with relative {@code Pos}, without UUIDs. */
    final List<CompoundTag> entities = new ArrayList<>();
    final List<String> warnings = new ArrayList<>();
    long unknownContainers;

    record BlockEntity(int x, int y, int z, String id, CompoundTag data) {}

    private SchematicContent(WorldScene original, WorldScene scene, CaptureBounds bounds, int dataVersion) {
        this.original = original;
        this.scene = scene;
        this.bounds = bounds;
        this.dataVersion = dataVersion;
        this.states = new String[Math.toIntExact(bounds.volume())];
    }

    /** Checks the target and the received coverage, then converts the cropped and filtered area. */
    static SchematicContent collect(WorldScene original, CaptureBounds bounds, Path target, int maxSide) throws IOException {
        if (Files.exists(target) || Files.exists(target.resolveSibling(target.getFileName() + ".txt")))
            throw new net.worldbinder.validation.FindingIOException(net.worldbinder.validation.Finding.of("worldbinder.schematic.exists", target));
        long unknown = bounds.volume() - RecordedCoverage.knownVolume(original, bounds);
        if (unknown > 0)
            throw new net.worldbinder.validation.FindingIOException(net.worldbinder.validation.Finding.of("worldbinder.schematic.incomplete", unknown));
        if (bounds.volume() > SpongeSchematicExporter.MAX_BLOCKS || bounds.width() > maxSide || bounds.height() > maxSide || bounds.length() > maxSide)
            throw new net.worldbinder.validation.FindingIOException(net.worldbinder.validation.Finding.of("worldbinder.schematic.too_large", SpongeSchematicExporter.MAX_BLOCKS));
        WorldScene scene = ExportFiltering.apply(AreaExport.crop(original, bounds));
        int version = TargetMinecraftVersion.resolve(scene.targetMinecraftVersion).effectiveDataVersion();
        SchematicContent content = new SchematicContent(original, scene, bounds, version);
        content.convert();
        return content;
    }

    int index(int x, int y, int z) {
        return x + z * bounds.width() + y * bounds.width() * bounds.length();
    }

    private void convert() throws IOException {
        for (var block : scene.blocks) {
            String mapped = ExportCompatibility.state(scene, block.state);
            int index = index(block.x, block.y, block.z);
            states[index] = mapped;
            if (!block.hasBlockEntity || block.blockEntityNbt == null
                    || !BlockEntityDataConverter.compatible(ExportCompatibility.id(block.state), ExportCompatibility.id(mapped), dataVersion)) continue;
            try {
                var data = BlockEntityDataConverter.convert(TagParser.parseCompoundFully(block.blockEntityNbt), dataVersion);
                String id = data.getString("id").orElse(ExportCompatibility.id(mapped));
                data.remove("id"); data.remove("x"); data.remove("y"); data.remove("z"); data.remove("keepPacked");
                var contents = scene.containers.get(ContainerRecord.blockKey(bounds.minX() + block.x, bounds.minY() + block.y, bounds.minZ() + block.z));
                if (contents != null && contents.type.equals(ExportCompatibility.id(block.state))) {
                    data.put("Items", ItemDataConverter.items(contents, dataVersion, data.getList("Items").orElseGet(ListTag::new)));
                    data.remove("LootTable"); data.remove("LootTableSeed");
                }
                ItemDataConverter.inventoryLists(data, dataVersion);
                blockEntities.put(index, new BlockEntity(block.x, block.y, block.z, id, data));
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException exception) {
                throw new net.worldbinder.validation.FindingIOException(net.worldbinder.validation.Finding.of("worldbinder.schematic.bad_nbt", block.x, block.y, block.z), exception);
            }
        }
        for (var entity : scene.entities) {
            var data = WorldExportEngine.normalizedEntityNbt(scene, entity);
            if (data == null) continue;
            relocate(data, bounds);
            if (!data.contains("id")) data.putString("id", entity.type);
            ListTag pos = new ListTag();
            pos.add(DoubleTag.valueOf(entity.x)); pos.add(DoubleTag.valueOf(entity.y)); pos.add(DoubleTag.valueOf(entity.z));
            data.put("Pos", pos);
            entities.add(data);
        }
        if (!scene.mapIds.isEmpty()) warnings.add(Lang.string("worldbinder.schematic.maps", scene.mapIds.size()));
        if (scene.blocks.stream().anyMatch(b -> b.hasBlockEntity && b.blockEntityNbt == null)) warnings.add(Lang.string("worldbinder.schematic.block_entities_missing"));
        unknownContainers = scene.blocks.stream().filter(b -> net.worldbinder.validation.ExportValidator.isContainer(ExportCompatibility.id(b.state))
                        && !scene.containers.containsKey(ContainerRecord.blockKey(scene.originX + b.x, scene.originY + b.y, scene.originZ + b.z))).count()
                + scene.entities.stream().filter(e -> net.worldbinder.validation.ExportValidator.isContainer(e.type) && !scene.containers.containsKey(ContainerRecord.entityKey(e.uuid))).count();
        if (unknownContainers > 0) warnings.add(Lang.string("worldbinder.schematic.unknown_containers", unknownContainers));
    }

    /**
     * Writes {@code root} gzip-compressed next to {@code target}, verifies the read-back and moves file and report in
     * place without replacing anything that appeared meanwhile.
     */
    static void writeAtomically(CompoundTag root, Path target, String report) throws IOException {
        Files.createDirectories(target.toAbsolutePath().getParent());
        Path temp = target.resolveSibling(target.getFileName() + ".tmp-" + UUID.randomUUID());
        NbtIo.writeCompressed(root, temp);
        var read = NbtIo.readCompressed(temp, NbtAccounter.unlimitedHeap());
        if (!root.equals(read)) throw new net.worldbinder.validation.FindingIOException(net.worldbinder.validation.Finding.of("worldbinder.schematic.readback_failed"));
        Files.writeString(temp.resolveSibling(temp.getFileName() + ".txt"), report);
        Files.move(temp, target); // No REPLACE_EXISTING: a racing export must not overwrite a complete file.
        Files.move(temp.resolveSibling(temp.getFileName() + ".txt"), target.resolveSibling(target.getFileName() + ".txt"));
    }

    static void relocate(CompoundTag data, CaptureBounds bounds) {
        data.remove("UUID"); data.remove("UUIDMost"); data.remove("UUIDLeast");
        if (data.get("Pos") instanceof ListTag pos && pos.size() == 3) {
            var moved = new ListTag();
            moved.add(DoubleTag.valueOf(pos.getDouble(0).orElseThrow() - bounds.minX()));
            moved.add(DoubleTag.valueOf(pos.getDouble(1).orElseThrow() - bounds.minY()));
            moved.add(DoubleTag.valueOf(pos.getDouble(2).orElseThrow() - bounds.minZ()));
            data.put("Pos", moved);
        }
        int[] anchor = data.getIntArray("block_pos").orElse(null);
        if (anchor != null && anchor.length == 3) data.putIntArray("block_pos", new int[]{anchor[0] - bounds.minX(), anchor[1] - bounds.minY(), anchor[2] - bounds.minZ()});
        for (var entry : Map.of("TileX", bounds.minX(), "TileY", bounds.minY(), "TileZ", bounds.minZ()).entrySet())
            if (data.getInt(entry.getKey()).isPresent()) data.putInt(entry.getKey(), data.getInt(entry.getKey()).orElseThrow() - entry.getValue());
        if (data.get("Passengers") instanceof ListTag list) for (var child : list) if (child instanceof CompoundTag passenger) relocate(passenger, bounds);
    }
}
