package net.worldbinder.validation;

import net.minecraft.SharedConstants;
import net.minecraft.nbt.*;
import net.minecraft.world.level.block.state.BlockState;
import net.worldbinder.export.api.ExportContext;
import net.worldbinder.export.api.ExportLayoutSpec;
import net.worldbinder.export.common.*;
import net.worldbinder.export.family.WorldExportModules;
import net.worldbinder.scene.*;
import net.worldbinder.version.*;
import java.nio.file.*;
import java.util.*;

final class WorldReadback {
    private WorldReadback() {}

    static Set<Long> expected(WorldScene scene) {
        Set<Long> keys = new LinkedHashSet<>();
        if (scene == null) return keys;
        keys.addAll(BlockList.of(scene.blocks).chunkKeys(scene.originX, scene.originZ));
        scene.chunkSnapshots.values().stream().filter(s -> s.isDone() || s.verifiedEmpty).forEach(s -> keys.add(ProjectData.chunkKey(s.chunkX, s.chunkZ)));
        return keys;
    }

    static void check(WorldScene scene, Path folder, ExportValidationReport report, Set<Long> expected, Set<Long> relight, Steps steps) {
        var target = TargetMinecraftVersion.resolve(scene.targetMinecraftVersion);
        int version = target.effectiveDataVersion();
        var profile = VersionRegistry.resolve(target);
        try {
            CompoundTag data = read(folder.resolve("level.dat")).getCompound("Data").orElseThrow();
            require(data.getInt("DataVersion").orElse(-1) == version, Finding.of("worldbinder.finding.level_dat_dataversion_does_not_match_target"));
            Path generation = folder.resolve("data/minecraft/world_gen_settings.dat");
            CompoundTag settings = profile.writesWorldGenSettingsFile() ? read(generation).getCompound("data").orElseThrow()
                    : data.getCompound("WorldGenSettings").orElseGet(CompoundTag::new);
            if (version >= 2566) {
                CompoundTag dimensions = settings.getCompound("dimensions").orElseThrow();
                require(dimensions.contains("minecraft:overworld") && dimensions.contains("minecraft:the_nether") && dimensions.contains("minecraft:the_end"), Finding.of("worldbinder.finding.missing_vanilla_dimension_definitions"));
            }
            report.passed.add(Finding.of("worldbinder.finding.level_dat_and_world_generation_nbt_reopened_for_target_value", target.name()));
        } catch (Exception exception) { report.errors.add(Finding.of("worldbinder.finding.world_metadata_value", Finding.detail(exception))); }

        report.expectedChunks = expected.size();
        Set<Long> primary = null;
        Map<Long, BlockList> blocks = BlockList.of(scene.blocks).byChunk(scene.originX, scene.originZ);
        Map<Long,List<EntityRecord>> recordedEntities = new LinkedHashMap<>();
        for (var entity : scene.entities) recordedEntities.computeIfAbsent(entityChunk(scene,entity), k -> new ArrayList<>()).add(entity);
        var palettes = new Palettes(scene, version);
        var layouts = WorldExportModules.forProfile(profile).layouts(new ExportContext(scene,folder,profile));
        ExportLayoutSpec verified = null;
        int copies = 0;
        for (var layout : layouts) {
            boolean first = primary == null;
            if (verified != null && identical(verified, layout)) {
                // Byte for byte the files that were just checked, so decoding them again cannot find anything new.
                if (steps != null) steps.copies(++copies / (double) Math.max(1, layouts.size() - 1));
                continue;
            }
            int before = report.errors.size(), position = copies, total = Math.max(1, expected.size());
            int[] checked = {0};
            Runnable finished = steps == null ? null : () -> {
                if (++checked[0] % 16 != 0 && checked[0] != total) return;
                double ratio = Math.min(1, checked[0] / (double) total);
                if (first) steps.chunks(checked[0], total, ratio); else steps.copies((position + ratio) / Math.max(1, layouts.size() - 1));
            };
            var written = RegionReadback.check(layout.regionFolder(),report.errors,(key,root) -> {
                List<Finding> errors = new ArrayList<>();
                if (expected.contains(key)) try {
                    chunk(scene,root,key,blocks.getOrDefault(key,new BlockList()),version,relight.contains(key),palettes);
                } catch(Exception exception) { errors.add(Finding.of("worldbinder.finding.value_value",layout.label()+" chunk "+(int)key+","+(int)(key>>32),Finding.detail(exception))); }
                if(layout.embedEntitiesInChunks()) checkEntities(scene,key,root.getCompound("Level").orElse(root),recordedEntities,version,layout.label(),false,errors);
                return errors;
            },finished);
            if(first){primary=written;report.chunks=written.size();} else copies++;
            for(long key:expected) if(!written.contains(key)) report.errors.add(Finding.of("worldbinder.finding.value_missing_from_written_regions",layout.label()+" chunk "+(int)key+","+(int)(key>>32)));
            if(layout.writeEntities()) {
                var entities=RegionReadback.check(layout.entityFolder(),report.errors,(key,root) -> {
                    List<Finding> errors=new ArrayList<>();checkEntities(scene,key,root,recordedEntities,version,layout.label(),true,errors);return errors;
                },null);
                report.entityFiles |= !entities.isEmpty();
                for(var entry:recordedEntities.entrySet()) if(!entities.contains(entry.getKey()))
                    checkEntities(scene,entry.getKey(),null,recordedEntities,version,layout.label(),false,report.errors);
            }
            if(layout.writePoi()) {RegionReadback.check(layout.poiFolder(),report.errors,(key,root)->List.of(),null);report.poiFiles|=Files.isDirectory(layout.poiFolder());}
            if (report.errors.size() == before) verified = layout;
        }
        Set<Long> observed = primary == null ? Set.of() : primary;
        report.missingChunks = (int) expected.stream().filter(k -> !observed.contains(k)).count();
        auxiliary(scene, folder, version, report);
        if (report.errors.isEmpty()) report.passed.add(Finding.of("worldbinder.finding.all_expected_chunks_packed_block_biome_arrays_and_exported_auxiliary_files_reopened"));
    }

