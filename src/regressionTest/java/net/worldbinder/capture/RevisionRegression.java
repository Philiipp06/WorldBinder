package net.worldbinder.capture;

import net.worldbinder.WorldBinder;
import net.worldbinder.io.WorldBinderPaths;
import net.worldbinder.scene.*;
import net.worldbinder.storage.ProjectRevisions;
import net.worldbinder.storage.ProjectRevisions.*;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;

/** Comparing two revisions, measuring them and removing old ones without touching anything a player still needs. */
final class RevisionRegression {
    private static int assertions;

    private RevisionRegression() {}

    static int run(SceneLibrary library, Path root) throws Exception {
        assertions = 0;
        comparison();
        shiftedOrigin();
        partialCoverage();
        dimensions();
        report();
        storage(library, root);
        return assertions;
    }

    private static WorldScene scene() {
        var scene = new WorldScene();
        scene.projectId = "compare"; scene.name = "Compare"; scene.dimension = "minecraft:overworld"; scene.minecraftVersion = "26.4.1";
        return scene;
    }

    private static ChunkSnapshot chunk(WorldScene scene, int x, int z, int minY, int maxY) {
        var snapshot = new ChunkSnapshot(x, z);
        snapshot.fullChunkColumns = true; snapshot.captureMinY = minY; snapshot.captureMaxY = maxY;
        snapshot.hasSnapshot = true; snapshot.status = ChunkCaptureStatus.DONE; snapshot.verifiedEmpty = true;
        scene.chunkSnapshots.put(x + "," + z, snapshot);
        return snapshot;
    }

    private static void block(WorldScene scene, int x, int y, int z, String state) { block(scene, x, y, z, state, null); }
    private static void block(WorldScene scene, int x, int y, int z, String state, String nbt) {
        scene.blocks.add(new BlockRecord(x - scene.originX, y - scene.originY, z - scene.originZ, state, nbt != null, nbt));
    }

    private static void entity(WorldScene scene, String uuid, String type, double x, double z) {
        var entity = new EntityRecord();
        entity.uuid = uuid; entity.type = type; entity.x = x - scene.originX; entity.y = 70 - scene.originY; entity.z = z - scene.originZ;
        scene.entities.add(entity);
    }

    private static void container(WorldScene scene, int x, int y, int z, boolean[] known, String... items) {
        var record = new ContainerRecord();
        record.type = "minecraft:chest"; record.slotCount = 27; record.observedAt = 1; record.knownSlots = known; record.items.addAll(List.of(items));
        scene.containers.put(ContainerRecord.blockKey(x, y, z), record);
    }

