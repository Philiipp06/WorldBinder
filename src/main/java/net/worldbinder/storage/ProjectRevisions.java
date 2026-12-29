package net.worldbinder.storage;

import net.worldbinder.WorldBinder;
import net.worldbinder.io.WorldBinderPaths;
import net.worldbinder.scene.SceneLibrary;
import net.worldbinder.scene.WorldScene;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Saved revisions of a project with their size, and the rule that keeps only the newest ones. Nothing here deletes a
 * world that was opened or changed after the export, a recovery file or a separate archive copy.
 */
public final class ProjectRevisions {
    /** Files written long after the archive were not written by the export. */
    private static final long EXPORT_TIME_MILLIS = 15 * 60_000L;
    private static final Map<Path, Header> HEADERS = new ConcurrentHashMap<>();

    public enum Kind { WORLD, RECOVERY, COPY }

    /** {@code used} means that the world was opened in Minecraft or changed after WorldBinder wrote it. */
    public record Revision(Path path, String projectId, String name, int number, long savedAt, String target, long bytes, Kind kind, boolean used) {}

    private record Header(long modified, long size, String projectId, String name, int number, long savedAt, String target) {}
    private record Content(long bytes, boolean used) {}

    private ProjectRevisions() {}

    /** Every readable archive, newest first. Reads headers and file sizes; call it away from the game thread. */
    public static List<Revision> all(SceneLibrary library) {
        var result = new ArrayList<Revision>();
        for (Path path : library.scenes()) {
            Revision revision = read(library, path);
            if (revision != null) result.add(revision);
        }
        sort(result);
        return result;
    }

    public static List<Revision> of(SceneLibrary library, String projectId) {
        return all(library).stream().filter(revision -> revision.projectId.equals(projectId)).toList();
    }

    public static Revision read(SceneLibrary library, Path path) {
        try {
            Header header = header(library, path);
            Content files = measure(path, header.modified);
            Kind kind = library.isRecovery(path) ? Kind.RECOVERY : Files.isDirectory(path) ? Kind.WORLD : Kind.COPY;
            return new Revision(path, header.projectId, header.name, header.number, header.savedAt, header.target, files.bytes, kind, kind == Kind.WORLD && files.used);
        } catch (IOException | RuntimeException unreadable) {
            WorldBinder.LOGGER.warn("Could not read revision {}", path, unreadable);
            return null;
        }
    }

    private static void sort(List<Revision> revisions) {
        revisions.sort(Comparator.comparingLong(Revision::savedAt).thenComparingInt(Revision::number).reversed().thenComparing(Revision::path));
    }

    private static Header header(SceneLibrary library, Path path) throws IOException {
        Path archive = Files.isDirectory(path) ? SceneLibrary.archivePath(path) : path;
        long modified = Files.getLastModifiedTime(archive).toMillis(), size = Files.size(archive);
        Header known = HEADERS.get(path);
        if (known != null && known.modified == modified && known.size == size) return known;
        WorldScene scene = library.readHeader(path);
        String name = scene.name == null || scene.name.isBlank() ? path.getFileName().toString() : scene.name;
        var header = new Header(modified, size, scene.projectId, name, scene.revision, time(scene.updatedAt, time(scene.createdAt, modified)), Objects.toString(scene.targetMinecraftVersion, ""));
        HEADERS.put(path, header);
        return header;
    }

    private static long time(String text, long fallback) {
        if (text == null) return fallback;
        try { return Instant.parse(text).toEpochMilli(); }
        catch (java.time.format.DateTimeParseException unreadable) { return fallback; }
    }

    private static Content measure(Path path, long archivedAt) throws IOException {
        if (!Files.isDirectory(path)) return new Content(Files.size(path), false);
        long[] bytes = new long[1];
        boolean[] used = { opened(path) };
        Path own = path.resolve(SceneLibrary.WORLDBINDER_FOLDER);
        Files.walkFileTree(path, new SimpleFileVisitor<>() {
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                bytes[0] += attributes.size();
                if (!file.startsWith(own) && attributes.lastModifiedTime().toMillis() - archivedAt > EXPORT_TIME_MILLIS && !file.getFileName().toString().equals("preview.png")) used[0] = true;
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFileFailed(Path file, IOException failure) {
                used[0] = true; // Unknown content is never cleaned up automatically.
                return FileVisitResult.CONTINUE;
            }
        });
        Path zip = zip(path);
        if (Files.isRegularFile(zip)) bytes[0] += Files.size(zip);
        return new Content(bytes[0], used[0]);
    }

