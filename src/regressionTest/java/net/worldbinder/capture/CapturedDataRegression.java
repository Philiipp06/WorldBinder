package net.worldbinder.capture;

import com.mojang.datafixers.DSL;
import com.mojang.serialization.Dynamic;
import net.minecraft.ChatFormatting;
import net.minecraft.SharedConstants;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.util.datafix.fixes.References;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.scores.*;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;
import net.worldbinder.export.common.*;
import net.worldbinder.scene.*;
import net.worldbinder.validation.ExportValidator;
import net.worldbinder.version.TargetMinecraftVersion;
import java.nio.file.*;
import java.util.*;

/** Trades, mounts, progress, world border and scoreboard; older targets are upgraded by Minecraft's own data fixers and compared. */
final class CapturedDataRegression {
    private static final int CURRENT = SharedConstants.getCurrentVersion().dataVersion().version();
    private static final String VILLAGER = "11111111-0000-0000-0000-000000000001", DONKEY = "11111111-0000-0000-0000-000000000002", HORSE = "11111111-0000-0000-0000-000000000003";
    private static int assertions;

    private CapturedDataRegression() {}

    /** {@code createLookup} up to 26.2, {@code createWorldLookup} from 26.3; the suite also runs on older game classes. */
    private static net.minecraft.core.HolderLookup.Provider vanillaRegistries() throws ReflectiveOperationException {
        var type = net.minecraft.data.registries.VanillaRegistries.class;
        java.lang.reflect.Method factory;
        try { factory = type.getMethod("createWorldLookup"); }
        catch (NoSuchMethodException older) { factory = type.getMethod("createLookup"); }
        return (net.minecraft.core.HolderLookup.Provider) factory.invoke(null);
    }

    static int run(SceneLibrary library, Path root) throws Exception {
        assertions = 0;
        var lookup = vanillaRegistries();
        net.minecraft.core.registries.BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(lookup).forEach(pending -> pending.apply());
        var ops = lookup.createSerializationContext(NbtOps.INSTANCE);
        WorldScene scene = scene();
        scene.scoreboardNbt = WorldStateCapture.scoreboard(scoreboard(), ops);
        var border = new WorldBorder();
        border.setCenter(120.5, -64); border.setSize(500); border.setWarningBlocks(9); border.setWarningTime(300);
        scene.worldBorder = WorldStateCapture.border(border);
        check(scene.worldBorder.centerX == 120.5 && scene.worldBorder.size == 500 && scene.worldBorder.lerpTarget == 500 && scene.worldBorder.lerpTime == 0, "A resting border is recorded with its own size as target");
        check(WorldStateCapture.scoreboard(new Scoreboard(), ops) == null, "An empty scoreboard is no recorded scoreboard");
        ProjectData.discoverMapIds(scene);
        check(scene.mapIds.contains(42), "Maps sold by a villager are found");

        for (String target : List.of("26.4.1", "26.3", "26.2", "26.1", "1.21.5", "1.21.4", "1.20.6", "1.20.4", "1.16.5", "1.14.4", "1.13.2")) {
            int version = TargetMinecraftVersion.resolve(target).effectiveDataVersion();
            scene.targetMinecraftVersion = target;
            Path folder = library.saveWorldFolder(scene, root.resolve("data-" + target));
            WorldScene read = library.read(folder);
            check(read.trades.size() == 1 && read.worldBorder.warningBlocks == 9 && read.scoreboardNbt.equals(scene.scoreboardNbt)
                    && read.containers.get(ContainerRecord.blockKey(4, 64, 4)).data.get(2) == 120, "Trades, border, scoreboard and progress survive the archive " + target);
            var report = ExportValidator.validate(read, folder);
            check(report.filesValid, "Exported extra data passes read-back " + target + " " + report.errors.stream().map(e -> e.render()).toList());
            border(folder, version, target);
            scoreboard(scene, folder, version, target, ops);
            entities(scene, version, target, ops);
            blocks(scene, version, target);
        }
        tampering(library, scene, root);
        merging();
        longNames();
        for (String text : List.of("[Shop]", "[1]", "[]", "{x}", "{}", "[R] ", "\"open"))
            check(ItemDataConverter.textJson(StringTag.valueOf(text)).equals(new com.google.gson.JsonPrimitive(text).toString()), "Plain text stays plain text: " + text);
        for (String json : List.of("{\"text\":\"a\"}", "[\"a\",{\"text\":\"b\"}]", "\"a\""))
            check(ItemDataConverter.textJson(StringTag.valueOf(json)).equals(json), "JSON text of older archives is kept: " + json);
        return assertions;
    }

