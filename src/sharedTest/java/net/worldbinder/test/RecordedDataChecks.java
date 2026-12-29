package net.worldbinder.test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.equine.AbstractChestedHorse;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.ScoreHolder;
import net.worldbinder.WorldBinder;
import net.worldbinder.client.WorldBinderClient;
import net.worldbinder.compat.ClientCompat;
import net.worldbinder.compat.NbtCompat;
import net.worldbinder.compat.ReceivedChunks;
import net.worldbinder.config.WorldBinderConfig;
import net.worldbinder.io.WorldBinderPaths;
import net.worldbinder.render.WorldBinderWorldOverlay;
import net.worldbinder.scene.*;
import net.worldbinder.ui.WorldBinderExportScreen;
import net.worldbinder.ui.WorldBinderMapScreen;
import net.worldbinder.util.Lang;
import net.worldbinder.validation.ExportValidator;

/**
 * Data that is new in 1.9.0, received from a real integrated server and read back from the exported world in a running
 * game: trades, mount chests, menu progress, world border, scoreboard and outdated chunks. Both loaders run this.
 */
final class RecordedDataChecks {
    static final int CHUNK = 20;
    static final BlockPos STAND = new BlockPos(328, 101, 328);
    private static final BlockPos FURNACE = new BlockPos(328, 101, 331), BREWING = new BlockPos(329, 101, 331), CRAFTER = new BlockPos(327, 101, 331),
            LECTERN = new BlockPos(326, 101, 331), SIGN = new BlockPos(332, 101, 328), TRAPDOOR = new BlockPos(333, 101, 326), GOLD = new BlockPos(333, 101, 330),
            STAIRS = new BlockPos(334, 101, 334), FAR_CHANGE = new BlockPos(334, 101, 322);
    private static final long KEY = ProjectData.chunkKey(CHUNK, CHUNK);

    private final FeatureDriver driver;
    final String name = "features_" + UUID.randomUUID().toString().substring(0, 8);
    int checks;
    Path first, second;

    RecordedDataChecks(FeatureDriver driver) { this.driver = driver; }

    private void check(boolean condition, String message) { checks++; if (!condition) throw new AssertionError(message); }

    static void settings() {
        WorldBinder.replaceConfig(new WorldBinderConfig());
        var config = WorldBinder.config();
        config.targetMinecraftVersion = net.minecraft.SharedConstants.getCurrentVersion().name();
        config.crashRecovery = false; config.appendTimestampToArchiveName = false; config.confirmExistingWorld = false; config.includeServerResourcePack = false;
        config.captureMinY = 99; config.captureMaxY = 110; config.roamingRadiusChunks = 1; config.worldChunkOverlay = true; config.worldChunkOverlayRadius = 2;
        config.captureDefaults.multiDimension = false; config.messageMode = WorldBinderConfig.MessageMode.NONE;
    }

    void commands(String... commands) { driver.run(client -> ExpansionScenario.command(client, commands)); driver.ticks(3); }

    /** Runs on the server thread. The game thread never waits for it, which would lock up Fabric's test runner. */
    <T> T server(Function<MinecraftServer, T> action) {
        var result = new CompletableFuture<T>();
        driver.run(client -> {
            var server = client.getSingleplayerServer();
            server.execute(() -> { try { result.complete(action.apply(server)); } catch (Throwable error) { result.completeExceptionally(error); } });
        });
        driver.until("server task", 200, client -> result.isDone());
        return result.join();
    }

