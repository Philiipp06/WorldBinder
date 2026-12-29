package net.worldbinder.export.common;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.worldbinder.WorldBinder;
import net.worldbinder.export.VanillaWorldExporter;
import net.worldbinder.export.api.ExportContext;
import net.worldbinder.export.api.ExportLayoutSpec;
import net.worldbinder.export.api.WorldExportModule;
import net.worldbinder.export.family.WorldExportModules;
import net.worldbinder.version.VersionProfile;
import net.worldbinder.version.VersionRegistry;
import net.worldbinder.scene.BlockList;
import net.worldbinder.scene.BlockRecord;
import net.worldbinder.scene.EntityRecord;
import net.worldbinder.scene.WorldScene;
import net.worldbinder.storage.StorageProgress;
import net.worldbinder.storage.StorageStage;
import net.worldbinder.storage.StorageWork;
import net.worldbinder.util.Lang;
import net.worldbinder.version.TargetMinecraftVersion;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public final class WorldExportEngine {
    private static final int SECTION_SIZE = 16 * 16 * 16;
    private static final int BIOME_SECTION_SIZE = 4 * 4 * 4;
    /** First data version (26.4 snapshots) with per-block section biomes and separate noise_biomes. */
    public static final int PER_BLOCK_BIOME_VERSION = 5116;
    private static final String DEFAULT_BIOME = "minecraft:plains";

    private WorldExportEngine() {
    }

    public static VanillaWorldExporter.ExportResult export(WorldScene scene, Path worldFolder) throws IOException {
        return export(scene, worldFolder, null);
    }

    public static VanillaWorldExporter.ExportResult export(WorldScene scene, Path worldFolder, StorageProgress progress) throws IOException {
        return export(scene, worldFolder, progress, null);
    }

    /**
     * Exports into {@code worldFolder}. With {@code previousExport} (an earlier revision of the same project and target
     * version), region files whose chunk payloads are unchanged are copied from it instead of being written again.
     */
    public static VanillaWorldExporter.ExportResult export(WorldScene scene, Path worldFolder, StorageProgress progress, Path previousExport) throws IOException {
        scene=DimensionExportView.prepare(ExportFiltering.apply(scene));
        Files.createDirectories(worldFolder);
        VersionProfile profile = VersionRegistry.resolve(targetVersion(scene));
        WorldExportModule module = WorldExportModules.forProfile(profile);
        if (profile.writesGameRulesFile() || profile.writesWorldGenSettingsFile()) {
            Files.createDirectories(worldFolder.resolve("data").resolve("minecraft"));
        }

        if (progress != null) progress.work(StorageWork.WORLD, StorageStage.VANILLA_WORLD, Lang.stored("worldbinder.export.progress.writing_level"), 0D);
        WorldExportMetadataWriter.write(scene, worldFolder, profile);
        ExportSavedDataWriter.writeReleaseFiles(worldFolder, profile, scene);

        int totalChunks=0,totalBlocks=0,totalBlockEntities=0,totalEntities=0;
        IncrementalChunkIndex index=IncrementalChunkIndex.start(worldFolder,scene.projectId,targetVersion(scene).effectiveDataVersion(),previousExport);
        double allChunks=Math.max(1,scene.projectChunkCount()),finishedChunks=0;
        for(var scope:net.worldbinder.scene.ProjectDimensions.all(scene)){
        Share share=new Share(Math.min(1,finishedChunks/allChunks),Math.min(1,(finishedChunks+=scope.chunkSnapshotCount())/allChunks));
        scope.targetMinecraftVersion=scene.targetMinecraftVersion;scope.exportSettings=scene.exportSettings;
        ExportContext context=new ExportContext(scope,worldFolder,profile);
        Map<ChunkKey, ChunkBuilder> chunks=collectChunks(scope);
        totalChunks+=(int)chunks.values().stream().filter(ChunkBuilder::hasBlockSections).count();totalBlocks+=scope.blockCount();totalBlockEntities+=scope.blockEntityCount();totalEntities+=scope.entityCount();
        List<ExportLayoutSpec> layouts = module.layouts(context);
        int layoutIndex = 0;
        ExportLayoutSpec writtenLayout = null;
        for (ExportLayoutSpec layout : layouts) {
            layoutIndex++;
            if(writtenLayout!=null && canMirror(writtenLayout,layout))
                mirrorLayout(scope,writtenLayout,layout,progress,new Share(share.at((layoutIndex-2)/(double)Math.max(1,layouts.size()-1)),share.at((layoutIndex-1)/(double)Math.max(1,layouts.size()-1))));
            else {
                writeLayout(scope, chunks, layout, progress, share, index);
                writtenLayout=layout;
            }
        }

        }
        index.write();
        ExportReadmeWriter.write(scene, worldFolder, totalChunks);
        return new VanillaWorldExporter.ExportResult(worldFolder,totalChunks,totalBlocks,totalBlockEntities,totalEntities,index.reusedRegions(),index.writtenRegions());
    }

    /** Largest number of identical region layouts any dimension of this export writes. */
    public static int layoutCount(WorldScene scene, Path worldFolder) {
        VersionProfile profile = VersionRegistry.resolve(targetVersion(scene));
        return net.worldbinder.scene.ProjectDimensions.all(scene).stream()
                .mapToInt(scope -> WorldExportModules.forProfile(profile).layouts(new ExportContext(scope, worldFolder, profile)).size()).max().orElse(1);
    }

    public static Path overworldFolder(Path worldFolder) {
        return worldFolder;
    }
    public static int dimensionMinY(WorldScene scene,int version){
        if(version<2860)return 0;
        if(scene.dimensionMinY!=Integer.MIN_VALUE)return scene.dimensionMinY;
        return "minecraft:the_nether".equals(scene.dimension)||"minecraft:the_end".equals(scene.dimension)?0:-64;
    }
    public static int heightmapBits(WorldScene scene,int version){
        int height=version<2860?256:scene.dimensionHeight>0?scene.dimensionHeight:"minecraft:the_nether".equals(scene.dimension)||"minecraft:the_end".equals(scene.dimension)?256:384;
        return 32-Integer.numberOfLeadingZeros(height);
    }
    public static String chunkStatus(int version){return version<1952?"fullchunk":version<2860?"full":"minecraft:full";}
    /** Minecraft 26.4 (data version 5116) renamed the chunk generation stage field from {@code Status} to {@code status}. */
    public static final int LOWERCASE_STATUS_FORMAT = 5116;
    public static String chunkStatusKey(int version){return version>=LOWERCASE_STATUS_FORMAT?"status":"Status";}

    /**
     * First data version (26.4.1 snapshots) whose chunks are written without heightmaps. Minecraft computes missing
     * ones exactly from the blocks when it loads a chunk; its own 26.4.1 upgrade clears them for the same reason.
     */
    public static final int GAME_COMPUTED_HEIGHTMAPS = 5138;

    private static boolean canMirror(ExportLayoutSpec source,ExportLayoutSpec target) {
        return source.writeEntities()==target.writeEntities() && source.writePoi()==target.writePoi()
                && source.embedEntitiesInChunks()==target.embedEntitiesInChunks()
                && (source.entityFolder()==null)==(target.entityFolder()==null)
                && (source.poiFolder()==null)==(target.poiFolder()==null);
    }

    /** The compatibility layouts contain identical chunk coordinates and payloads. Encode/compress only once. */
    private static void mirrorLayout(WorldScene scene,ExportLayoutSpec source,ExportLayoutSpec target,
                                      StorageProgress progress,Share share) throws IOException {
        Files.createDirectories(target.dimensionFolder());
        if(isModernDimensionMirror(target.dimensionFolder()))
            ExportSavedDataWriter.writeDimensionSavedData(target.dimensionFolder(),targetVersion(scene).effectiveDataVersion(),scene);
        Map<Path,Path> copies=new LinkedHashMap<>();
        copyPlan(source.regionFolder(),target.regionFolder(),copies);
        if(target.writeEntities())copyPlan(source.entityFolder(),target.entityFolder(),copies);
        if(target.writePoi())copyPlan(source.poiFolder(),target.poiFolder(),copies);
        int copied=0;
        for(var entry:copies.entrySet()) {
            Files.copy(entry.getKey(),entry.getValue());copied++;
            if(progress!=null&&(copied%8==0||copied==copies.size())) {
                double ratio=copied/(double)Math.max(1,copies.size());
                progress.work(StorageWork.COPY,StorageStage.VANILLA_WORLD,Lang.stored("worldbinder.export.progress.mirror",target.label(),copied,copies.size()),share.at(ratio));
            }
        }
    }

    private static void copyPlan(Path source,Path target,Map<Path,Path> copies) throws IOException {
        if(source==null||target==null)return;
        Files.createDirectories(target);
        try(var files=Files.list(source)) {
            for(Path file:files.filter(Files::isRegularFile).toList()) copies.put(file,target.resolve(file.getFileName()));
        }
    }

    private static void writeLayout(WorldScene scene, Map<ChunkKey, ChunkBuilder> chunks, ExportLayoutSpec layout,
                                    StorageProgress progress, Share scope, IncrementalChunkIndex index) throws IOException {
        Files.createDirectories(layout.dimensionFolder());
        Files.createDirectories(layout.regionFolder());
        if (isModernDimensionMirror(layout.dimensionFolder())) {
            ExportSavedDataWriter.writeDimensionSavedData(layout.dimensionFolder(), targetVersion(scene).effectiveDataVersion(), scene);
        }
        if (layout.writeEntities() && layout.entityFolder() != null) {
            Files.createDirectories(layout.entityFolder());
        }
        if (layout.writePoi() && layout.poiFolder() != null) {
            Files.createDirectories(layout.poiFolder());
        }

        int version = targetVersion(scene).effectiveDataVersion();
        boolean entities = layout.writeEntities() && layout.entityFolder() != null, poi = layout.writePoi() && layout.poiFolder() != null;
        var regionOutput = new RegionOutput(layout.regionFolder(), index);
        var entityOutput = entities ? new RegionOutput(layout.entityFolder(), index) : null;
        var poiOutput = poi ? new RegionOutput(layout.poiFolder(), index) : null;
        Policies policies = new Policies(scene, version);
        // Region by region, so each region file is complete once its last chunk arrives.
        List<ChunkBuilder> ordered = new ArrayList<>(chunks.values());
        ordered.sort(java.util.Comparator.<ChunkBuilder>comparingInt(c -> c.key.x >> 5).thenComparingInt(c -> c.key.z >> 5));
        ThreadLocal<LegacyLightCalculator> legacyLight = version < 1952 && chunks.values().stream().anyMatch(c -> c.lightInvalidated)
                ? ThreadLocal.withInitial(LegacyLightCalculator::new) : null;
        int[] written = {0};
        int total = Math.max(1, chunks.size());
        net.worldbinder.util.BackgroundWork.ordered(ordered, chunk -> {
            int x = chunk.key.x, z = chunk.key.z;
            chunk.prepare(scene, version, policies);
            if (legacyLight != null && chunk.lightInvalidated && chunk.hasBlockSections())
                chunk.applyLegacyLight(legacyLight.get().compute(x, z, legacyBlocks(scene, chunks, chunk.key, policies)));
            var encoded = new EncodedChunk(
                    chunk.hasBlockSections() ? regionOutput.encode(x, z, chunk.toChunkNbt(scene, layout.embedEntitiesInChunks())) : null,
                    entityOutput == null ? null : entityOutput.encode(x, z, chunk.toEntitiesNbt(scene)),
                    poiOutput == null || !chunk.hasBlockSections() ? null : poiOutput.encode(x, z, chunk.toPoiNbt(scene)));
            chunk.release();
            return encoded;
        }, encoded -> {
            if (encoded.blocks != null) regionOutput.add(encoded.blocks);
            if (encoded.entities != null) entityOutput.add(encoded.entities);
            if (encoded.poi != null) poiOutput.add(encoded.poi);
            written[0]++;
            if (progress != null && (written[0] == total || written[0] % 16 == 0)) progress.work(StorageWork.WORLD, StorageStage.VANILLA_WORLD,
                    Lang.stored("worldbinder.export.progress.writing_chunks", written[0], total, layout.label()), scope.at(written[0] / (double) total));
        });
        regionOutput.finishRegion();
        if (entityOutput != null) entityOutput.finishRegion();
        if (poiOutput != null) poiOutput.finishRegion();
    }

    private record EncodedChunk(RegionOutput.Chunk blocks, RegionOutput.Chunk entities, RegionOutput.Chunk poi) {}

    /** Share of a project's chunks that belongs to one dimension, so several dimensions fill one progress bar. */
    private record Share(double from, double to) {
        double at(double ratio) { return from + (to - from) * ratio; }
    }

    /** Target states and palette entries, resolved once per export instead of once per block or section. */
    private static final class Policies {
        private final WorldScene scene;
        private final int version;
        private final Map<String, String> states = new java.util.concurrent.ConcurrentHashMap<>();
        private final Map<String, Tag> entries = new java.util.concurrent.ConcurrentHashMap<>();
        private Policies(WorldScene scene, int version) { this.scene = scene; this.version = version; }
        private String state(String raw) {
            if (raw == null) return "minecraft:air";
            String mapped = states.computeIfAbsent(raw, state -> ExportCompatibility.state(scene, state, version));
            return mapped.isBlank() ? "minecraft:air" : mapped;
        }
        private Tag entry(String state) { return entries.computeIfAbsent(state, value -> paletteEntry(value, version)); }
    }

    /** Exported states of a chunk and its eight neighbours at absolute positions (y 0–255), for {@link LegacyLightCalculator}. */
    private static LegacyLightCalculator.Blocks legacyBlocks(WorldScene scene, Map<ChunkKey, ChunkBuilder> chunks, ChunkKey center, Policies policies) {
        int baseX = center.x * 16 - 16, baseZ = center.z * 16 - 16;
        String[] grid = new String[48 * LegacyLightCalculator.HEIGHT * 48];
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            ChunkBuilder neighbour = chunks.get(new ChunkKey(center.x + dx, center.z + dz));
            if (neighbour == null) continue;
            for (var segment : neighbour.records.segments()) {
                String[] mapped = new String[segment.paletteSize()];
                for (int i = 0; i < mapped.length; i++) mapped[i] = policies.state(segment.paletteState(i));
                for (int i = 0; i < segment.size(); i++) {
                    int x = scene.originX + segment.x(i) - baseX, y = scene.originY + segment.y(i), z = scene.originZ + segment.z(i) - baseZ;
                    if (x < 0 || x >= 48 || z < 0 || z >= 48 || y < 0 || y >= LegacyLightCalculator.HEIGHT) continue;
                    grid[(x * LegacyLightCalculator.HEIGHT + y) * 48 + z] = mapped[segment.stateIndex(i)];
                }
            }
        }
        return (x, y, z) -> grid[((x - baseX) * LegacyLightCalculator.HEIGHT + y) * 48 + (z - baseZ)];
    }

    private static boolean isModernDimensionMirror(Path folder) {
        if (folder == null) {
            return false;
        }
        Path parent = folder.getParent();
        Path grandParent = parent == null ? null : parent.getParent();
        return parent != null
                && grandParent != null
                && "minecraft".equals(parent.getFileName().toString())
                && "dimensions".equals(grandParent.getFileName().toString());
    }

    private static Map<ChunkKey, ChunkBuilder> collectChunks(WorldScene scene) {
        Map<ChunkKey, ChunkBuilder> chunks = new TreeMap<>();
        int version = targetVersion(scene).effectiveDataVersion();
        if (scene.chunkSnapshots != null) for (var snapshot : scene.chunkSnapshots.values()) {
            if (snapshot == null || (!snapshot.isDone() && !snapshot.verifiedEmpty)) continue;
            ChunkBuilder builder = chunks.computeIfAbsent(new ChunkKey(snapshot.chunkX, snapshot.chunkZ), ChunkBuilder::new);
            builder.snapshot = snapshot;
        }
        for (var segment : BlockList.segments(scene.blocks)) if (version < 2860 && (scene.originY + segment.minY() < 0 || scene.originY + segment.maxY() > 255)) {
            // Older targets end at y 0–255; the compatibility preview reports everything outside.
            var kept = new BlockList();
            for (var part : BlockList.segments(scene.blocks)) {
                if (scene.originY + part.minY() >= 0 && scene.originY + part.maxY() <= 255) { kept.addSegment(part); continue; }
                for (int i = 0; i < part.size(); i++) if (scene.originY + part.y(i) >= 0 && scene.originY + part.y(i) <= 255) kept.copy(part, i);
            }
            collectBlocks(chunks, kept, scene);
            return finishChunks(chunks, scene);
        }
        collectBlocks(chunks, BlockList.of(scene.blocks), scene);
        return finishChunks(chunks, scene);
    }

    private static void collectBlocks(Map<ChunkKey, ChunkBuilder> chunks, BlockList blocks, WorldScene scene) {
        blocks.byChunk(scene.originX, scene.originZ).forEach((key, records) ->
                chunks.computeIfAbsent(new ChunkKey((int) (long) key, (int) (key >> 32)), ChunkBuilder::new).records = records);
    }

    private static Map<ChunkKey, ChunkBuilder> finishChunks(Map<ChunkKey, ChunkBuilder> chunks, WorldScene scene) {
        if (scene.entities != null) {
            for (EntityRecord record : scene.entities) {
                if (record == null) {
                    continue;
                }
                double absX = scene.originX + record.x;
                double absZ = scene.originZ + record.z;
                int chunkX = Math.floorDiv((int) Math.floor(absX), 16);
                int chunkZ = Math.floorDiv((int) Math.floor(absZ), 16);
                ChunkKey key = new ChunkKey(chunkX, chunkZ);
                chunks.computeIfAbsent(key,ChunkBuilder::new).addEntity(record);
            }
        }
        var relight = ExportLightPolicy.invalidatedChunks(scene);
        chunks.values().forEach(chunk -> chunk.lightInvalidated = relight.contains(net.worldbinder.scene.ProjectData.chunkKey(chunk.key.x, chunk.key.z)));
        return chunks;
    }

    private static TargetMinecraftVersion.Entry targetVersion(WorldScene scene) {
        String target = scene == null ? null : scene.targetMinecraftVersion;
        return TargetMinecraftVersion.resolve(target);
    }

    private record ChunkKey(int x, int z) implements Comparable<ChunkKey> {
        @Override
        public int compareTo(ChunkKey other) {
            int byX = Integer.compare(x, other.x);
            return byX != 0 ? byX : Integer.compare(z, other.z);
        }
    }

    private static final class ChunkBuilder {
        private final ChunkKey key;
        private net.worldbinder.scene.ChunkSnapshot snapshot;
        private boolean lightInvalidated;
        private Policies policies;
        private LegacyLightCalculator.Result legacyLight;
        private final Map<Integer, SectionBuilder> sections = new TreeMap<>();
        private final List<CompoundTag> blockEntities = new ArrayList<>();
        private final List<EntityRecord> entities = new ArrayList<>();
        private BlockList records = new BlockList();
        /** States of this chunk after conversion; index 0 is air. Sections store positions in this list. */
        private final List<String> palette = new ArrayList<>();
        private final int[] heightmap = new int[16 * 16];

        private ChunkBuilder(ChunkKey key) {
            this.key = key;
            for (int i = 0; i < heightmap.length; i++) {
                heightmap[i] = 0;
            }
        }

        private boolean hasBlockSections() {
            return snapshot != null || !records.isEmpty();
        }

        private void prepare(WorldScene scene, int version, Policies policies) {
            if (snapshot != null && snapshot.sections != null) for (var entry : snapshot.sections.entrySet()) {
                if (version < 2860 && (entry.getKey() < 0 || entry.getKey() > 15)) continue;
                section(entry.getKey()).original = entry.getValue();
            }
            this.policies = policies;
            palette.add("minecraft:air");
            Map<String, Integer> known = new HashMap<>(Map.of("minecraft:air", 0));
            int heightOffset = 1 - dimensionMinY(scene, version);
            for (var segment : records.segments()) {
                char[] indices = new char[segment.paletteSize()]; boolean[] air = new boolean[indices.length];
                for (int i = 0; i < indices.length; i++) {
                    String mapped = policies.state(segment.paletteState(i));
                    indices[i] = (char) (int) known.computeIfAbsent(mapped, state -> { palette.add(state); return palette.size() - 1; });
                    air[i] = mapped.equals("minecraft:air") || mapped.equals("minecraft:cave_air") || mapped.equals("minecraft:void_air");
                }
                SectionBuilder section = null;
                for (int i = 0; i < segment.size(); i++) {
                    int x = scene.originX + segment.x(i) & 15, y = scene.originY + segment.y(i), z = scene.originZ + segment.z(i) & 15, state = segment.stateIndex(i);
                    if (section == null || section.sectionY != y >> 4) section = section(y >> 4);
                    section.states[(y & 15) << 8 | z << 4 | x] = indices[state];
                    if (!air[state]) heightmap[z * 16 + x] = Math.max(heightmap[z * 16 + x], Math.max(0, y + heightOffset));
                }
                for (int i = segment.nextBlockEntity(0); i >= 0; i = segment.nextBlockEntity(i + 1)) if (segment.nbt(i) != null && !segment.nbt(i).isBlank())
                    addBlockEntity(scene, segment.record(i), policies.state(segment.state(i)), version);
            }
            ensureChunkHasAtLeastOneSection();
        }

        private SectionBuilder section(int y) { return sections.computeIfAbsent(y, key -> new SectionBuilder(key, this)); }

        private void release() {
            // Keep only references to recorded blocks between layouts; section arrays belong to one chunk.
            sections.clear(); blockEntities.clear(); palette.clear(); java.util.Arrays.fill(heightmap, 0); legacyLight = null;
        }

        /** Computed 1.13 light; adds the empty sections below the highest one so shadows and torch light are stored. */
        private void applyLegacyLight(LegacyLightCalculator.Result light) {
            legacyLight = light;
            int highest = sections.keySet().stream().filter(y -> y >= 0 && y <= 15).max(Integer::compare).orElse(0);
            for (int y = 0; y <= highest; y++) section(y);
        }

        private void addBlockEntity(WorldScene scene, BlockRecord record, String mapped, int version) {
            if (!BlockEntityDataConverter.compatible(ExportCompatibility.id(record.state), ExportCompatibility.id(mapped), version)) return;
            CompoundTag blockEntity = BlockEntityDataConverter.convert(parseCompound(record.blockEntityNbt), version);
            if (blockEntity == null) return;
            int absX = scene.originX + record.x, absY = scene.originY + record.y, absZ = scene.originZ + record.z;
            blockEntity.putInt("x", absX);
            blockEntity.putInt("y", absY);
            blockEntity.putInt("z", absZ);
            blockEntity.putBoolean("keepPacked", false);
            var captured = scene.containers.get(net.worldbinder.scene.ContainerRecord.blockKey(absX, absY, absZ));
            if (captured != null && captured.type.equals(ExportCompatibility.id(record.state))) CapturedContents.block(blockEntity, captured, version);
            ItemDataConverter.inventoryLists(blockEntity, version);
            blockEntities.add(blockEntity);
        }

        private void addEntity(EntityRecord record) {
            entities.add(record);
        }

        private void ensureChunkHasAtLeastOneSection() {
            if (sections.isEmpty()) {
                section(0);
            }
        }

        private CompoundTag toChunkNbt(WorldScene scene, boolean includeEntities) {
            CompoundTag chunk = new CompoundTag();
            chunk.putInt("DataVersion", targetVersion(scene).effectiveDataVersion());
            chunk.putInt("xPos", key.x);
            chunk.putInt("yPos",Math.floorDiv(dimensionMinY(scene,targetVersion(scene).effectiveDataVersion()),16));
            chunk.putInt("zPos", key.z);
            chunk.putLong("LastUpdate", 0L);
            chunk.putLong("InhabitedTime", 0L);
            chunk.putString(chunkStatusKey(targetVersion(scene).effectiveDataVersion()), chunkStatus(targetVersion(scene).effectiveDataVersion()));
            chunk.putBoolean("isLightOn", !lightInvalidated && snapshot != null && !snapshot.lightEstimated);
            chunk.put("sections", sectionsNbt(targetVersion(scene).effectiveDataVersion()));
            chunk.put("block_entities", blockEntitiesNbt());
            chunk.put("Heightmaps", heightmapsNbt(scene,targetVersion(scene).effectiveDataVersion()));
            chunk.put("block_ticks", new ListTag());
            chunk.put("fluid_ticks", new ListTag());
            chunk.put("PostProcessing", new ListTag());
            chunk.put("structures", structuresNbt());
            if (includeEntities) {
                chunk.put("Entities", entityListNbt(scene));
            }
            int version = targetVersion(scene).effectiveDataVersion();
            if (version < 2860) {
                if(version<1952)chunk.putBoolean("LightPopulated",legacyLight!=null||!lightInvalidated&&snapshot!=null&&!snapshot.lightEstimated);
                chunk.put("Sections", chunk.get("sections")); chunk.remove("sections");
                chunk.put("TileEntities", chunk.get("block_entities")); chunk.remove("block_entities");
                chunk.put("TileTicks", chunk.get("block_ticks")); chunk.remove("block_ticks");
                chunk.put("LiquidTicks", chunk.get("fluid_ticks")); chunk.remove("fluid_ticks");
                chunk.put("Structures", chunk.get("structures")); chunk.remove("structures");
                chunk.putIntArray("Biomes", legacyBiomes(version));
                chunk.remove("DataVersion"); chunk.remove("yPos");
                CompoundTag root = new CompoundTag(); root.putInt("DataVersion", version); root.put("Level", chunk); return root;
            }
            return chunk;
        }

        private int[] legacyBiomes(int version) {
            int[] values = new int[version < 2225 ? 256 : 1024];
            java.util.Arrays.fill(values, 1);
            for (var entry : sections.entrySet()) {
                var original = entry.getValue().original;
                if (original == null || !original.hasBiomes()) continue;
                int sectionY = entry.getKey();
                if (version >= 2225) for (int i = 0; i < 64; i++) {
                    int index = sectionY * 64 + i;
                    if (index >= 0 && index < values.length) values[index] = LegacyBiomes.numeric(original.biomes[i], version);
                }
                else for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++)
                    values[z * 16 + x] = LegacyBiomes.numeric(original.biomes[(3 << 4) | ((z >> 2) << 2) | (x >> 2)], version);
            }
            return values;
        }

        private ListTag sectionsNbt(int dataVersion) {
            ListTag list = new ListTag();
            for (SectionBuilder section : sections.values()) {
                if (dataVersion >= 2860 || section.sectionY >= 0 && section.sectionY <= 15) {
                    CompoundTag nbt = section.toNbt(dataVersion, !lightInvalidated && legacyLight == null);
                    if (legacyLight != null && dataVersion < 1952) {
                        nbt.putByteArray("SkyLight", legacyLight.sky()[section.sectionY]);
                        nbt.putByteArray("BlockLight", legacyLight.block()[section.sectionY]);
                    }
                    list.add(nbt);
                }
            }
            return list;
        }

        private ListTag blockEntitiesNbt() {
            ListTag list = new ListTag();
            for (CompoundTag blockEntity : blockEntities) {
                list.add(blockEntity);
            }
            return list;
        }

        private CompoundTag heightmapsNbt(WorldScene scene,int version) {
            if (version >= GAME_COMPUTED_HEIGHTMAPS) return new CompoundTag();
            int bits=heightmapBits(scene,version);
            long[] packed = version < 2529 ? packContiguous(heightmap,bits) : packValues(heightmap,bits);
            CompoundTag heightmaps = new CompoundTag();
            heightmaps.putLongArray("MOTION_BLOCKING", packed);
            heightmaps.putLongArray("WORLD_SURFACE", packed);
            return heightmaps;
        }

        private CompoundTag structuresNbt() {
            CompoundTag structures = new CompoundTag();
            structures.put("starts", new CompoundTag());
            structures.put("References", new CompoundTag());
            return structures;
        }

        private CompoundTag toEntitiesNbt(WorldScene scene) {
            CompoundTag root = new CompoundTag();
            root.put("Entities", entityListNbt(scene));
            root.putInt("DataVersion", targetVersion(scene).effectiveDataVersion());
            root.put("Position", new IntArrayTag(new int[]{key.x, key.z}));
            return root;
        }

        private ListTag entityListNbt(WorldScene scene) {
            ListTag list = new ListTag();
            for (EntityRecord entity : entities) {
                CompoundTag nbt = normalizedEntityNbt(scene, entity);
                list.add(nbt);
            }
            return list;
        }

        private CompoundTag toPoiNbt(WorldScene scene) {
            CompoundTag root = new CompoundTag();
            root.putInt("DataVersion", targetVersion(scene).effectiveDataVersion());
            root.put("Sections", new CompoundTag());
            return root;
        }
    }

    private static final class SectionBuilder {
        private final int sectionY;
        private final ChunkBuilder chunk;
        private final char[] states = new char[SECTION_SIZE];
        private net.worldbinder.scene.ChunkSectionData original;

        private SectionBuilder(int sectionY, ChunkBuilder chunk) {
            this.sectionY = sectionY; this.chunk = chunk;
        }

        private CompoundTag toNbt(int dataVersion, boolean retainLight) {
            CompoundTag section = new CompoundTag();
            section.putByte("Y", (byte) sectionY);
            CompoundTag blockStates = blockStatesNbt(dataVersion);
            if (dataVersion < 2860) {
                section.put("Palette", blockStates.get("palette"));
                section.putLongArray("BlockStates", blockStates.getLongArray("data").orElse(new long[256]));
            } else {
                section.put("block_states", blockStates);
                if (dataVersion >= PER_BLOCK_BIOME_VERSION) {
                    // 26.4+: "biomes" holds one biome per block, the former 4×4×4 cells move to "noise_biomes".
                    section.put("biomes", fineBiomesNbt(dataVersion));
                    section.put("noise_biomes", biomesNbt(dataVersion));
                } else {
                    section.put("biomes", biomesNbt(dataVersion));
                }
            }
            if (retainLight && original != null && original.hasSkyLight()) section.putByteArray("SkyLight", original.skyLight.clone());
            if (retainLight && original != null && original.hasBlockLight()) section.putByteArray("BlockLight", original.blockLight.clone());
            // The pre-1.14 reader unconditionally constructs 2048-byte nibble arrays. Absent arrays crash it.
            // Invalidated 1.13 chunks receive light computed by LegacyLightCalculator instead of these placeholders.
            if(dataVersion<1952){
                if(!section.contains("BlockLight"))section.putByteArray("BlockLight",new byte[2048]);
                if(!section.contains("SkyLight"))section.putByteArray("SkyLight",new byte[2048]);
            }
            return section;
        }

        private CompoundTag blockStatesNbt(int dataVersion) {
            int[] section = new int[chunk.palette.size()];
            java.util.Arrays.fill(section, -1); section[0] = 0;
            ListTag palette = new ListTag();
            palette.add(chunk.policies.entry("minecraft:air"));
            int[] values = new int[SECTION_SIZE];
            int size = 1;
            for (int i = 0; i < SECTION_SIZE; i++) {
                int state = states[i];
                if (section[state] < 0) { section[state] = size++; palette.add(chunk.policies.entry(chunk.palette.get(state))); }
                values[i] = section[state];
            }
            CompoundTag blockStates = new CompoundTag();
            blockStates.put("palette", palette);
            if (size > 1) {
                int bits = Math.max(4, bitsFor(size - 1));
                blockStates.putLongArray("data", dataVersion < 2529 ? packContiguous(values, bits) : packValues(values, bits));
            }
            return blockStates;
        }

        private CompoundTag fineBiomesNbt(int version) {
            CompoundTag biomes = new CompoundTag();
            ListTag palette = new ListTag();
            Map<String, Integer> indices = new LinkedHashMap<>();
            int[] values = new int[SECTION_SIZE];
            boolean fine = original != null && original.hasFineBiomes(), known = fine || original != null && original.hasBiomes();
            if (!known) indices.put(DEFAULT_BIOME, 0);
            else {
                // Captured palettes are small, so every biome is converted once instead of once per block.
                String[] source = fine ? original.fineBiomePalette : original.biomes;
                int[] converted = new int[source.length]; java.util.Arrays.fill(converted, -1); int missing = -1;
                for (int i = 0; i < SECTION_SIZE; i++) {
                    int at = fine ? original.fineIndex(i) : (i >> 10) << 4 | (i >> 6 & 3) << 2 | i >> 2 & 3;
                    int value = at < source.length ? converted[at] : missing;
                    if (value < 0) {
                        String raw = at < source.length ? source[at] : null;
                        value = indices.computeIfAbsent(raw == null ? DEFAULT_BIOME : ExportCompatibility.biome(raw, version), k -> indices.size());
                        if (at < source.length) converted[at] = value; else missing = value;
                    }
                    values[i] = value;
                }
            }
            for (String biome : indices.keySet()) palette.add(StringTag.valueOf(biome));
            biomes.put("palette", palette);
            if (indices.size() > 1) biomes.putLongArray("data", packValues(values, bitsFor(indices.size() - 1)));
            return biomes;
        }

        private CompoundTag biomesNbt(int version) {
            CompoundTag biomes = new CompoundTag();
            ListTag palette = new ListTag();
            Map<String, Integer> indices = new LinkedHashMap<>();
            int[] values = new int[64];
            String[] originalBiomes = original != null && original.hasBiomes() ? original.biomes : null;
            for (int i = 0; i < values.length; i++) {
                String biome = originalBiomes == null ? DEFAULT_BIOME : ExportCompatibility.biome(originalBiomes[i], version);
                values[i] = indices.computeIfAbsent(biome, k -> indices.size());
            }
            for (String biome : indices.keySet()) palette.add(StringTag.valueOf(biome));
            biomes.put("palette", palette);
            if (indices.size() > 1) biomes.putLongArray("data", packValues(values, bitsFor(indices.size() - 1)));
            return biomes;
        }
    }

    /**
     * First data version (Minecraft 26.3) that stores block states as {@code "id"} strings for default states or
     * {@code {id, properties}} compounds. Older versions use {@code {Name, Properties}}; 26.3 cannot read that
     * format with its own data version (it only upgrades older data versions), so writing the old format there
     * turns every block into air.
     */
    public static final int ID_PROPERTIES_STATE_FORMAT = 5023;

    /** Block state palette entry in the format of the target data version. */
    public static Tag paletteEntry(String state, int dataVersion) {
        TargetBlockRegistry.requireReadable(state,dataVersion);
        if (dataVersion < ID_PROPERTIES_STATE_FORMAT) {
            return blockStateNbt(state);
        }
        ParsedState parsed = parseState(state);
        if (parsed.properties.isEmpty()) {
            return StringTag.valueOf(parsed.name);
        }
        CompoundTag tag = new CompoundTag();
        tag.putString("id", parsed.name);
        CompoundTag properties = new CompoundTag();
        for (Map.Entry<String, String> entry : parsed.properties.entrySet()) {
            properties.putString(entry.getKey(), entry.getValue());
        }
        tag.put("properties", properties);
        return tag;
    }

    private static CompoundTag blockStateNbt(String state) {
        ParsedState parsed = parseState(state);
        CompoundTag tag = new CompoundTag();
        tag.putString("Name", parsed.name);
        if (!parsed.properties.isEmpty()) {
            CompoundTag properties = new CompoundTag();
            for (Map.Entry<String, String> entry : parsed.properties.entrySet()) {
                properties.putString(entry.getKey(), entry.getValue());
            }
            tag.put("Properties", properties);
        }
        return tag;
    }

    private static ParsedState parseState(String raw) {
        if (raw == null || raw.isBlank()) {
            return new ParsedState("minecraft:air", Map.of());
        }
        int start = raw.indexOf('[');
        if (start < 0 || !raw.endsWith("]")) {
            return new ParsedState(raw, Map.of());
        }
        String name = raw.substring(0, start);
        String body = raw.substring(start + 1, raw.length() - 1);
        Map<String, String> properties = new LinkedHashMap<>();
        if (!body.isBlank()) {
            for (String part : body.split(",")) {
                int equals = part.indexOf('=');
                if (equals > 0 && equals < part.length() - 1) {
                    properties.put(part.substring(0, equals), part.substring(equals + 1));
                }
            }
        }
        return new ParsedState(name, properties);
    }

    private record ParsedState(String name, Map<String, String> properties) {
    }

    private static CompoundTag parseCompound(String snbt) {
        if (snbt == null || snbt.isBlank()) {
            return null;
        }
        try {
            return TagParser.parseCompoundFully(snbt).copy();
        } catch (CommandSyntaxException exception) {
            WorldBinder.LOGGER.warn("Failed to parse captured SNBT: {}", snbt, exception);
            return null;
        }
    }

    public static CompoundTag normalizedEntityNbt(WorldScene scene, EntityRecord entity) {
        CompoundTag nbt = parseCompound(entity.fullNbt);
        if (nbt == null) {
            nbt = new CompoundTag();
        }
        if(entity.uuid!=null){try{
            java.util.UUID uuid=java.util.UUID.fromString(entity.uuid);long most=uuid.getMostSignificantBits(),least=uuid.getLeastSignificantBits();
            nbt.putIntArray("UUID",new int[]{(int)(most>>32),(int)most,(int)(least>>32),(int)least});
            if(targetVersion(scene).effectiveDataVersion()<2566){nbt.putLong("UUIDMost",most);nbt.putLong("UUIDLeast",least);}
        }catch(IllegalArgumentException ignored){}}

        // EntityRecord stores coordinates relative to the capture origin so scenes can be moved.
        // Vanilla entity region files need absolute world coordinates inside the exported save.
        double absX = scene.originX + entity.x;
        double absY = scene.originY + entity.y;
        double absZ = scene.originZ + entity.z;

        nbt.putString("id", exportEntityType(scene, entity.type));

        ListTag pos = new ListTag();
        pos.add(DoubleTag.valueOf(absX));
        pos.add(DoubleTag.valueOf(absY));
        pos.add(DoubleTag.valueOf(absZ));
        nbt.put("Pos", pos);

        ListTag rotation = new ListTag();
        rotation.add(FloatTag.valueOf(entity.yaw));
        rotation.add(FloatTag.valueOf(entity.pitch));
        nbt.put("Rotation", rotation);

        nbt.putBoolean("NoGravity", entity.noGravity);
        nbt.putBoolean("Glowing", entity.glowing);
        nbt.putBoolean("Invisible", entity.invisible);
        CapturedContents.entity(nbt, scene, entity, targetVersion(scene).effectiveDataVersion());
        ItemDataConverter.inventoryLists(nbt, targetVersion(scene).effectiveDataVersion());
        if (targetVersion(scene).effectiveDataVersion() < 4325 && nbt.getIntArray("block_pos").isPresent()) {
            int[] anchor = nbt.getIntArray("block_pos").orElseThrow();
            if (anchor.length == 3) { nbt.putInt("TileX",anchor[0]); nbt.putInt("TileY",anchor[1]); nbt.putInt("TileZ",anchor[2]); }
        }
        return nbt;
    }

    private static String exportEntityType(WorldScene scene, String type) {
        return ExportCompatibility.entityType(type,targetVersion(scene).effectiveDataVersion());
    }

    private static int bitsFor(int maxValue) {
        return Math.max(1, 32 - Integer.numberOfLeadingZeros(maxValue));
    }

    private static long[] packValues(int[] values, int bitsPerValue) {
        int valuesPerLong = Math.max(1, 64 / bitsPerValue);
        long mask = (1L << bitsPerValue) - 1L;
        long[] packed = new long[(values.length + valuesPerLong - 1) / valuesPerLong];
        for (int i = 0; i < values.length; i++) {
            int longIndex = i / valuesPerLong;
            int bitIndex = (i % valuesPerLong) * bitsPerValue;
            packed[longIndex] |= ((long) values[i] & mask) << bitIndex;
        }
        return packed;
    }

    private static long[] packContiguous(int[] values, int bits) {
        long[] packed = new long[(values.length * bits + 63) / 64];
        for (int i = 0; i < values.length; i++) {
            int offset = i * bits, index = offset >>> 6, shift = offset & 63;
            packed[index] |= (long) values[i] << shift;
            if (shift + bits > 64) packed[index + 1] |= (long) values[i] >>> (64 - shift);
        }
        return packed;
    }
}