    private static void border(Path folder, int version, String target) throws Exception {
        if (version >= 4786) {
            CompoundTag data = read(folder.resolve("dimensions/minecraft/overworld/data/minecraft/world_border.dat")).getCompound("data").orElseThrow();
            var settings = WorldBorder.Settings.CODEC.parse(NbtOps.INSTANCE, data).getOrThrow();
            check(settings.centerX() == 120.5 && settings.size() == 500 && settings.warningTime() == 300, "Minecraft reads the exported world border " + target + " " + settings);
        } else {
            CompoundTag level = read(folder.resolve("level.dat")).getCompound("Data").orElseThrow();
            check(level.getDouble("BorderCenterX").orElse(0D) == 120.5 && level.getDouble("BorderSize").orElse(0D) == 500 && level.getDouble("BorderWarningTime").orElse(0D) == 15, "Older targets keep the border in level.dat " + target);
        }
    }

    private static void scoreboard(WorldScene scene, Path folder, int version, String target, com.mojang.serialization.DynamicOps<Tag> ops) throws Exception {
        CompoundTag file = read(ExportSavedDataWriter.scoreboardFile(folder, version));
        check(file.getInt("DataVersion").orElse(-1) == version, "Scoreboard names its version " + target);
        var fixed = (CompoundTag) upgrade(References.SAVED_DATA_SCOREBOARD, file, version).getCompound("data").orElseThrow();
        var packed = ScoreboardSaveData.Packed.CODEC.parse(ops, fixed).getOrThrow();
        var wanted = ScoreboardSaveData.Packed.CODEC.parse(ops, AuxiliaryDataWriter.parse(scene.scoreboardNbt)).getOrThrow();
        check(packed.objectives().size() == 1 && packed.scores().size() == 2 && packed.teams().size() == 2, "Minecraft reads objectives, scores and teams " + target);
        check(packed.displaySlots().equals(wanted.displaySlots()) && packed.displaySlots().size() == 2, "Display slots survive " + target + " " + packed.displaySlots());
        check(packed.teams().equals(wanted.teams()), "Teams with colors, prefixes and members are identical " + target);
        check(packed.objectives().getFirst().displayName().equals(wanted.objectives().getFirst().displayName()), "Objective title survives " + target);
        check(new HashSet<>(packed.scores().stream().map(s -> s.owner() + s.score().value()).toList()).equals(Set.of("Alice12", "Bob-3")), "Scores survive " + target);
    }

    private static void entities(WorldScene scene, int version, String target, com.mojang.serialization.DynamicOps<Tag> ops) {
        CompoundTag villager = entity(scene, 0, version);
        var offers = MerchantOffers.CODEC.parse(ops, villager.get("Offers")).getOrThrow();
        check(offers.size() == 2 && offers.get(0).getUses() == 3 && offers.get(0).getMaxUses() == 16 && offers.get(1).getMaxUses() == 4, "Minecraft reads both trades " + target);
        check(offers.get(0).getResult().getCount() == 1 && offers.get(0).getItemCostA().count() == 20 && offers.get(1).getItemCostB().isPresent(), "Prices and results survive " + target);
        check(offers.get(1).getResult().has(net.minecraft.core.component.DataComponents.MAP_ID), "Item data of a sold map survives " + target);
        check(villager.getInt("Xp").orElse(0) >= 1, "A recorded villager keeps its profession " + target);
        if (version >= 1952) check(villager.getCompound("VillagerData").orElseThrow().getString("profession").orElse("").equals("minecraft:librarian"), "Profession survives " + target);
        else check(WorldExportEngine.normalizedEntityNbt(scene, scene.entities.getFirst()).getInt("Career").orElse(0) == 1, "1.13 receives profession numbers");
        CompoundTag donkey = entity(scene, 1, version);
        var items = donkey.getList("Items").orElseThrow();
        check(items.size() == 2 && ((CompoundTag) items.get(0)).getByte("Slot").orElse((byte) -1) == 0 && ((CompoundTag) items.get(1)).getByte("Slot").orElse((byte) -1) == 14,
                "Donkey chest keeps its slots after Minecraft's upgrade " + target + " " + items);
        check(donkey.getBooleanOr("ChestedHorse", false), "Donkey keeps its chest " + target);
        CompoundTag equipment = entity(scene, 2, version).getCompound("equipment").orElseThrow();
        check(equipment.getCompound("saddle").orElseThrow().getString("id").orElse("").equals("minecraft:saddle")
                && equipment.getCompound("body").orElseThrow().getString("id").orElse("").equals("minecraft:diamond_horse_armor"), "Saddle and horse armor survive " + target + " " + equipment);
    }