    /** Reports how far the read-back is; one dimension is only a part of the whole project. */
    interface Steps { void chunks(int done, int total, double ratio); void copies(double ratio); }

    /** True when both layouts have the same structure and every file of {@code copy} has the same bytes. */
    private static boolean identical(ExportLayoutSpec original, ExportLayoutSpec copy) {
        if (original.writeEntities() != copy.writeEntities() || original.writePoi() != copy.writePoi() || original.embedEntitiesInChunks() != copy.embedEntitiesInChunks()) return false;
        try {
            Map<Path, Path> pairs = new LinkedHashMap<>();
            if (!pairs(original.regionFolder(), copy.regionFolder(), pairs)) return false;
            if (copy.writeEntities() && !pairs(original.entityFolder(), copy.entityFolder(), pairs)) return false;
            if (copy.writePoi() && !pairs(original.poiFolder(), copy.poiFolder(), pairs)) return false;
            boolean[] same = {true};
            net.worldbinder.util.BackgroundWork.ordered(pairs.entrySet(), pair -> Files.mismatch(pair.getKey(), pair.getValue()) == -1, equal -> same[0] &= equal);
            return same[0];
        } catch (java.io.IOException unreadable) { return false; }
    }

    private static boolean pairs(Path original, Path copy, Map<Path, Path> pairs) throws java.io.IOException {
        if (original == null || copy == null) return original == copy;
        if (!Files.isDirectory(original) || !Files.isDirectory(copy)) return Files.isDirectory(original) == Files.isDirectory(copy);
        Set<Path> names = new HashSet<>();
        try (var files = Files.list(original)) { files.forEach(file -> { names.add(file.getFileName()); pairs.put(file, copy.resolve(file.getFileName())); }); }
        try (var files = Files.list(copy)) { return files.map(Path::getFileName).collect(java.util.stream.Collectors.toSet()).equals(names); }
    }

