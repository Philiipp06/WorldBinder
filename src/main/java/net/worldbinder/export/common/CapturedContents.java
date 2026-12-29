package net.worldbinder.export.common;

import net.minecraft.nbt.*;
import net.worldbinder.scene.*;
import java.util.*;

/** Puts separately received menu data (items, progress, trades) into exported block entities and entities. */
public final class CapturedContents {
    /** Chests of donkeys, mules and llamas count their slots from 0; before, slots 0 and 1 belonged to saddle and armor. */
    private static final int ZERO_BASED_MOUNT_CHESTS = 3809;
    private static final int FURNACE_NAMES = 4181;
    /** 26.3 stores the totals of a brewing stand and wider numbers. */
    private static final int BREWING_TOTALS = 5023;
    /** 1.14 replaced profession and career numbers. */
    private static final int VILLAGE_AND_PILLAGE = 1952;

    private CapturedContents() {}

    public static void block(CompoundTag nbt, ContainerRecord contents, int version) {
        if (contents == null) return;
        if (contents.type.equals("minecraft:lectern")) { lectern(nbt, contents, version); return; }
        nbt.put("Items", ItemDataConverter.items(contents, version, nbt.getList("Items").orElseGet(ListTag::new)));
        nbt.remove("LootTable"); nbt.remove("LootTableSeed");
        switch (contents.type) {
            case "minecraft:furnace", "minecraft:blast_furnace", "minecraft:smoker" -> furnace(nbt, contents, version);
            case "minecraft:brewing_stand" -> brewing(nbt, contents, version);
            case "minecraft:crafter" -> crafter(nbt, contents);
            default -> {}
        }
    }

    public static void entity(CompoundTag nbt, WorldScene scene, EntityRecord entity, int version) {
        var contents = entity.uuid == null ? null : scene.containers.get(ContainerRecord.entityKey(entity.uuid));
        if (contents != null && contents.type.equals(entity.type)) {
            ListTag items = ItemDataConverter.items(contents, version, nbt.getList("Items").orElseGet(ListTag::new));
            if (chestedMount(entity.type)) {
                nbt.putBoolean("ChestedHorse", true);
                if (version < ZERO_BASED_MOUNT_CHESTS)
                    for (Tag raw : items) if (raw instanceof CompoundTag item) item.putByte("Slot", (byte) (item.getByte("Slot").orElse((byte) 0) + 2));
            }
            nbt.put("Items", items);
            nbt.remove("LootTable"); nbt.remove("LootTableSeed");
        } else if (chestedMount(entity.type) && version < ZERO_BASED_MOUNT_CHESTS) nbt.remove("Items");
        TradeRecord trades = entity.uuid == null ? null : scene.trades.get(entity.uuid);
        if (trades != null && trades.offers != null && entity.type.equals(trades.type)) {
            nbt.put("Offers", offers(AuxiliaryDataWriter.parse(trades.offers), version));
            // A villager without experience and without a known workstation forgets its profession and these trades.
            if (entity.type.equals("minecraft:villager")) nbt.putInt("Xp", Math.max(1, trades.xp));
        }
        if (version < VILLAGE_AND_PILLAGE && entity.type.equals("minecraft:villager")) legacyProfession(nbt);
        mountEquipment(nbt, entity.type, version);
    }

    public static boolean chestedMount(String type) {
        return type != null && switch (type) {
            case "minecraft:donkey", "minecraft:mule", "minecraft:llama", "minecraft:trader_llama" -> true;
            default -> false;
        };
    }

    /** True for a mount that carries a chest whose contents only its own menu shows. */
    public static boolean carriesChest(EntityRecord entity) {
        return chestedMount(entity.type) && entity.fullNbt != null && entity.fullNbt.contains("ChestedHorse:1b");
    }

    private static Integer value(ContainerRecord contents, int id) { return contents.data == null ? null : contents.data.get(id); }

    private static void furnace(CompoundTag nbt, ContainerRecord contents, int version) {
        boolean renamed = version >= FURNACE_NAMES;
        String[] names = {renamed ? "lit_time_remaining" : "BurnTime", renamed ? "lit_total_time" : null,
                renamed ? "cooking_time_spent" : "CookTime", renamed ? "cooking_total_time" : "CookTimeTotal"};
        for (int id = 0; id < names.length; id++) if (names[id] != null && value(contents, id) != null) number(nbt, names[id], value(contents, id), version);
        // The client's own copy always contains zeros under the current names.
        if (!renamed) for (String name : List.of("lit_time_remaining", "lit_total_time", "cooking_time_spent", "cooking_total_time")) nbt.remove(name);
    }