    private static void blocks(WorldScene scene, int version, String target) {
        CompoundTag furnace = block(scene, 4, version);
        check(furnace.getIntOr("lit_time_remaining", 0) == 900 && furnace.getIntOr("cooking_time_spent", 0) == 120 && furnace.getIntOr("cooking_total_time", 0) == 200, "Furnace progress survives " + target + " " + furnace);
        CompoundTag stand = block(scene, 5, version);
        check(stand.getIntOr("BrewTime", 0) == 250 && stand.getIntOr("Fuel", 0) == 17, "Brewing progress survives " + target);
        if (version >= 1952) {
            CompoundTag lectern = block(scene, 6, version);
            check(lectern.getIntOr("Page", 0) == 3 && lectern.getCompound("Book").orElseThrow().getString("id").orElse("").equals("minecraft:written_book"), "Lectern keeps book and page " + target);
        }
        if (version >= 3698) check(Arrays.equals(block(scene, 7, version).getIntArray("disabled_slots").orElseThrow(), new int[]{1, 8}), "Disabled crafter slots survive " + target);
    }

    private static CompoundTag entity(WorldScene scene, int index, int version) {
        return upgrade(References.ENTITY, WorldExportEngine.normalizedEntityNbt(scene, scene.entities.get(index)), version);
    }

    private static CompoundTag block(WorldScene scene, int at, int version) {
        var record = scene.blocks.stream().filter(b -> b.x == at).findFirst().orElseThrow();
        CompoundTag nbt = BlockEntityDataConverter.convert(AuxiliaryDataWriter.parse(record.blockEntityNbt), version);
        CapturedContents.block(nbt, scene.containers.get(ContainerRecord.blockKey(at, 64, at)), version);
        return upgrade(References.BLOCK_ENTITY, nbt, version);
    }

    private static CompoundTag upgrade(DSL.TypeReference type, CompoundTag nbt, int version) {
        return (CompoundTag) DataFixers.getDataFixer().update(type, new Dynamic<Tag>(NbtOps.INSTANCE, nbt), version, CURRENT).getValue();
    }

    private static void tampering(SceneLibrary library, WorldScene scene, Path root) throws Exception {
        scene.targetMinecraftVersion = "26.3";
        Path folder = library.saveWorldFolder(scene, root.resolve("data-tampered"));
        for (String name : List.of("data/minecraft/scoreboard.dat", "dimensions/minecraft/overworld/data/minecraft/world_border.dat")) {
            Path file = folder.resolve(name); byte[] original = Files.readAllBytes(file);
            CompoundTag broken = read(file); CompoundTag data = broken.getCompound("data").orElseThrow();
            if (name.contains("scoreboard")) data.put("Teams", new ListTag()); else data.putDouble("size", 7);
            NbtIo.writeCompressed(broken, file);
            check(!ExportValidator.validate(scene, folder).filesValid, "Read-back detects a changed file: " + name);
            Files.write(file, original);
        }
        check(ExportValidator.validate(scene, folder).filesValid, "Restored files validate again");
        WorldScene untraded = library.read(folder); untraded.trades.clear();
        check(ExportValidator.validate(untraded, folder).warnings.stream().anyMatch(w -> w.render().contains("trades")), "Villagers without opened trades are reported");
        untraded.containers.remove(ContainerRecord.entityKey(DONKEY));
        check(ExportValidator.validate(untraded, folder).unknownContainers == ExportValidator.validate(scene, folder).unknownContainers + 1, "An unopened donkey chest counts as unknown");
    }