    private static WorldScene[] revisions(int originX, int originY, int originZ) {
        WorldScene before = scene(), now = scene();
        now.originX = originX; now.originY = originY; now.originZ = originZ;
        for (WorldScene scene : List.of(before, now)) {
            for (int x = -2; x <= 0; x++) chunk(scene, x, -1, -64, 319);
            chunk(scene, 20, 20, -64, 319);
            for (int x = -32; x < 16; x++) for (int z = -16; z < 0; z++) block(scene, x, 63, z, "minecraft:grass_block[snowy=false]");
        }
        block(before, -20, 64, -3, "minecraft:oak_log[axis=y]"); // torn down
        block(before, -21, 64, -3, "minecraft:oak_log[axis=y]"); // replaced
        block(now, -21, 64, -3, "minecraft:stone_bricks");
        block(now, -16, 64, -5, "minecraft:stone_bricks"); // built
        block(now, -15, 65, -5, "minecraft:stone_bricks");
        block(before, -1, 64, -1, "minecraft:oak_stairs[facing=north,half=bottom]"); // turned
        block(now, -1, 64, -1, "minecraft:oak_stairs[facing=south,half=bottom]");
        block(before, -2, 64, -1, "minecraft:oak_door[facing=north,open=false,powered=false]"); // only opened
        block(now, -2, 64, -1, "minecraft:oak_door[facing=north,open=true,powered=true]");
        block(before, -3, 64, -1, "minecraft:wheat[age=1]"); // grown
        block(now, -3, 64, -1, "minecraft:wheat[age=7]");
        block(now, -4, 64, -1, "minecraft:cave_air"); // recorded air is no block
        block(now, 325, 80, 330, "minecraft:gold_block"); // second place
        block(before, 0, 64, -8, "minecraft:oak_sign[rotation=0]", "{id:\"minecraft:sign\",front_text:{messages:[\"a\",\"\",\"\",\"\"]}}");
        block(now, 0, 64, -8, "minecraft:oak_sign[rotation=0]", "{front_text:{messages:[\"b\",\"\",\"\",\"\"]},id:\"minecraft:sign\"}");
        block(before, 1, 64, -8, "minecraft:spawner", "{id:\"minecraft:mob_spawner\",Delay:20s}");
        block(now, 1, 64, -8, "minecraft:spawner", "{Delay:7s,id:\"minecraft:mob_spawner\"}");
        for (int x = 2; x <= 5; x++) for (WorldScene scene : List.of(before, now)) block(scene, x, 64, -8, "minecraft:chest[facing=north]", "{id:\"minecraft:chest\"}");
        String diamond = "{Slot:5b,id:\"minecraft:diamond\",count:3}", stick = "{Slot:20b,id:\"minecraft:stick\",count:1}";
        container(before, 2, 64, -8, null, diamond); container(now, 2, 64, -8, null, stick); // emptied and filled
        container(before, 3, 64, -8, null, diamond, stick); container(now, 3, 64, -8, null, stick, diamond); // same items in another order
        boolean[] first = new boolean[27]; first[5] = true;
        container(before, 4, 64, -8, null, diamond, stick); container(now, 4, 64, -8, first, diamond); // unseen slot proves nothing
        container(before, 5, 64, -8, null, diamond); // not opened again
        entity(before, "a", "minecraft:cow", -5, -5); entity(now, "a", "minecraft:cow", 5, -5); // walked away
        entity(before, "b", "minecraft:armor_stand", -6, -6); entity(now, "c", "minecraft:item_frame", 325, 330);
        entity(before, "d", "minecraft:arrow", -6, -6); entity(before, "e", "minecraft:pig", 5000, 5000); // outside the second recording
        chunk(before, 40, 40, -64, 319); block(before, 645, 64, 645, "minecraft:dirt");
        chunk(now, 50, 50, -64, 319); block(now, 805, 64, 805, "minecraft:dirt");
        return new WorldScene[] { before, now };
    }

    private static void comparison() throws Exception {
        var scenes = revisions(0, 0, 0);
        double[] progress = new double[1];
        var result = RevisionComparison.compare(scenes[0], scenes[1], value -> { check(value >= progress[0] && value <= 1, "Progress only grows"); progress[0] = value; });
        verify(result, "same origin");
        check(progress[0] > 0.7, "Progress reaches the last shared chunk");
        var dimension = result.dimensions.getFirst();
        check(dimension.areas.size() == 2, "Neighbouring chunks form one place " + dimension.areas.size());
        var area = dimension.areas.getFirst();
        check(area.chunks() == 3 && area.minX() == -21 && area.maxX() == 2 && area.minZ() == -8 && area.maxZ() == -1 && area.minY() == 64 && area.maxY() == 65, "A place has the box of its changes " + area);
        check(dimension.areas.get(1).minX() == 325 && dimension.areas.get(1).minY() == 80, "The second place is separate");
        check(area.blocks().getFirst().id().equals("minecraft:stone_bricks"), "The most changed block leads");
        var reverse = RevisionComparison.compare(scenes[1], scenes[0], null).dimensions.getFirst();
        check(reverse.counts.built == 1 && reverse.counts.removed == 3 && reverse.counts.replaced == 1, "The other direction swaps built and torn down");
        check(RevisionComparison.compare(scenes[0], scenes[0], null).unchanged(), "A revision equals itself");
    }

