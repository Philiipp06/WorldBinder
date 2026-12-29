package net.worldbinder.export.common;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.ListTag;
import net.worldbinder.scene.*;
import net.worldbinder.version.VersionProfile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

public final class ExportSavedDataWriter {
    private static final byte[] DEFAULT_ICON = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAYAAACqaXHeAAAAmklEQVR4nO3QQRHAIADAMMAFLwTgX9+QkccaBb3Ofe43fmzpAK0BOkBrgA7QGqADtAboAK0BOkBrgA7QGqADtAboAK0BOkBrgA7QGqADtAboAK0BOkBrgA7QGqADtAboAK0BOkBrgA7QGqADtAboAK0BOkBrgA7QGqADtAboAK0BOkBrgA7QGqADtAboAK0BOkBrgA7QGqADtAcqEwHivkU5agAAAABJRU5ErkJggg==");

    private ExportSavedDataWriter() {
    }

    public static void writeReleaseFiles(Path worldFolder, VersionProfile profile, WorldScene scene) throws IOException {
        writeLevelDatBackup(worldFolder);
        writeIcon(worldFolder);
        if (profile != null && profile.writesModernDimensionFolders()) {
            writeModernSavedData(worldFolder, profile.dataVersion(), scene);
        } else if (profile != null && scene.scoreboardNbt != null) {
            writeSimpleSavedData(scoreboardFile(worldFolder, profile.dataVersion()), profile.dataVersion(), scoreboardData(scene, profile.dataVersion()));
        }
        removeLegacyExportNotes(worldFolder);
    }

    public static void writeDimensionSavedData(Path dimensionFolder, int dataVersion, WorldScene scene) throws IOException {
        if (dimensionFolder == null) {
            return;
        }
        Path data = dimensionFolder.resolve("data").resolve("minecraft");
        Files.createDirectories(data);
        writeSimpleSavedData(data.resolve("chunk_tickets.dat"), dataVersion, new CompoundTag());
        writeSimpleSavedData(data.resolve("raids.dat"), dataVersion, raidsData());
        writeSimpleSavedData(data.resolve("world_border.dat"), dataVersion, worldBorderData(scene.worldBorder));
    }

    private static void writeModernSavedData(Path worldFolder, int dataVersion, WorldScene scene) throws IOException {
        Path data = worldFolder.resolve("data").resolve("minecraft");
        Files.createDirectories(data);
        writeSimpleSavedData(data.resolve("custom_boss_events.dat"), dataVersion, new CompoundTag());
        writeSimpleSavedData(data.resolve("random_sequences.dat"), dataVersion, randomSequencesData());
        writeSimpleSavedData(data.resolve("scheduled_events.dat"), dataVersion, scheduledEventsData());
        writeSimpleSavedData(scoreboardFile(worldFolder, dataVersion), dataVersion, scoreboardData(scene, dataVersion));
        writeSimpleSavedData(data.resolve("stopwatches.dat"), dataVersion, stopwatchesData());
        writeSimpleSavedData(data.resolve("weather.dat"), dataVersion, weatherData());
        writeSimpleSavedData(data.resolve("world_clocks.dat"), dataVersion, new CompoundTag());
    }

    private static void writeSimpleSavedData(Path target, int dataVersion, CompoundTag data) throws IOException {
        if (Files.isRegularFile(target)) {
            return;
        }
        CompoundTag root = new CompoundTag();
        root.putInt("DataVersion", dataVersion);
        root.put("data", data);
        Files.createDirectories(target.getParent());
        NbtIo.writeCompressed(root, target);
    }

    public static Path scoreboardFile(Path worldFolder, int dataVersion) {
        return worldFolder.resolve(dataVersion >= 4786 ? "data/minecraft/scoreboard.dat" : "data/scoreboard.dat");
    }

    public static CompoundTag scoreboardData(WorldScene scene, int dataVersion) {
        if (scene.scoreboardNbt != null) return ScoreboardConverter.convert(scene.scoreboardNbt, dataVersion);
        CompoundTag data = new CompoundTag();
        data.put("Objectives", new ListTag());
        data.put("PlayerScores", new ListTag());
        data.put("Teams", new ListTag());
        data.put("DisplaySlots", new CompoundTag());
        return data;
    }

