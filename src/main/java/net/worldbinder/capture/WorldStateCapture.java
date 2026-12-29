package net.worldbinder.capture;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DynamicOps;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.chat.numbers.NumberFormatTypes;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.scores.*;
import net.worldbinder.WorldBinder;
import net.worldbinder.scene.*;

/** World border, scoreboard and teams. Only what the server sent is known: vanilla sends objectives that are on display. */
final class WorldStateCapture {
    /** Large servers sort their tab list with thousands of teams; packing them every second would be noticeable. */
    static final int SCOREBOARD_INTERVAL_TICKS = 600;
    private static final int MAX_SCORES = 50_000;

    private WorldStateCapture() {}

    static void capture(WorldScene scene, Minecraft client, boolean scoreboard) {
        if (scene == null || client.level == null) return;
        if (WorldBinder.config().captureWorldBorder) scene.worldBorder = border(client.level.getWorldBorder());
        if (scoreboard && WorldBinder.config().captureScoreboard && client.getConnection() != null) {
            try { scene.scoreboardNbt = scoreboard(client.getConnection().scoreboard(), client.level.registryAccess().createSerializationContext(NbtOps.INSTANCE)); }
            catch (RuntimeException exception) { WorldBinder.LOGGER.warn("Could not record the scoreboard", exception); }
        }
    }

    static WorldBorderRecord border(WorldBorder border) {
        var record = new WorldBorderRecord();
        record.centerX = border.getCenterX(); record.centerZ = border.getCenterZ();
        record.size = border.getSize(); record.lerpTarget = border.getLerpTarget(); record.lerpTime = border.getLerpTime();
        record.safeZone = border.getSafeZone(); record.damagePerBlock = border.getDamagePerBlock();
        record.warningBlocks = border.getWarningBlocks(); record.warningTime = border.getWarningTime();
        return record.valid() ? record : null;
    }

    /** Null for a scoreboard without objectives and teams. */
    static String scoreboard(Scoreboard scoreboard, DynamicOps<Tag> ops) {
        ListTag objectives = new ListTag(), scores = new ListTag(), teams = new ListTag();
        for (Objective objective : scoreboard.getObjectives()) {
            objectives.add(encode(Objective.Packed.CODEC, ops, objective.pack()));
            for (PlayerScoreEntry entry : scoreboard.listPlayerScores(objective)) {
                if (scores.size() >= MAX_SCORES) break;
                CompoundTag score = new CompoundTag();
                score.putString("Name", entry.owner()); score.putString("Objective", objective.getName()); score.putInt("Score", entry.value());
                if (entry.display() != null) score.put("display", encode(ComponentSerialization.CODEC, ops, entry.display()));
                if (entry.numberFormatOverride() != null) score.put("format", encode(NumberFormatTypes.CODEC, ops, entry.numberFormatOverride()));
                scores.add(score);
            }
        }
        for (PlayerTeam team : scoreboard.getPlayerTeams()) teams.add(encode(PlayerTeam.Packed.CODEC, ops, team.pack()));
        if (objectives.isEmpty() && teams.isEmpty()) return null;
        CompoundTag slots = new CompoundTag();
        for (DisplaySlot slot : DisplaySlot.values()) {
            Objective shown = scoreboard.getDisplayObjective(slot);
            if (shown != null) slots.putString(slot.getSerializedName(), shown.getName());
        }
        CompoundTag data = new CompoundTag();
        data.put("Objectives", objectives); data.put("PlayerScores", scores); data.put("Teams", teams); data.put("DisplaySlots", slots);
        return data.toString();
    }

    private static <T> Tag encode(Codec<T> codec, DynamicOps<Tag> ops, T value) { return codec.encodeStart(ops, value).getOrThrow(); }
}