    /** Palette work that repeats in every chunk: wanted target states and entries that were already decoded once. */
    private static final class Palettes {
        private final WorldScene scene; private final int version;
        private final boolean current;
        private final Map<String, Tag> wanted = new java.util.concurrent.ConcurrentHashMap<>();
        private final Set<Tag> readable = java.util.concurrent.ConcurrentHashMap.newKeySet();
        private Palettes(WorldScene scene, int version) { this.scene = scene; this.version = version; current = version == SharedConstants.getCurrentVersion().dataVersion().version(); }
        private Tag wanted(String state) { return wanted.computeIfAbsent(state, raw -> WorldExportEngine.paletteEntry(ExportCompatibility.state(scene, raw, version), version)); }
        private void check(Tag entry) {
            if (readable.contains(entry)) return;
            String id = paletteId(entry, version);
            require(id.contains(":"), Finding.of("worldbinder.finding.invalid_block_identifier"));
            TargetBlockRegistry.checkEntry(entry, version);
            if (current && id.startsWith("minecraft:"))
                require(BlockState.CODEC.parse(NbtOps.INSTANCE, entry).result().isPresent(), Finding.of("worldbinder.finding.game_cannot_decode_palette_entry_value", entry));
            readable.add(entry);
        }
    }

    private static void chunk(WorldScene scene, CompoundTag root, long key, BlockList expected, int version, boolean relight, Palettes known) {
        require(root.getInt("DataVersion").orElse(-1) == version, Finding.of("worldbinder.finding.chunk_dataversion_does_not_match_target"));
        CompoundTag chunk = version < 2860 ? root.getCompound("Level").orElseThrow() : root;
        String statusKey=WorldExportEngine.chunkStatusKey(version);
        require(chunk.getString(statusKey).orElse("").equals(WorldExportEngine.chunkStatus(version)),Finding.of("worldbinder.finding.chunk_status_mismatch",chunk.getString(statusKey).orElse("?"),WorldExportEngine.chunkStatus(version)));
        if (relight) require(!chunk.getBoolean("isLightOn").orElse(false), Finding.of("worldbinder.finding.converted_chunk_incorrectly_claims_valid_original_light"));
        // 1.13 does not relight loaded full chunks, so converted chunks must carry WorldBinder's computed light.
        if(relight&&version<1952){
            require(chunk.getBoolean("LightPopulated").orElse(false),Finding.of("worldbinder.finding.legacy_converted_chunk_without_computed_light"));
            for(Tag raw:chunk.getList("Sections").orElseThrow())if(raw instanceof CompoundTag section)
                require(section.getByteArray("SkyLight").map(a->a.length==2048).orElse(false)&&section.getByteArray("BlockLight").map(a->a.length==2048).orElse(false),Finding.of("worldbinder.finding.legacy_converted_chunk_without_computed_light"));
        }
        require(chunk.getInt("xPos").orElse(Integer.MIN_VALUE) == (int) key && chunk.getInt("zPos").orElse(Integer.MIN_VALUE) == (int)(key >> 32), Finding.of("worldbinder.finding.incorrect_chunk_coordinates"));
        ListTag sections = chunk.getList(version < 2860 ? "Sections" : "sections").orElseThrow();
        Map<Integer, ListTag> palettes = new HashMap<>(); Map<Integer, int[]> indices = new HashMap<>();
        ChunkSnapshot snapshot = scene.chunkSnapshots.get((int) key + "," + (int)(key >> 32));
        for (Tag raw : sections) {
            require(raw instanceof CompoundTag, Finding.of("worldbinder.finding.non_compound_section")); CompoundTag section = (CompoundTag) raw;
            int y = section.getByte("Y").orElseThrow();
            require(!palettes.containsKey(y), Finding.of("worldbinder.finding.duplicate_section_value", y));
            if (version < 2860) require(y >= 0 && y <= 15, Finding.of("worldbinder.finding.section_outside_legacy_height"));
            CompoundTag states = version < 2860 ? section : section.getCompound("block_states").orElseThrow();
            ListTag palette = states.getList(version < 2860 ? "Palette" : "palette").orElseThrow();
            require(!palette.isEmpty() && palette.size() <= 4096, Finding.of("worldbinder.finding.invalid_block_palette_size"));
            for (Tag entry : palette) known.check(entry);
            int[] values = packed(states, version < 2860 ? "BlockStates" : "data", palette.size(), 4096, 4, version < 2529);
            palettes.put(y, palette); indices.put(y, values);
            var original = snapshot == null ? null : snapshot.sections.get(y);
            for (String layer : List.of("BlockLight", "SkyLight")) if (section.contains(layer))
                require(section.getByteArray(layer).orElseThrow().length == 2048, Finding.of("worldbinder.finding.invalid_value_length_at_section_value", layer, y));
            if (relight) {
                // Before 1.14 the computed light is required (checked per chunk); later versions relight themselves.
                if(version>=1952)require(!section.contains("BlockLight") && !section.contains("SkyLight"), Finding.of("worldbinder.finding.stale_original_light_retained_after_conversion_at_section_value", y));
            }
            else {
                if (original != null && original.hasBlockLight()) require(Arrays.equals(original.blockLight, section.getByteArray("BlockLight").orElse(null)), Finding.of("worldbinder.finding.block_light_changed_at_section_value", y));
                if (original != null && original.hasSkyLight()) require(Arrays.equals(original.skyLight, section.getByteArray("SkyLight").orElse(null)), Finding.of("worldbinder.finding.sky_light_changed_at_section_value", y));
            }
            if (version >= 2860) {
                boolean perBlock = version >= WorldExportEngine.PER_BLOCK_BIOME_VERSION;
                // 26.4+ keeps the 4×4×4 cells in noise_biomes and one biome per block in biomes.
                CompoundTag cells = section.getCompound(perBlock ? "noise_biomes" : "biomes").orElseThrow();
                ListTag biomePalette = cells.getList("palette").orElseThrow();
                require(!biomePalette.isEmpty(), Finding.of("worldbinder.finding.empty_biome_palette"));
                int[] biomeIndices = packed(cells, "data", biomePalette.size(), 64, 1, false);
                if (original != null && original.hasBiomes())
                    biomes(biomePalette, biomeIndices, original.biomes, i -> i, version, y);
                if (perBlock) {
                    CompoundTag fine = section.getCompound("biomes").orElseThrow();
                    ListTag finePalette = fine.getList("palette").orElseThrow();
                    require(!finePalette.isEmpty(), Finding.of("worldbinder.finding.empty_biome_palette"));
                    int[] fineIndices = packed(fine, "data", finePalette.size(), 4096, 1, false);
                    if (original != null && (original.hasFineBiomes() || original.hasBiomes())) {
                        if (original.hasFineBiomes()) biomes(finePalette, fineIndices, original.fineBiomePalette, original::fineIndex, version, y);
                        else biomes(finePalette, fineIndices, original.biomes, i -> (i >> 10) << 4 | (i >> 6 & 3) << 2 | i >> 2 & 3, version, y);
                    }
                }
            }
        }
        Map<String,BlockRecord> expectedBlockEntities=new LinkedHashMap<>();
        for (var segment : expected.segments()) {
            int states = segment.paletteSize(), section = Integer.MIN_VALUE;
            // Position of every wanted state in the current section's palette; -1: not looked up, -2: not present.
            int[] wantedIndex = new int[states], values = null; ListTag palette = null;
            for (int i = 0; i < segment.size(); i++) {
                int x = scene.originX + segment.x(i), y = scene.originY + segment.y(i), z = scene.originZ + segment.z(i), state = segment.stateIndex(i);
                if (version < 2860 && (y < 0 || y > 255)) continue;
                if (section != y >> 4) {
                    section = y >> 4; palette = palettes.get(section); values = indices.get(section); Arrays.fill(wantedIndex, -1);
                    if (palette == null) throw new FindingException(Finding.of("worldbinder.finding.missing_section_value", section));
                }
                if (wantedIndex[state] == -1) { int index = palette.indexOf(known.wanted(segment.paletteState(state))); wantedIndex[state] = index < 0 ? -2 : index; }
                int stored = values[((y & 15) << 8) | ((z & 15) << 4) | (x & 15)];
                if (stored != wantedIndex[state]) {
                    Tag actual = palette.get(stored), wanted = known.wanted(segment.paletteState(state));
                    if (!actual.equals(wanted)) throw new FindingException(Finding.of("worldbinder.finding.block_mismatch_at_value_value_value_value_expected_value", x, y, z, actual, wanted));
                }
            }
            if (segment.hasNbt()) for (int i = segment.nextBlockEntity(0); i >= 0; i = segment.nextBlockEntity(i + 1)) {
                if (segment.nbt(i) == null) continue;
                BlockRecord block = segment.record(i); int y = scene.originY + block.y;
                if ((version >= 2860 || y >= 0 && y <= 255) && BlockEntityDataConverter.compatible(ExportCompatibility.id(block.state), ExportCompatibility.id(ExportCompatibility.state(scene, block.state)), version))
                    expectedBlockEntities.put(ContainerRecord.blockKey(scene.originX + block.x, y, scene.originZ + block.z), block);
            }
        }
        ListTag blockEntities = chunk.getList(version < 2860 ? "TileEntities" : "block_entities").orElseThrow();
        for (Tag tag : blockEntities) {
            require(tag instanceof CompoundTag, Finding.of("worldbinder.finding.invalid_block_entity")); CompoundTag be = (CompoundTag) tag;
            int x = be.getInt("x").orElseThrow(), y = be.getInt("y").orElseThrow(), z = be.getInt("z").orElseThrow();
            BlockRecord recorded=expectedBlockEntities.remove(ContainerRecord.blockKey(x,y,z));require(recorded!=null,Finding.of("worldbinder.finding.unexpected_block_entity",x,y,z));
            require(ProjectData.chunkKey(x >> 4, z >> 4) == key, Finding.of("worldbinder.finding.block_entity_in_wrong_chunk"));
            var container = scene.containers.get(ContainerRecord.blockKey(x,y,z));
            if (container != null && !container.type.equals("minecraft:lectern"))
                require(ItemDataConverter.knownSlotsMatch(container,version,be.get("Items")), Finding.of("worldbinder.finding.container_slots_items_differ_at_value_value_value", x, y, z));
            CompoundTag wanted=BlockEntityDataConverter.convert(AuxiliaryDataWriter.parse(recorded.blockEntityNbt),version);
            if(container!=null)CapturedContents.block(wanted,container,version);
            ItemDataConverter.inventoryLists(wanted,version);
            for(String field:wanted.keySet())if(!Set.of("x","y","z","keepPacked").contains(field))
                require(Objects.equals(wanted.get(field),be.get(field)),Finding.of("worldbinder.legacy.block_entity_payload_differ",x,y,z,field));
        }
        for (BlockRecord block : expectedBlockEntities.values())
            throw new FindingException(Finding.of("worldbinder.finding.missing_block_entity_at_value_value_value", scene.originX + block.x, scene.originY + block.y, scene.originZ + block.z));
        CompoundTag heightmaps=chunk.getCompound("Heightmaps").orElseThrow();
        if(version<WorldExportEngine.GAME_COMPUTED_HEIGHTMAPS)for(String type:List.of("MOTION_BLOCKING","WORLD_SURFACE")) RegionReadback.unpack(heightmaps.getLongArray(type).orElseThrow(),256,WorldExportEngine.heightmapBits(scene,version),version<2529);
        if (version < 2860) require(chunk.getIntArray("Biomes").orElseThrow().length == (version < 2225 ? 256 : 1024), Finding.of("worldbinder.finding.invalid_legacy_biome_array_length"));
    }