    private static void verify(RevisionComparison result, String label) {
        var dimension = result.dimensions.getFirst();
        var counts = dimension.counts;
        check(counts.built == 3 && counts.removed == 1 && counts.replaced == 1 && counts.adjusted == 1 && counts.contents == 2,
                "Changes are counted " + label + " " + counts.built + "/" + counts.removed + "/" + counts.replaced + "/" + counts.adjusted + "/" + counts.contents);
        check(dimension.comparedChunks == 4 && dimension.changedChunks == 4 && dimension.newChunks == 1 && dimension.missingChunks == 1, "First visits are not built " + label);
        var logs = dimension.blocks.stream().filter(block -> block.id().equals("minecraft:oak_log")).findFirst().orElseThrow();
        var bricks = dimension.blocks.stream().filter(block -> block.id().equals("minecraft:stone_bricks")).findFirst().orElseThrow();
        check(logs.built() == 0 && logs.removed() == 2 && bricks.built() == 3 && bricks.removed() == 0, "Block types keep their direction " + label);
        check(dimension.blocks.stream().noneMatch(block -> block.id().contains("wheat") || block.id().contains("door") || block.id().contains("dirt") || block.id().contains("air")), "Growth, doors and new chunks are no building " + label);
        check(dimension.entities.size() == 2 && dimension.entities.get("minecraft:item_frame")[0] == 1 && dimension.entities.get("minecraft:armor_stand")[1] == 1, "Entities are followed by identity " + label);
    }

    private static void shiftedOrigin() throws Exception {
        var scenes = revisions(-37, 11, 90);
        verify(RevisionComparison.compare(scenes[0], scenes[1], null), "shifted origin");
    }

    private static void partialCoverage() throws Exception {
        WorldScene before = scene(), now = scene();
        chunk(before, 0, 0, 0, 100); chunk(now, 0, 0, 50, 319);
        block(before, 1, 20, 1, "minecraft:stone"); block(now, 1, 200, 1, "minecraft:stone"); block(now, 1, 60, 1, "minecraft:stone");
        var counts = RevisionComparison.compare(before, now, null).dimensions.getFirst().counts;
        check(counts.built == 1 && counts.removed == 0, "Only heights recorded in both revisions count");
        now.chunkSnapshots.get("0,0").status = ChunkCaptureStatus.PARTIAL;
        var partial = RevisionComparison.compare(before, now, null).dimensions.getFirst();
        check(partial.comparedChunks == 0 && partial.counts.changes() == 0 && partial.missingChunks == 1, "Unfinished chunks are not compared");
    }

    private static void dimensions() throws Exception {
        WorldScene before = scene(), now = scene(), nether = scene();
        nether.dimension = "minecraft:the_nether"; chunk(nether, 0, 0, 0, 100); block(nether, 1, 20, 1, "minecraft:stone");
        now.dimensions.put(nether.dimension, nether);
        var result = RevisionComparison.compare(before, now, null);
        check(result.dimensions.size() == 2 && result.unchanged() && result.dimensions.stream().anyMatch(d -> d.id.equals("minecraft:the_nether") && d.newChunks == 1), "A new dimension is recorded, not built");
        // The nether is the active dimension of the older revision.
        WorldScene old = scene(); old.dimension = "minecraft:the_nether"; chunk(old, 0, 0, 0, 100);
        WorldScene overworld = scene(); old.dimensions.put(overworld.dimension, overworld);
        check(RevisionComparison.compare(old, now, null).dimensions.getFirst().counts.built == 1, "Dimensions are matched by name, not by order");
    }

    private static void report() throws Exception {
        var scenes = revisions(0, 0, 0);
        scenes[0].minecraftVersion = "26.3";
        var result = RevisionComparison.compare(scenes[0], scenes[1], null);
        check(result.differentVersions, "Different game versions are noted");
        String text = RevisionReport.text(result, "Compare", "one", "two");
        check(text.contains("minecraft:overworld") && text.contains("+3") && text.contains("X 332") == false && text.contains("Z 330"), "The report names places and counts\n" + text);
        check(!text.contains("worldbinder.") && !text.contains("%s"), "The report is fully translated");
    }