    private static void brewing(CompoundTag nbt, ContainerRecord contents, int version) {
        if (value(contents, 0) != null) number(nbt, "BrewTime", value(contents, 0), version);
        if (value(contents, 1) != null) { if (version >= BREWING_TOTALS) nbt.putInt("Fuel", value(contents, 1)); else nbt.putByte("Fuel", value(contents, 1).byteValue()); }
        if (version >= BREWING_TOTALS) {
            if (value(contents, 2) != null) nbt.putInt("total_brew_time", value(contents, 2));
            if (value(contents, 3) != null) nbt.putInt("total_fuel", value(contents, 3));
        } else { nbt.remove("total_brew_time"); nbt.remove("total_fuel"); }
    }

    private static void number(CompoundTag nbt, String name, int value, int version) {
        if (version >= BREWING_TOTALS) nbt.putInt(name, value); else nbt.putShort(name, (short) Math.clamp(value, 0, Short.MAX_VALUE));
    }

    private static void crafter(CompoundTag nbt, ContainerRecord contents) {
        if (contents.data == null) return;
        int[] disabled = java.util.stream.IntStream.range(0, 9).filter(slot -> Objects.equals(value(contents, slot), 1)).toArray();
        nbt.putIntArray("disabled_slots", disabled);
        if (value(contents, 9) != null) nbt.putInt("triggered", value(contents, 9));
    }

    private static void lectern(CompoundTag nbt, ContainerRecord contents, int version) {
        if (!contents.known(0)) return;
        ListTag items = ItemDataConverter.items(contents, version);
        if (items.isEmpty()) { nbt.remove("Book"); nbt.remove("Page"); return; }
        CompoundTag book = ((CompoundTag) items.getFirst()).copy(); book.remove("Slot");
        nbt.put("Book", book); nbt.putInt("Page", Math.max(0, Objects.requireNonNullElse(value(contents, 0), 0)));
    }

    private static CompoundTag offers(CompoundTag source, int version) {
        CompoundTag result = source.copy();
        ListTag recipes = new ListTag();
        for (Tag raw : source.getList("Recipes").orElseGet(ListTag::new)) {
            if (!(raw instanceof CompoundTag received)) continue;
            CompoundTag offer = received.copy();
            for (String key : List.of("buy", "buyB", "sell")) if (offer.get(key) instanceof CompoundTag item) offer.put(key, ItemDataConverter.item(item, version));
            if (version < 3837) {
                // Older games read a missing number as 0 where newer ones have a default.
                if (!offer.contains("uses")) offer.putInt("uses", 0);
                if (!offer.contains("maxUses")) offer.putInt("maxUses", 4);
                if (!offer.contains("rewardExp")) offer.putBoolean("rewardExp", true);
                if (!offer.contains("xp")) offer.putInt("xp", 1);
                if (!offer.contains("priceMultiplier")) offer.putFloat("priceMultiplier", 0F);
            }
            recipes.add(offer);
        }
        result.put("Recipes", recipes);
        return result;
    }

    private static void legacyProfession(CompoundTag nbt) {
        CompoundTag data = nbt.getCompound("VillagerData").orElse(null);
        if (data == null) return;
        int[] career = switch (data.getString("profession").orElse("")) {
            case "minecraft:farmer" -> new int[]{0, 1};
            case "minecraft:fisherman" -> new int[]{0, 2};
            case "minecraft:shepherd" -> new int[]{0, 3};
            case "minecraft:fletcher" -> new int[]{0, 4};
            case "minecraft:librarian" -> new int[]{1, 1};
            case "minecraft:cartographer" -> new int[]{1, 2};
            case "minecraft:cleric" -> new int[]{2, 1};
            case "minecraft:armorer" -> new int[]{3, 1};
            case "minecraft:weaponsmith" -> new int[]{3, 2};
            case "minecraft:toolsmith" -> new int[]{3, 3};
            case "minecraft:butcher" -> new int[]{4, 1};
            case "minecraft:leatherworker" -> new int[]{4, 2};
            default -> new int[]{5, 1};
        };
        nbt.putInt("Profession", career[0]); nbt.putInt("Career", career[1]); nbt.putInt("CareerLevel", data.getInt("level").orElse(1));
    }

    /** 1.21.5 moved saddles and animal armor into the common equipment list. */
    private static void mountEquipment(CompoundTag nbt, String type, int version) {
        if (version >= 4325 || !(nbt.get("equipment") instanceof CompoundTag equipment)) return;
        if (equipment.get("saddle") instanceof CompoundTag saddle) {
            if (type.equals("minecraft:pig") || type.equals("minecraft:strider")) nbt.putBoolean("Saddle", true);
            else nbt.put("SaddleItem", ItemDataConverter.item(saddle, version));
        }
        if (equipment.get("body") instanceof CompoundTag body) {
            String key = version >= 3808 ? "body_armor_item" : type.equals("minecraft:horse") ? "ArmorItem" : type.equals("minecraft:llama") || type.equals("minecraft:trader_llama") ? "DecorItem" : null;
            if (key != null) nbt.put(key, ItemDataConverter.item(body, version));
        }
    }
}