    private static void merging() {
        var before = container("minecraft:furnace", 3, Map.of(0, 5, 2, 7)); var now = container("minecraft:furnace", 3, Map.of(2, 9));
        check(ContainerMerging.merge(before, now, ContainerMerging.Strategy.OVERWRITE).data.equals(Map.of(0, 5, 2, 9)), "Newer progress replaces older progress");
        check(ContainerMerging.merge(before, now, ContainerMerging.Strategy.FILL_MISSING).data.equals(Map.of(0, 5, 2, 7)), "Filling gaps keeps known progress");
        check(ContainerMerging.merge(container("minecraft:chest", 27, null), container("minecraft:chest", 27, null), ContainerMerging.Strategy.OVERWRITE).data == null, "Containers without progress stay without it");
    }

    private static void longNames() {
        String snbt = "{Objectives:[{Name:\"a_very_long_objective_1\",DisplayName:\"x\"},{Name:\"a_very_long_objective_2\",DisplayName:\"y\"}],PlayerScores:[{Name:\"A\",Objective:\"a_very_long_objective_2\",Score:1}],Teams:[],DisplaySlots:{sidebar:\"a_very_long_objective_2\"}}";
        WorldScene scene = new WorldScene(); scene.scoreboardNbt = snbt;
        CompoundTag old = ExportSavedDataWriter.scoreboardData(scene, 2586);
        var objectives = old.getList("Objectives").orElseThrow();
        String first = ((CompoundTag) objectives.get(0)).getString("Name").orElse(""), second = ((CompoundTag) objectives.get(1)).getString("Name").orElse("");
        check(first.length() == 16 && second.length() == 16 && !first.equals(second), "Long objective names become unique 16-character names");
        check(((CompoundTag) old.getList("PlayerScores").orElseThrow().getFirst()).getString("Objective").orElse("").equals(second)
                && old.getCompound("DisplaySlots").orElseThrow().getString("slot_1").orElse("").equals(second), "Scores and display follow a shortened objective");
        check(ExportSavedDataWriter.scoreboardData(scene, 5023).toString().contains("a_very_long_objective_1"), "Current versions keep long names");
    }