    private void block(BlockPos pos) {
        driver.run(client -> client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false)));
    }

    private static Entity find(Minecraft client, String type) {
        for (Entity entity : client.level.entitiesForRendering())
            if (type.equals(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString()) && entity.blockPosition().closerThan(STAND, 8)) return entity;
        return null;
    }

    private void entity(String type, boolean sneaking) {
        driver.until("received " + type, 200, client -> find(client, type) != null);
        driver.run(client -> {
            Entity entity = find(client, type);
            var input = client.player.input; var previous = input.keyPresses;
            try {
                input.keyPresses = new Input(false, false, false, false, false, sneaking, false);
                client.gameMode.interact(client.player, entity, new EntityHitResult(entity), InteractionHand.MAIN_HAND);
            } finally { input.keyPresses = previous; }
        });
    }

    private void closeMenu() {
        driver.run(client -> client.player.closeContainer());
        driver.until("closed menu", 100, client -> ClientCompat.screen(client) == null);
        driver.ticks(4);
    }

    private static WorldScene active() { return WorldBinderClient.capture().exportPreview(); }
    private static ContainerRecord contents(WorldScene scene, BlockPos pos) { return scene.containers.get(ContainerRecord.blockKey(pos.getX(), pos.getY(), pos.getZ())); }
    private static int data(ContainerRecord record, int id) { return record == null || record.data == null ? -1 : record.data.getOrDefault(id, -1); }

    private void menu(BlockPos pos, String what, Predicate<ContainerRecord> complete) {
        block(pos);
        driver.until(what, 200, client -> { var record = contents(active(), pos); return record != null && complete.test(record); });
        checks++;
        closeMenu();
    }

    private void prepareWorld() {
        driver.run(client -> {
            client.options.pauseOnLostFocus = false;
            ClientCompat.setScreen(client, null);
            settings();
        });
        commands("gamemode creative @a", "clear @a", "tp @a 328.5 160 328.5 0 0");
        // The player falls until the floor exists; blocks can only be placed in loaded chunks.
        driver.until("scenario chunks", 600, client -> ReceivedChunks.chunk(client.level, CHUNK - 1, CHUNK - 1) != null && ReceivedChunks.chunk(client.level, CHUNK + 1, CHUNK + 1) != null);
        commands("fill 304 100 304 351 100 351 stone", "fill 304 101 304 351 106 351 air",
                // Up to 26.2 a furnace only learns its cooking time when an item is put in, not from block data.
                "setblock 328 101 331 furnace", "item replace block 328 101 331 container.0 with raw_iron 32", "item replace block 328 101 331 container.1 with coal 3",
                "setblock 329 101 331 brewing_stand{Items:[{Slot:0b,id:\"minecraft:potion\",count:1,components:{\"minecraft:potion_contents\":{potion:\"minecraft:water\"}}},{Slot:3b,id:\"minecraft:nether_wart\",count:4},{Slot:4b,id:\"minecraft:blaze_powder\",count:2}]}",
                "setblock 327 101 331 crafter{disabled_slots:[I;4]}",
                "setblock 326 101 331 lectern[has_book=true]{Book:{id:\"minecraft:written_book\",count:1,components:{\"minecraft:written_book_content\":{pages:[\"One\",\"Two\",\"Three\"],title:\"QA\",author:\"QA\"}}},Page:1}",
                "setblock 332 101 328 oak_sign", "setblock 333 101 326 oak_trapdoor", "setblock 333 101 330 gold_block", "setblock 334 101 334 oak_stairs[facing=north]",
                "summon villager 330.5 101 328.5 {NoAI:1b,Silent:1b,Xp:10,VillagerData:{profession:\"minecraft:farmer\",level:2,type:\"minecraft:plains\"},Offers:{Recipes:[{buy:{id:\"minecraft:emerald\",count:9},sell:{id:\"minecraft:diamond\",count:1},maxUses:7,uses:2,xp:5,rewardExp:1b,priceMultiplier:0.05f,specialPrice:-2}]}}",
                "summon donkey 326.5 101 328.5 {NoAI:1b,Silent:1b,Tame:1b,ChestedHorse:1b,Items:[{Slot:0b,id:\"minecraft:emerald\",count:11},{Slot:14b,id:\"minecraft:book\",count:3}]}",
                "worldborder center 330.5 326.5", "worldborder set 5000", "worldborder warning distance 9",
                "scoreboard objectives add wbqa dummy \"QA Points\"", "scoreboard objectives setdisplay sidebar wbqa", "scoreboard players set QaPlayer wbqa 42",
                "team add wbred \"Red QA\"", "team modify wbred color red", "team join wbred QaPlayer", "tp @a 328.5 101 328.5 0 0");
        driver.until("player on the platform", 200, client -> client.player.blockPosition().equals(STAND) && client.player.onGround() && client.level.getBlockState(FURNACE).is(Blocks.FURNACE));
        driver.ticks(20);
    }

    /** Records the prepared area, checks every new kind of data and exports the first revision. */
    void recordFirst() {
        prepareWorld();
        driver.run(client -> WorldBinderClient.capture().startRoamingCapture(name));
        driver.until("first recording", 600, client -> recorded());

        entity("minecraft:villager", false);
        driver.until("received trades", 200, client -> !active().trades.isEmpty());
        driver.run(client -> {
            var trade = active().trades.values().iterator().next();
            check(trade.type.equals("minecraft:villager") && trade.level == 2 && trade.xp == 10, "Trades keep the villager's level and experience");
            check(trade.offers.contains("minecraft:diamond") && trade.offers.contains("maxUses:7") && trade.offers.contains("uses:2"), "Trades keep items and uses: " + trade.offers);
            check(!trade.offers.contains("specialPrice"), "The personal discount of the recording player is not stored");
        });
        closeMenu();

        entity("minecraft:donkey", true);
        driver.until("received donkey chest", 200, client -> active().containers.values().stream().anyMatch(record -> record.type.equals("minecraft:donkey")));
        driver.run(client -> {
            var chest = active().containers.values().stream().filter(record -> record.type.equals("minecraft:donkey")).findFirst().orElseThrow();
            check(chest.slotCount == 15 && chest.complete(), "The donkey chest has 15 known slots, without saddle and armor: " + chest.slotCount);
            check(chest.items.size() == 2 && chest.items.stream().anyMatch(item -> item.contains("minecraft:emerald") && item.contains("Slot:0b"))
                    && chest.items.stream().anyMatch(item -> item.contains("minecraft:book") && item.contains("Slot:14b")), "The donkey chest keeps items and slots: " + chest.items);
            check(!client.player.isPassenger(), "Opening the chest does not mount the donkey");
        });
        closeMenu();

        menu(FURNACE, "furnace progress", record -> data(record, 0) > 0 && data(record, 1) == 1600 && data(record, 2) > 0 && data(record, 3) == 200);
        menu(BREWING, "brewing progress", record -> data(record, 0) > 0 && data(record, 1) == 19);
        menu(CRAFTER, "disabled crafter slot", record -> data(record, 4) == 1 && data(record, 3) == 0);
        menu(LECTERN, "lectern book and page", record -> data(record, 0) == 1 && record.items.size() == 1 && record.items.getFirst().contains("Three"));

        outdatedChunks();
        first = save("first");
        driver.run(client -> firstArchive());
    }

    private static boolean recorded() {
        var capture = WorldBinderClient.capture();
        return capture.isCapturing() && capture.downloadedChunksView().contains(KEY) && !capture.cacheWritePending(KEY);
    }

    private static ChunkSnapshot snapshot() { return active().chunkSnapshots.get(CHUNK + "," + CHUNK); }

    private void outdatedChunks() {
        // Whatever the interactions above changed is recorded again first.
        driver.run(client -> WorldBinderClient.capture().rescanStaleChunks());
        driver.until("no outdated chunk before the changes", 400, client -> WorldBinderClient.capture().staleChunks() == 0 && recorded());

        commands("setblock 333 101 326 oak_trapdoor[open=true]");
        driver.until("opened trapdoor", 100, client -> client.level.getBlockState(TRAPDOOR).toString().contains("open=true"));
        driver.ticks(5);
        driver.run(client -> check(WorldBinderClient.capture().staleChunks() == 0, "An opened trapdoor does not make a chunk outdated"));

        commands("setblock 333 101 330 diamond_block");
        driver.until("outdated mark after a block change", 100, client -> WorldBinderClient.capture().staleChunks() == 1);
        driver.run(client -> {
            check(snapshot().isStale() && snapshot().isDone(), "The recorded chunk stays valid but is marked");
            check(WorldBinderWorldOverlay.frames(WorldBinderClient.capture(), CHUNK, CHUNK, 1).stream()
                    .anyMatch(frame -> frame.chunkX() == CHUNK && frame.chunkZ() == CHUNK && frame.state() == WorldBinderWorldOverlay.State.STALE), "The chunk frame shows the outdated state");
            WorldBinder.config().map3d = false;
            ClientCompat.setScreen(client, new WorldBinderMapScreen(null));
        });
        driver.ticks(20);
        driver.shot("feature-map-outdated");
        driver.run(client -> {
            ClientCompat.setScreen(client, null);
            check(WorldBinderClient.capture().rescanStaleChunks(), "Outdated chunks can be recorded again");
        });
        driver.until("manual rescan", 400, client -> WorldBinderClient.capture().staleChunks() == 0 && recorded());

        commands("data merge block 332 101 328 {front_text:{messages:[\"First text\",\"\",\"\",\"\"]}}");
        driver.until("outdated mark after a sign change", 100, client -> WorldBinderClient.capture().staleChunks() == 1);
        driver.run(client -> {
            snapshot().lastScannedAtMillis -= 60_000L; // Skips only the pause between two automatic rescans.
            WorldBinder.config().autoRescanStaleChunks = true;
        });
        driver.until("automatic rescan", 600, client -> WorldBinderClient.capture().staleChunks() == 0 && recorded());
        driver.run(client -> WorldBinder.config().autoRescanStaleChunks = false);
        checks += 3;

        // A change made while the chunk is out of view is only visible in its fingerprint.
        driver.run(client -> WorldBinderClient.capture().togglePause());
        commands("tp @a 1800.5 140 1800.5");
        driver.until("chunk out of view", 600, client -> ReceivedChunks.chunk(client.level, CHUNK, CHUNK) == null);
        server(server -> { server.overworld().getChunk(CHUNK, CHUNK); return server.overworld().setBlock(FAR_CHANGE, Blocks.LAPIS_BLOCK.defaultBlockState(), 3); });
        commands("tp @a 328.5 101 328.5 0 0");
        driver.until("outdated mark after returning", 600, client -> WorldBinderClient.capture().staleChunks() == 1 && snapshot().isStale());
        driver.run(client -> {
            WorldBinderClient.capture().togglePause();
            check(WorldBinderClient.capture().rescanStaleChunks(), "The changed chunk can be recorded again after returning");
        });
        driver.until("rescan after returning", 400, client -> WorldBinderClient.capture().staleChunks() == 0 && recorded());
    }

    private Path save(String what) {
        driver.run(client -> { ClientCompat.setScreen(client, null); WorldBinderClient.capture().abortQueueAndSaveNow(); });
        String label = "worldbinder.export.review.export";
        driver.until("export review of the " + what + " revision", 600, client -> ClientCompat.screen(client) instanceof WorldBinderExportScreen && ReleaseFeatureUi.click(client, Lang.string(label)));
        driver.until("export of the " + what + " revision", 1200, client -> !WorldBinderClient.capture().isCapturing() && !WorldBinderClient.capture().isSaving());
        Path[] saved = {null};
        driver.run(client -> {
            ClientCompat.setScreen(client, null);
            saved[0] = newest();
            try {
                var report = ExportValidator.validate(WorldBinderClient.scenes().read(saved[0]), saved[0]);
                check(report.filesValid, "The exported files of the " + what + " revision are valid");
            } catch (java.io.IOException error) { throw new AssertionError(error); }
        });
        return saved[0];
    }

    /** The newest world of this scenario. */
    private Path newest() {
        var library = WorldBinderClient.scenes();
        library.refresh();
        return library.scenes().stream().filter(path -> Files.isDirectory(path) && !path.equals(first) && path.getFileName().toString().startsWith(name))
                .findFirst().orElseThrow(() -> new AssertionError("No exported world of " + name + " in " + library.scenes()));
    }

    private static boolean has(WorldScene scene, BlockPos pos, String id) {
        return scene.blocks.stream().anyMatch(block -> scene.originX + block.x == pos.getX() && scene.originY + block.y == pos.getY() && scene.originZ + block.z == pos.getZ() && block.state.startsWith(id));
    }

    private void firstArchive() {
        try {
            var scene = WorldBinderClient.scenes().read(first);
            check(scene.trades.size() == 1 && scene.containers.size() == 5, "Archive keeps trades and all opened menus: " + scene.containers.keySet());
            check(data(contents(scene, FURNACE), 1) == 1600 && data(contents(scene, BREWING), 1) == 19, "Archive keeps menu progress");
            check(scene.worldBorder != null && scene.worldBorder.size == 5000 && scene.worldBorder.centerX == 330.5 && scene.worldBorder.centerZ == 326.5 && scene.worldBorder.warningBlocks == 9, "Archive keeps the received world border");
            check(scene.scoreboardNbt != null && scene.scoreboardNbt.contains("wbqa") && scene.scoreboardNbt.contains("QaPlayer") && scene.scoreboardNbt.contains("wbred"), "Archive keeps scoreboard and teams: " + scene.scoreboardNbt);
            check(has(scene, GOLD, "minecraft:diamond_block") && has(scene, FAR_CHANGE, "minecraft:lapis_block"), "Rescanned chunks contain the changed blocks");
            check(scene.blocks.stream().anyMatch(block -> block.state.contains("oak_sign") && block.blockEntityNbt != null && block.blockEntityNbt.contains("First text")), "The automatic rescan recorded the new sign text");
            check(scene.chunkSnapshots.values().stream().noneMatch(ChunkSnapshot::isStale), "No outdated chunk remains in the archive");
        } catch (java.io.IOException error) { throw new AssertionError(error); }
    }

    /** Continues the project with known changes, so that the comparison has exact expected numbers. */
    void recordSecond() {
        driver.run(client -> WorldBinderClient.capture().continueRecovery(first));
        driver.until("continued project", 600, client -> WorldBinderClient.capture().isCapturing());
        driver.ticks(20);
        commands("fill 322 101 322 324 101 324 emerald_block", "setblock 333 101 330 air", "setblock 322 100 330 oak_planks", "setblock 334 101 334 oak_stairs[facing=south]",
                "data merge block 332 101 328 {front_text:{messages:[\"Second text\",\"\",\"\",\"\"]}}", "setblock 333 101 326 oak_trapdoor[open=false]",
                "summon armor_stand 330.5 101 333.5 {NoGravity:1b}");
        driver.until("outdated mark in the continued project", 200, client -> WorldBinderClient.capture().staleChunks() >= 1 && find(client, "minecraft:armor_stand") != null);
        driver.ticks(10);
        driver.run(client -> check(WorldBinderClient.capture().rescanStaleChunks(), "A continued project can record outdated chunks again"));
        driver.until("rescan of the continued project", 400, client -> WorldBinderClient.capture().staleChunks() == 0 && recorded());
        second = save("second");
        driver.run(client -> {
            check(Files.isDirectory(first) && !second.equals(first), "A new revision leaves the previous world in place");
            try {
                var before = WorldBinderClient.scenes().read(first); var now = WorldBinderClient.scenes().read(second);
                check(now.projectId.equals(before.projectId) && now.revision == before.revision + 1, "Both worlds are consecutive revisions of one project");
                check(now.trades.size() == 1 && now.containers.size() == before.containers.size() && now.scoreboardNbt != null && now.worldBorder != null, "The continued project keeps the data of closed menus");
            } catch (java.io.IOException error) { throw new AssertionError(error); }
        });
    }

    /** The exported world runs in Minecraft: the integrated server has to know everything that was recorded. */
    void openedExport() {
        driver.until("opened export", 1200, client -> client.level != null && client.player != null && ReceivedChunks.chunk(client.level, CHUNK, CHUNK) != null);
        var seen = server(server -> {
            var level = server.overworld();
            level.getChunk(CHUNK, CHUNK);
            return Map.of("furnace", saved(server, FURNACE), "brewing", saved(server, BREWING), "crafter", saved(server, CRAFTER), "lectern", saved(server, LECTERN), "sign", saved(server, SIGN));
        });
        var furnace = seen.get("furnace");
        check(furnace.getInt("lit_total_time").orElse(0) == 1600 && furnace.getInt("lit_time_remaining").orElse(0) > 0 && furnace.getInt("cooking_total_time").orElse(0) == 200, "The furnace keeps burning in the exported world: " + furnace);
        check(furnace.toString().contains("minecraft:raw_iron"), "The furnace keeps its items");
        check(seen.get("brewing").getInt("Fuel").orElse(0) == 19 && seen.get("brewing").getInt("BrewTime").orElse(0) > 0, "The brewing stand continues in the exported world: " + seen.get("brewing"));
        check(java.util.Arrays.equals(seen.get("crafter").getIntArray("disabled_slots").orElse(new int[0]), new int[]{4}), "The crafter keeps its disabled slot: " + seen.get("crafter"));
        check(seen.get("lectern").getInt("Page").orElse(0) == 1 && seen.get("lectern").toString().contains("Three"), "The lectern keeps book and page: " + seen.get("lectern"));
        check(seen.get("sign").toString().contains("Second text"), "The sign shows the text of the newest revision");

        driver.until("received exported villager and donkey", 400, client -> find(client, "minecraft:villager") != null && find(client, "minecraft:donkey") != null);
        List<String> problems = server(server -> {
            var found = new java.util.ArrayList<String>();
            int villagers = 0, donkeys = 0;
            for (Entity entity : server.overworld().getAllEntities()) {
                if (entity instanceof Villager villager) {
                    villagers++;
                    var offers = villager.getOffers();
                    if (offers.size() != 1 || !BuiltInRegistries.ITEM.getKey(offers.getFirst().getResult().getItem()).toString().equals("minecraft:diamond")
                            || offers.getFirst().getMaxUses() != 7 || offers.getFirst().getUses() != 2 || offers.getFirst().getSpecialPriceDiff() != 0) found.add("offers " + offers);
                    if (villager.getVillagerData().level() != 2 || !villager.getVillagerData().profession().getRegisteredName().equals("minecraft:farmer")) found.add("profession " + villager.getVillagerData());
                } else if (entity instanceof AbstractChestedHorse donkey) {
                    donkeys++;
                    if (!donkey.hasChest()) found.add("donkey without chest");
                    var slot = donkey.getSlot(500);
                    var last = donkey.getSlot(514);
                    if (slot == null || slot.get().getCount() != 11 || last == null || last.get().getCount() != 3) found.add("donkey chest " + (slot == null ? null : slot.get()) + " / " + (last == null ? null : last.get()));
                }
            }
            if (villagers != 1 || donkeys != 1) found.add(villagers + " villagers, " + donkeys + " donkeys");
            var border = server.overworld().getWorldBorder();
            if (border.getSize() != 5000 || border.getCenterX() != 330.5 || border.getCenterZ() != 326.5 || border.getWarningBlocks() != 9) found.add("border " + border.getCenterX() + " " + border.getCenterZ() + " " + border.getSize());
            var board = server.getScoreboard();
            var objective = board.getObjective("wbqa");
            var score = objective == null ? null : board.getPlayerScoreInfo(ScoreHolder.forNameOnly("QaPlayer"), objective);
            if (score == null || score.value() != 42 || !objective.getDisplayName().getString().equals("QA Points")) found.add("score " + score);
            var team = board.getPlayerTeam("wbred");
            if (team == null || !team.getPlayers().contains("QaPlayer")) found.add("team " + team);
            return found;
        });
        check(problems.isEmpty(), "The exported world keeps trades, mount chest, world border and scoreboard: " + problems);
        checks += 5;
        driver.shot("feature-export-opened");
    }

    private static CompoundTag saved(MinecraftServer server, BlockPos pos) {
        var entity = server.overworld().getBlockEntity(pos);
        if (entity == null) throw new AssertionError("Missing block entity at " + pos + ": " + server.overworld().getBlockState(pos));
        return NbtCompat.saveWithFullMetadata(entity, server.registryAccess());
    }
}
