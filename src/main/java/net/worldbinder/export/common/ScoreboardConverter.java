package net.worldbinder.export.common;

import net.minecraft.nbt.*;
import java.util.*;

/** Writes the received scoreboard for the target version. */
final class ScoreboardConverter {
    private static final int NAMED_SLOTS = 3566, NUMBER_FORMATS = 3698, TEXT_AS_NBT = 4325, LONG_NAMES = 2860;
    private static final List<String> SLOTS = List.of("list", "sidebar", "below_name", "sidebar.team.black", "sidebar.team.dark_blue", "sidebar.team.dark_green",
            "sidebar.team.dark_aqua", "sidebar.team.dark_red", "sidebar.team.dark_purple", "sidebar.team.gold", "sidebar.team.gray", "sidebar.team.dark_gray",
            "sidebar.team.blue", "sidebar.team.green", "sidebar.team.aqua", "sidebar.team.red", "sidebar.team.light_purple", "sidebar.team.yellow", "sidebar.team.white");

    private ScoreboardConverter() {}

    static CompoundTag convert(String snbt, int version) {
        CompoundTag source = AuxiliaryDataWriter.parse(snbt), data = new CompoundTag();
        Map<String, String> objectiveNames = names(source.getList("Objectives").orElseGet(ListTag::new), version);
        Map<String, String> teamNames = names(source.getList("Teams").orElseGet(ListTag::new), version);
        ListTag objectives = new ListTag(), scores = new ListTag(), teams = new ListTag();
        for (CompoundTag objective : compounds(source, "Objectives")) {
            rename(objective, "Name", objectiveNames);
            if (!objective.contains("CriteriaName")) objective.putString("CriteriaName", "dummy");
            if (!objective.contains("RenderType")) objective.putString("RenderType", "integer");
            text(objective, "DisplayName", version);
            if (version < NUMBER_FORMATS) { objective.remove("display_auto_update"); objective.remove("format"); }
            objectives.add(objective);
        }
        for (CompoundTag score : compounds(source, "PlayerScores")) {
            rename(score, "Objective", objectiveNames);
            if (!score.contains("Score")) score.putInt("Score", 0);
            text(score, "display", version);
            if (version < NUMBER_FORMATS) { score.remove("display"); score.remove("format"); }
            scores.add(score);
        }
        for (CompoundTag team : compounds(source, "Teams")) {
            rename(team, "Name", teamNames);
            if (team.getString("TeamColor").orElse("").equals("reset")) team.remove("TeamColor");
            for (String key : List.of("DisplayName", "MemberNamePrefix", "MemberNameSuffix")) text(team, key, version);
            teams.add(team);
        }
        CompoundTag slots = new CompoundTag(), received = source.getCompound("DisplaySlots").orElseGet(CompoundTag::new);
        for (String slot : received.keySet()) {
            String objective = received.getString(slot).orElse("");
            String key = version >= NAMED_SLOTS ? slot : SLOTS.contains(slot) ? "slot_" + SLOTS.indexOf(slot) : null;
            if (key != null) slots.putString(key, objectiveNames.getOrDefault(objective, objective));
        }
        data.put("Objectives", objectives); data.put("PlayerScores", scores); data.put("Teams", teams); data.put("DisplaySlots", slots);
        return data;
    }

    private static List<CompoundTag> compounds(CompoundTag source, String key) {
        List<CompoundTag> result = new ArrayList<>();
        for (Tag raw : source.getList(key).orElseGet(ListTag::new)) if (raw instanceof CompoundTag tag) result.add(tag.copy());
        return result;
    }

    private static void rename(CompoundTag tag, String key, Map<String, String> names) { tag.getString(key).ifPresent(name -> tag.putString(key, names.getOrDefault(name, name))); }

    private static void text(CompoundTag tag, String key, int version) {
        if (version < TEXT_AS_NBT && tag.contains(key)) tag.putString(key, ItemDataConverter.textJson(tag.get(key)));
    }

    /** Before 1.18 names had at most 16 characters, and a longer one made the game discard the whole scoreboard. */
    private static Map<String, String> names(ListTag entries, int version) {
        Map<String, String> result = new HashMap<>();
        if (version >= LONG_NAMES) return result;
        Set<String> used = new HashSet<>();
        List<String> all = new ArrayList<>();
        for (Tag raw : entries) if (raw instanceof CompoundTag tag) all.add(tag.getString("Name").orElse(""));
        for (String name : all) if (name.length() <= 16) used.add(name);
        for (String name : all) if (name.length() > 16) {
            String shorter = name.substring(0, 16);
            for (int i = 2; !used.add(shorter); i++) shorter = name.substring(0, 16 - Integer.toString(i).length()) + i;
            result.put(name, shorter);
        }
        return result;
    }
}