    /** Team colors are {@code ChatFormatting} in 26.1 and an optional {@code TeamColor} from 26.2. */
    private static void colorRed(PlayerTeam team) {
        try {
            for (var method : PlayerTeam.class.getMethods()) if (method.getName().equals("setColor")) {
                if (method.getParameterTypes()[0] == ChatFormatting.class) method.invoke(team, ChatFormatting.RED);
                else method.invoke(team, Optional.of(Class.forName("net.minecraft.world.scores.TeamColor").getField("RED").get(null)));
                return;
            }
            throw new AssertionError("No team color setter");
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static Scoreboard scoreboard() {
        var board = new Scoreboard();
        var kills = board.addObjective("kills", ObjectiveCriteria.DUMMY, Component.literal("Most kills").withStyle(ChatFormatting.GOLD), ObjectiveCriteria.RenderType.INTEGER, false, null);
        board.getOrCreatePlayerScore(ScoreHolder.forNameOnly("Alice"), kills).set(12);
        board.getOrCreatePlayerScore(ScoreHolder.forNameOnly("Bob"), kills).set(-3);
        board.setDisplayObjective(DisplaySlot.SIDEBAR, kills); board.setDisplayObjective(DisplaySlot.TEAM_RED, kills);
        var red = board.addPlayerTeam("red"); colorRed(red); red.setPlayerPrefix(Component.literal("[R] ")); red.setAllowFriendlyFire(false);
        red.setNameTagVisibility(Team.Visibility.HIDE_FOR_OTHER_TEAMS); red.setCollisionRule(Team.CollisionRule.NEVER);
        board.addPlayerToTeam("Alice", red); board.addPlayerTeam("plain");
        return board;
    }

    private static WorldScene scene() {
        WorldScene scene = ProjectRegressionTest.fixture();
        // The client's own copy of a block entity holds zeros under the current names.
        block(scene, 4, "minecraft:furnace[facing=north,lit=true]", "minecraft:furnace", "lit_time_remaining:0,lit_total_time:0,cooking_time_spent:0,cooking_total_time:0,Items:[]", 3, Map.of(0, 900, 1, 1600, 2, 120, 3, 200), "{Slot:0b,id:\"minecraft:raw_iron\",count:5}");
        block(scene, 5, "minecraft:brewing_stand[has_bottle_0=true,has_bottle_1=false,has_bottle_2=false]", "minecraft:brewing_stand", "BrewTime:0,Fuel:0,Items:[]", 5, Map.of(0, 250, 1, 17, 2, 400, 3, 20), "{Slot:0b,id:\"minecraft:potion\",count:1}");
        block(scene, 6, "minecraft:lectern[facing=north,has_book=true,powered=false]", "minecraft:lectern", "", 1, Map.of(0, 3), "{Slot:0b,id:\"minecraft:written_book\",count:1}");
        block(scene, 7, "minecraft:crafter[crafting=false,orientation=north_up,triggered=false]", "minecraft:crafter", "crafting_ticks_remaining:0,Items:[]", 9, Map.of(1, 1, 8, 1, 9, 0), "{Slot:0b,id:\"minecraft:diamond\",count:2}");
        entity(scene, VILLAGER, "minecraft:villager", "VillagerData:{type:\"minecraft:plains\",profession:\"minecraft:librarian\",level:2},Xp:0");
        entity(scene, DONKEY, "minecraft:donkey", "ChestedHorse:1b,Tame:1b,Items:[]");
        entity(scene, HORSE, "minecraft:horse", "Tame:1b,equipment:{saddle:{id:\"minecraft:saddle\",count:1},body:{id:\"minecraft:diamond_horse_armor\",count:1}}");
        var trade = new TradeRecord(); trade.type = "minecraft:villager"; trade.level = 2; trade.xp = 0; trade.observedAt = 1;
        trade.offers = "{Recipes:[{buy:{id:\"minecraft:paper\",count:20},sell:{id:\"minecraft:emerald\",count:1},uses:3,maxUses:16,xp:2,priceMultiplier:0.05f},"
                + "{buy:{id:\"minecraft:emerald\",count:7},buyB:{id:\"minecraft:compass\",count:1},sell:{id:\"minecraft:filled_map\",count:1,components:{\"minecraft:map_id\":42}}}]}";
        scene.trades.put(VILLAGER, trade);
        var chest = container("minecraft:donkey", 15, null); chest.items.add("{Slot:0b,id:\"minecraft:apple\",count:4}"); chest.items.add("{Slot:14b,id:\"minecraft:stick\",count:9}");
        scene.containers.put(ContainerRecord.entityKey(DONKEY), chest);
        return scene;
    }

    private static void block(WorldScene scene, int at, String state, String id, String nbt, int slots, Map<Integer, Integer> data, String item) {
        scene.blocks.add(new BlockRecord(at, 64, at, state, true, "{id:\"" + id + "\"" + (nbt.isEmpty() ? "" : "," + nbt) + "}"));
        var record = container(id, slots, data); record.items.add(item);
        scene.containers.put(ContainerRecord.blockKey(at, 64, at), record);
    }

    private static void entity(WorldScene scene, String uuid, String type, String nbt) {
        var entity = new EntityRecord(); entity.uuid = uuid; entity.type = type; entity.x = 8.5; entity.y = 65; entity.z = 8.5;
        entity.fullNbt = "{id:\"" + type + "\"," + nbt + "}";
        scene.entities.add(entity);
    }

    private static ContainerRecord container(String type, int slots, Map<Integer, Integer> data) {
        var record = new ContainerRecord(); record.type = type; record.slotCount = slots; record.observedAt = 1; record.data = data == null ? null : new TreeMap<>(data); return record;
    }

    private static CompoundTag read(Path file) throws Exception { return NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()); }
    private static void check(boolean condition, String message) { assertions++; if (!condition) throw new AssertionError(message); }
}