    /** Minecraft replaces the time in {@code session.lock} with its own mark as soon as a world is opened. */
    static boolean opened(Path world) {
        Path lock = world.resolve("session.lock");
        if (!Files.isRegularFile(lock)) return false;
        try {
            String text = Files.size(lock) > 64 ? "?" : new String(Files.readAllBytes(lock), StandardCharsets.UTF_8).trim();
            return text.isEmpty() || !text.chars().allMatch(character -> character >= '0' && character <= '9');
        } catch (IOException locked) {
            return true;
        }
    }

    private static Path zip(Path world) { return world.resolveSibling(world.getFileName() + ".zip"); }

    /**
     * Revisions that exceed the newest {@code keep} worlds of the project, counted per Minecraft version: an export for
     * another version is no newer revision of the first one. Opened or changed worlds, recovery files and archive copies
     * stay and do not use up a place; {@code protectedPaths} stay as well.
     */
    public static List<Revision> surplus(List<Revision> revisions, String projectId, int keep, Collection<Path> protectedPaths) {
        if (keep <= 0 || projectId == null || projectId.isBlank()) return List.of();
        var candidates = new ArrayList<>(revisions.stream().filter(revision -> revision.projectId.equals(projectId) && revision.kind == Kind.WORLD && !revision.used).toList());
        sort(candidates);
        var places = new HashMap<String, Integer>();
        return candidates.stream().filter(revision -> places.merge(revision.target, 1, Integer::sum) > keep)
                .filter(revision -> protectedPaths.stream().noneMatch(path -> same(path, revision.path))).toList();
    }

    private static boolean same(Path first, Path second) {
        return first.toAbsolutePath().normalize().equals(second.toAbsolutePath().normalize());
    }

    /** Deletes surplus revisions and returns the freed bytes. Every folder is checked again directly before. */
    public static long delete(SceneLibrary library, List<Revision> revisions) throws IOException {
        long freed = 0;
        for (Revision revision : revisions) {
            Revision current = read(library, revision.path);
            if (current == null || current.kind != Kind.WORLD || current.used || !current.projectId.equals(revision.projectId) || current.number != revision.number || !managed(revision.path)) {
                WorldBinder.LOGGER.warn("Keeping revision {} because it changed meanwhile", revision.path);
                continue;
            }
            library.deleteArchive(revision.path);
            Files.deleteIfExists(zip(revision.path));
            HEADERS.remove(revision.path);
            freed += current.bytes;
        }
        return freed;
    }

    /** Deletes one revision that the player picked and confirmed, together with its ZIP. */
    public static void deleteSelected(SceneLibrary library, Revision revision) throws IOException {
        library.deleteArchive(revision.path);
        if (revision.kind == Kind.WORLD) Files.deleteIfExists(zip(revision.path));
        HEADERS.remove(revision.path);
    }

    /** Only real folders directly inside the save folders, never a linked folder. */
    private static boolean managed(Path path) {
        Path parent = path.toAbsolutePath().normalize().getParent();
        return Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) && (same(parent, WorldBinderPaths.MINECRAFT_SAVES) || same(parent, WorldBinderPaths.WORLDS));
    }

    /** Worlds that saved servers point to; continuing such a project starts from there. */
    public static List<Path> linkedProjects() {
        var result = new ArrayList<Path>();
        for (var profile : WorldBinder.config().networkProfiles.values()) for (var backend : profile.backends.values()) {
            if (backend.projectPath == null) continue;
            try { result.add(Path.of(backend.projectPath)); } catch (InvalidPathException ignored) { }
        }
        return result;
    }

    /** Applies the configured limit after {@code saved} was written. Returns the deleted revisions and freed bytes. */
    public static Cleanup cleanup(SceneLibrary library, String projectId, Path saved, int keep) throws IOException {
        if (keep <= 0) return new Cleanup(0, 0);
        var linked = linkedProjects();
        linked.add(saved);
        var surplus = surplus(of(library, projectId), projectId, keep, linked);
        long freed = delete(library, surplus);
        return new Cleanup((int) surplus.stream().filter(revision -> !Files.exists(revision.path)).count(), freed);
    }

    public record Cleanup(int revisions, long bytes) {}

    public static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double value = bytes;
        int unit = -1;
        do { value /= 1024; unit++; } while (value >= 1024 && unit < 3);
        return String.format(Locale.ROOT, value < 10 ? "%.1f %s" : "%.0f %s", value, new String[] { "KiB", "MiB", "GiB", "TiB" }[unit]);
    }
}