    /** Compares every sample with the captured biome; captured palettes are converted once instead of per sample. */
    private static void biomes(ListTag palette, int[] indices, String[] source, java.util.function.IntUnaryOperator at, int version, int sectionY) {
        String[] converted = new String[source.length];
        int lastStored = -1, lastSource = -1;
        for (int i = 0; i < indices.length; i++) {
            int from = at.applyAsInt(i);
            if (indices[i] == lastStored && from == lastSource) continue;
            String wanted = from >= source.length ? ExportCompatibility.biome(null, version) : converted[from] == null ? converted[from] = ExportCompatibility.biome(source[from], version) : converted[from];
            if (!palette.get(indices[i]).asString().orElse("").equals(wanted)) throw new FindingException(Finding.of("worldbinder.finding.biome_mismatch_at_section_value_sample_value", sectionY, i));
            lastStored = indices[i]; lastSource = from;
        }
    }

    private static int[] packed(CompoundTag holder, String field, int paletteSize, int count, int minimumBits, boolean contiguous) {
        if (paletteSize == 1 && !holder.contains(field)) return new int[count];
        int bits = Math.max(minimumBits, 32 - Integer.numberOfLeadingZeros(Math.max(1, paletteSize - 1)));
        int[] values = RegionReadback.unpack(holder.getLongArray(field).orElseThrow(), count, bits, contiguous);
        for (int value : values) if(value >= paletteSize) throw new FindingException(Finding.of("worldbinder.finding.palette_index_outside_palette"));
        return values;
    }
    private static String paletteId(Tag entry, int version) {
        if (version >= WorldExportEngine.ID_PROPERTIES_STATE_FORMAT && entry instanceof StringTag string) return string.value();
        require(entry instanceof CompoundTag, Finding.of("worldbinder.finding.incorrect_block_state_format_for_target"));
        CompoundTag compound = (CompoundTag) entry;
        return compound.getString(version >= WorldExportEngine.ID_PROPERTIES_STATE_FORMAT ? "id" : "Name").orElseThrow();
    }
    private static boolean matchesEntity(CompoundTag nbt, WorldScene scene, EntityRecord entity) {
        if (nbt.get("Pos") instanceof ListTag pos && pos.size() == 3) {
            int version=TargetMinecraftVersion.resolve(scene.targetMinecraftVersion).effectiveDataVersion();
            if(!nbt.getString("id").orElse("").equals(ExportCompatibility.entityType(entity.type,version)))return false;
            double[] wantedPos={scene.originX+entity.x,scene.originY+entity.y,scene.originZ+entity.z};
            for(int i=0;i<3;i++)if(Math.abs(pos.getDouble(i).orElse(Double.NaN)-wantedPos[i])>1e-7||!Double.isFinite(pos.getDouble(i).orElse(Double.NaN)))return false;
            var rotation=nbt.getList("Rotation").orElseGet(ListTag::new);
            if(rotation.size()!=2||!Float.isFinite(rotation.getFloat(0).orElse(Float.NaN))||!Float.isFinite(rotation.getFloat(1).orElse(Float.NaN))||Math.abs(rotation.getFloat(0).orElse(Float.NaN)-entity.yaw)>1e-4||Math.abs(rotation.getFloat(1).orElse(Float.NaN)-entity.pitch)>1e-4)return false;
            if (entity.uuid != null) {
                java.util.UUID uuid = java.util.UUID.fromString(entity.uuid);
                int[] wanted = {(int)(uuid.getMostSignificantBits() >> 32), (int)uuid.getMostSignificantBits(),
                        (int)(uuid.getLeastSignificantBits() >> 32), (int)uuid.getLeastSignificantBits()};
                if (!Arrays.equals(wanted, nbt.getIntArray("UUID").orElse(null))) return false;
            }
            if (entity.uuid == null || !scene.containers.containsKey(ContainerRecord.entityKey(entity.uuid)) && !scene.trades.containsKey(entity.uuid)) return true;
            CompoundTag wanted = WorldExportEngine.normalizedEntityNbt(scene, entity);
            for (String key : List.of("Items", "Offers", "Xp")) if (!Objects.equals(wanted.get(key), nbt.get(key))) return false;
            return true;
        }
        return false;
    }