    private static void storage(SceneLibrary library, Path root) throws Exception {
        check(ProjectRevisions.formatBytes(900).equals("900 B") && ProjectRevisions.formatBytes(1536).equals("1.5 KiB") && ProjectRevisions.formatBytes(20L << 30).equals("20 GiB"), "Sizes are readable");
        var folders = new ArrayList<Path>();
        String project = UUID.randomUUID().toString();
        for (int i = 1; i <= 5; i++) folders.add(save(library, project, "revision-" + i, i, "26.3"));
        Path other = save(library, project, "other-version", 1, "1.21.4");
        Path foreign = save(library, UUID.randomUUID().toString(), "foreign", 1, "26.3");
        library.refresh();
        var all = ProjectRevisions.of(library, project);
        check(all.size() == 6 && all.getFirst().number() == 5 && all.stream().allMatch(revision -> revision.kind() == Kind.WORLD && !revision.used()), "Fresh exports are unused revisions " + all);
        long expected; try (var files = Files.walk(folders.getFirst())) { expected = files.filter(Files::isRegularFile).mapToLong(file -> file.toFile().length()).sum(); }
        Path zip = folders.getFirst().resolveSibling("revision-1.zip");
        Files.write(zip, new byte[1000]);
        check(ProjectRevisions.read(library, folders.getFirst()).bytes() == expected + 1000, "The size covers the world and its ZIP");

        Files.writeString(folders.get(1).resolve("session.lock"), "\u2603"); // Minecraft opened revision 2
        Path region; try (var files = Files.walk(folders.get(2))) { region = files.filter(file -> file.toString().endsWith(".mca")).findFirst().orElseThrow(); }
        Files.setLastModifiedTime(region, FileTime.fromMillis(System.currentTimeMillis() + 3_600_000L)); // changed with another tool
        all = ProjectRevisions.of(library, project);
        check(used(all, folders.get(1)) && used(all, folders.get(2)) && !used(all, folders.get(0)), "Opened and changed worlds are recognised");
        check(ProjectRevisions.surplus(all, project, 0, List.of()).isEmpty(), "No limit removes nothing");
        check(ProjectRevisions.surplus(all, project, 1, List.of()).stream().map(Revision::path).toList().equals(List.of(folders.get(3), folders.get(0))), "Only untouched older worlds are surplus");
        check(ProjectRevisions.surplus(all, project, 1, List.of(folders.get(0))).size() == 1, "Protected worlds stay");
        var surplus = ProjectRevisions.surplus(all, project, 1, List.of());
        Files.writeString(folders.get(3).resolve("session.lock"), "\u2603"); // opened after the list was made
        check(ProjectRevisions.delete(library, surplus) == expected + 1000 && !Files.exists(folders.get(0)) && !Files.exists(zip) && Files.exists(folders.get(3)), "Every world is checked again before it is deleted");
        for (int i = 1; i < 5; i++) check(Files.exists(folders.get(i).resolve("level.dat")), "Revision " + (i + 1) + " is still there");
        Path newest = save(library, project, "revision-6", 6, "26.3");
        var cleanup = ProjectRevisions.cleanup(library, project, newest, 1);
        check(cleanup.revisions() == 1 && cleanup.bytes() > 0 && !Files.exists(folders.get(4)) && Files.exists(newest), "The limit applies after an export");
        check(Files.exists(other) && Files.exists(foreign), "Other versions and other projects are untouched");
        check(ProjectRevisions.cleanup(library, project, newest, 0).revisions() == 0, "No limit cleans nothing");
        var outside = save(library, project, root.resolve("outside"), 0, "26.3");
        check(ProjectRevisions.delete(library, List.of(ProjectRevisions.read(library, outside))) == 0 && Files.exists(outside), "Folders outside the save folder are never cleaned up");
        for (Path folder : List.of(folders.get(1), folders.get(2), folders.get(3), other, foreign, newest)) library.deleteArchive(folder);
    }

    private static boolean used(List<Revision> revisions, Path path) { return revisions.stream().anyMatch(revision -> revision.path().equals(path) && revision.used()); }

    private static Path save(SceneLibrary library, String project, String name, int number, String target) throws Exception {
        return save(library, project, WorldBinderPaths.MINECRAFT_SAVES.resolve(name), number, target);
    }
    private static Path save(SceneLibrary library, String project, Path folder, int number, String target) throws Exception {
        var scene = ProjectRegressionTest.fixture();
        scene.projectId = project; scene.revision = number; scene.targetMinecraftVersion = target;
        scene.updatedAt = java.time.Instant.ofEpochSecond(1_700_000_000L + number * 86_400L).toString();
        return library.saveWorldFolder(scene, folder);
    }

    private static void check(boolean condition, String message) { assertions++; if (!condition) throw new AssertionError(message); }
}