    private static CompoundTag randomSequencesData() {
        CompoundTag data = new CompoundTag();
        data.put("sequences", new CompoundTag());
        data.putLong("salt", 0L);
        return data;
    }

    private static CompoundTag scheduledEventsData() {
        CompoundTag data = new CompoundTag();
        data.put("events", new ListTag());
        return data;
    }

    private static CompoundTag stopwatchesData() {
        CompoundTag data = new CompoundTag();
        data.put("stopwatches", new CompoundTag());
        return data;
    }

    private static CompoundTag raidsData() {
        CompoundTag data = new CompoundTag();
        data.putInt("tick", 0);
        data.putInt("next_id", 1);
        data.put("raids", new ListTag());
        return data;
    }

    private static CompoundTag weatherData() {
        CompoundTag data = new CompoundTag();
        data.putInt("clear_weather_time", 0);
        data.putInt("rain_time", 0);
        data.putInt("thunder_time", 0);
        data.putBoolean("raining", false);
        data.putBoolean("thundering", false);
        return data;
    }

    public static CompoundTag worldBorderData(WorldBorderRecord recorded) {
        WorldBorderRecord border = recorded == null ? new WorldBorderRecord() : recorded;
        CompoundTag data = new CompoundTag();
        data.putDouble("center_x", border.centerX);
        data.putDouble("center_z", border.centerZ);
        data.putDouble("size", border.size);
        data.putDouble("lerp_target", border.lerpTarget);
        data.putLong("lerp_time", border.lerpTime);
        data.putDouble("safe_zone", border.safeZone);
        data.putDouble("damage_per_block", border.damagePerBlock);
        data.putInt("warning_blocks", border.warningBlocks);
        data.putInt("warning_time", border.warningTime);
        return data;
    }

    /** Before 26.x one border applied to all dimensions; the Nether used its center divided by eight. */
    public static void legacyWorldBorder(WorldScene project, CompoundTag level) {
        WorldScene source = null;
        for (WorldScene scope : ProjectDimensions.all(project)) {
            if (scope.worldBorder == null) continue;
            if (source == null || "minecraft:overworld".equals(ProjectDimensions.canonical(scope.dimension))) source = scope;
        }
        if (source == null) return;
        WorldBorderRecord border = source.worldBorder;
        double scale = "minecraft:the_nether".equals(ProjectDimensions.canonical(source.dimension)) ? 8 : 1;
        level.putDouble("BorderCenterX", border.centerX * scale);
        level.putDouble("BorderCenterZ", border.centerZ * scale);
        level.putDouble("BorderSize", border.size);
        level.putDouble("BorderSizeLerpTarget", border.lerpTarget);
        level.putLong("BorderSizeLerpTime", border.lerpTime * 50L);
        level.putDouble("BorderSafeZone", border.safeZone);
        level.putDouble("BorderDamagePerBlock", border.damagePerBlock);
        level.putDouble("BorderWarningBlocks", border.warningBlocks);
        level.putDouble("BorderWarningTime", border.warningTime / 20);
    }

    private static void writeLevelDatBackup(Path worldFolder) throws IOException {
        Path level = worldFolder.resolve("level.dat");
        Path backup = worldFolder.resolve("level.dat_old");
        if (Files.isRegularFile(level) && !Files.exists(backup)) {
            Files.copy(level, backup);
        }
    }

    private static void writeIcon(Path worldFolder) throws IOException {
        Path icon = worldFolder.resolve("icon.png");
        if (!Files.exists(icon)) {
            Files.write(icon, DEFAULT_ICON);
        }
    }

    private static void removeLegacyExportNotes(Path worldFolder) throws IOException {
        Files.deleteIfExists(worldFolder.resolve("WORLD_BINDER_README.txt"));
        Files.deleteIfExists(worldFolder.resolve("WORLD_BINDER_VANILLA_EXPORT.txt"));
        Files.deleteIfExists(worldFolder.resolve("WORLD_BINDER_RESOURCEPACK.txt"));
        Files.deleteIfExists(worldFolder.resolve("SERVER_IMPORT_NOTES.txt"));
    }
}