    private static long entityChunk(WorldScene scene,EntityRecord entity) {
        return ProjectData.chunkKey((scene.originX+(int)Math.floor(entity.x))>>4,(scene.originZ+(int)Math.floor(entity.z))>>4);
    }
    private static void checkEntities(WorldScene scene,long key,CompoundTag root,Map<Long,List<EntityRecord>> recorded,int version,String label,boolean header,List<Finding> errors) {
        var expected=recorded.getOrDefault(key,List.of());
        var actual=root==null?new ListTag():root.getList("Entities").orElseGet(ListTag::new);
        if(expected.size()!=actual.size()) errors.add(Finding.of("worldbinder.finding.entity_count_mismatch",(int)key,(int)(key>>32),expected.size(),actual.size()));
        if(header&&(root.getInt("DataVersion").orElse(-1)!=version||!Arrays.equals(root.getIntArray("Position").orElse(null),new int[]{(int)key,(int)(key>>32)})))
            errors.add(Finding.of("worldbinder.finding.value_entity_region_chunk_value_value_invalid_entity_region_header",label,(int)key,(int)(key>>32)));
        for(var entity:expected) if(actual.stream().noneMatch(t->t instanceof CompoundTag e&&matchesEntity(e,scene,entity)))
            errors.add(Finding.of("worldbinder.finding.value_entity_value_in_chunk_value_value_missing_unreadable",label,entity.uuid,(int)key,(int)(key>>32)));
    }

    private static void auxiliary(WorldScene scene, Path folder, int version, ExportValidationReport report) {
        for (CapturedMap map : scene.maps.values()) {
            if (map.receivedPixels() == 0 || map.nbt == null) continue;
            Path path = version >= 4786 ? folder.resolve("data/minecraft/maps/" + map.id + ".dat") : folder.resolve("data/map_" + map.id + ".dat");
            try { CompoundTag root=read(path);require(root.getInt("DataVersion").orElse(-1)==version,Finding.of("worldbinder.finding.map_dataversion_differs"));
                require(Arrays.equals(map.colors, root.getCompound("data").orElseThrow().getByteArray("colors").orElseThrow()), Finding.of("worldbinder.finding.pixel_data_differs")); }
            catch (Exception exception) { report.errors.add(Finding.of("worldbinder.finding.map_value_value", map.id, Finding.detail(exception))); }
        }
        int max=scene.mapIds.stream().mapToInt(Integer::intValue).max().orElse(-1);
        if(max>=0)try{
            CompoundTag counter;
            if(version<1952){try(var input=new java.io.DataInputStream(Files.newInputStream(folder.resolve("data/idcounts.dat")))){counter=NbtIo.read(input,NbtAccounter.create(1024*1024));}}
            else counter=read(folder.resolve(version>=4786?"data/minecraft/maps/last_id.dat":"data/idcounts.dat")).getCompound("data").orElseThrow();
            require(counter.getInt("map").orElse(-1)>=max,Finding.of("worldbinder.finding.map_counter_could_reuse_an_archived_map_id"));
        }catch(Exception exception){report.errors.add(Finding.of("worldbinder.finding.map_id_counter_value", Finding.detail(exception)));}
        if (scene.scoreboardNbt != null) try {
            require(ExportSavedDataWriter.scoreboardData(scene, version).equals(read(ExportSavedDataWriter.scoreboardFile(folder, version)).getCompound("data").orElseThrow()), Finding.of("worldbinder.finding.scoreboard_differs"));
        } catch (Exception exception) { report.errors.add(Finding.of("worldbinder.finding.scoreboard_value", Finding.detail(exception))); }
        borders(scene, folder, version, report);
        PlayerReadback.check(scene, folder, version, report);
    }
    private static void borders(WorldScene scene, Path folder, int version, ExportValidationReport report) {
        try {
            if (version < 4786) {
                CompoundTag wanted = new CompoundTag(), level = read(folder.resolve("level.dat")).getCompound("Data").orElseThrow();
                ExportSavedDataWriter.legacyWorldBorder(scene, wanted);
                for (String key : wanted.keySet()) require(wanted.get(key).equals(level.get(key)), Finding.of("worldbinder.finding.world_border_differs"));
            } else for (WorldScene scope : ProjectDimensions.all(scene)) if (scope.worldBorder != null) {
                Path file = folder.resolve(ServerListsWriter.exportFolder(ProjectDimensions.canonical(scope.dimension), version)).resolve("data/minecraft/world_border.dat");
                require(ExportSavedDataWriter.worldBorderData(scope.worldBorder).equals(read(file).getCompound("data").orElseThrow()), Finding.of("worldbinder.finding.world_border_differs"));
            }
        } catch (Exception exception) { report.errors.add(Finding.of("worldbinder.finding.world_border_value", Finding.detail(exception))); }
    }
    private static CompoundTag read(Path path) throws java.io.IOException { return NbtIo.readCompressed(path, NbtAccounter.create(64 * 1024 * 1024L)); }
    private static void require(boolean condition, Finding message) { if (!condition) throw new FindingException(message); }
}
