package net.worldbinder.export.common;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.worldbinder.WorldBinder;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;

/**
 * Content hashes of every chunk payload a world export wrote, per region file. A later export of the same project and
 * target version compares the complete hash set of each region file with the previous revision: identical region files
 * are copied byte for byte, every other region file is written again. The previous revision itself is never modified,
 * and the new revision still passes the full read-back validation.
 */
public final class IncrementalChunkIndex {
    public static final String FILE = "chunk_index.json";
    private static final int FORMAT = 1;
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private int format = FORMAT;
    private String projectId;
    private int dataVersion;
    /** Region file path relative to the world folder (with {@code /}) to its chunk payload and file hashes. */
    private Map<String, Region> regions = new TreeMap<>();

    /** {@code chunks}: chunk index inside the region to SHA-256 of the uncompressed payload; {@code file}: SHA-256 of the file. */
    private static final class Region {
        Map<Integer, String> chunks = new TreeMap<>();
        String file;
    }

    private transient Path worldFolder;
    private transient IncrementalChunkIndex previous;
    private transient Path previousFolder;
    private transient int reusedRegions;
    private transient int writtenRegions;

    private IncrementalChunkIndex() {}

    /**
     * Starts the index of a new export into {@code worldFolder}. {@code previousFolder} may be null or any earlier
     * export; it is used only when its index belongs to the same project and target data version.
     */
    public static IncrementalChunkIndex start(Path worldFolder, String projectId, int dataVersion, Path previousFolder) {
        IncrementalChunkIndex index = new IncrementalChunkIndex();
        index.worldFolder = worldFolder;
        index.projectId = projectId;
        index.dataVersion = dataVersion;
        if (previousFolder != null && projectId != null && !projectId.isBlank()) {
            IncrementalChunkIndex old = read(previousFolder);
            if (old != null && old.format == FORMAT && projectId.equals(old.projectId) && old.dataVersion == dataVersion && old.regions != null) {
                index.previous = old;
                index.previousFolder = previousFolder;
            }
        }
        return index;
    }

    /**
     * The most recently written export in {@code savesFolder} of the same project and target data version, or null.
     * Only the index header is parsed per candidate; staging folders (starting with a dot) are ignored.
     */
    public static Path findPrevious(Path savesFolder, String projectId, int dataVersion) {
        if (savesFolder == null || projectId == null || projectId.isBlank() || !Files.isDirectory(savesFolder)) return null;
        Path best = null;
        java.nio.file.attribute.FileTime newest = null;
        try (var folders = Files.list(savesFolder)) {
            for (Path folder : folders.filter(Files::isDirectory).filter(f -> !f.getFileName().toString().startsWith(".")).toList()) {
                Path file = folder.resolve(net.worldbinder.scene.SceneLibrary.WORLDBINDER_FOLDER).resolve(FILE);
                if (!Files.isRegularFile(file) || !matchesHeader(file, projectId, dataVersion)) continue;
                var modified = Files.getLastModifiedTime(file);
                if (newest == null || modified.compareTo(newest) > 0) { newest = modified; best = folder; }
            }
        } catch (IOException unreadable) {
            WorldBinder.LOGGER.warn("Could not look for a previous export in {}", savesFolder, unreadable);
            return null;
        }
        return best;
    }

    private static boolean matchesHeader(Path file, String projectId, int dataVersion) {
        String foundProject = null;
        int foundVersion = -1, foundFormat = -1;
        try (var reader = new com.google.gson.stream.JsonReader(Files.newBufferedReader(file, StandardCharsets.UTF_8))) {
            reader.beginObject();
            while (reader.hasNext()) {
                switch (reader.nextName()) {
                    case "format" -> foundFormat = reader.nextInt();
                    case "projectId" -> foundProject = reader.nextString();
                    case "dataVersion" -> foundVersion = reader.nextInt();
                    default -> { return foundFormat == FORMAT && projectId.equals(foundProject) && foundVersion == dataVersion; }
                }
            }
        } catch (IOException | RuntimeException unreadable) {
            return false;
        }
        return foundFormat == FORMAT && projectId.equals(foundProject) && foundVersion == dataVersion;
    }

    public static IncrementalChunkIndex read(Path worldFolder) {
        Path file = worldFolder.resolve(net.worldbinder.scene.SceneLibrary.WORLDBINDER_FOLDER).resolve(FILE);
        if (!Files.isRegularFile(file)) return null;
        try {
            return GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), IncrementalChunkIndex.class);
        } catch (IOException | RuntimeException unreadable) {
            WorldBinder.LOGGER.warn("Ignoring unreadable incremental export index {}", file, unreadable);
            return null;
        }
    }

    public boolean incremental() { return previous != null; }
    public int reusedRegions() { return reusedRegions; }
    public int writtenRegions() { return writtenRegions; }
    public Path previousFolder() { return previousFolder; }

    String key(Path regionFile) {
        return worldFolder.relativize(regionFile).toString().replace('\\', '/');
    }

    /**
     * Returns the previous revision's region file when it held exactly these chunk payloads and is still byte for byte
     * the file WorldBinder wrote (a world opened in Minecraft meanwhile is rewritten, never copied).
     */
    Path reusable(Path regionFile, Map<Integer, String> hashes) throws IOException {
        if (previous == null || hashes.isEmpty()) return null;
        Region old = previous.regions.get(key(regionFile));
        if (old == null || old.chunks == null || old.file == null || !old.chunks.equals(hashes)) return null;
        Path file = previousFolder.resolve(key(regionFile)).normalize();
        if (!file.startsWith(previousFolder.normalize()) || !Files.isRegularFile(file)) return null;
        return old.file.equals(fileHash(file)) ? file : null;
    }

    /** Records a complete region file of this export with its chunk payload hashes. */
    void record(Path regionFile, Map<Integer, String> hashes) throws IOException {
        Region region = new Region();
        region.chunks = new TreeMap<>(hashes);
        region.file = fileHash(regionFile);
        regions.put(key(regionFile), region);
    }

    static String fileHash(Path file) throws IOException {
        MessageDigest digest = digest();
        try (var input = new java.security.DigestInputStream(Files.newInputStream(file), digest)) {
            input.transferTo(OutputStream.nullOutputStream());
        }
        return hex(digest.digest());
    }

    void countReused() { reusedRegions++; }
    void countWritten() { writtenRegions++; }

    public void write() throws IOException {
        Path folder = worldFolder.resolve(net.worldbinder.scene.SceneLibrary.WORLDBINDER_FOLDER);
        Files.createDirectories(folder);
        Files.writeString(folder.resolve(FILE), GSON.toJson(this), StandardCharsets.UTF_8);
    }

    static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static String hex(byte[] hash) {
        return HexFormat.of().formatHex(hash);
    }

    /** Copies everything to {@code target} while hashing it. */
    static final class HashingOutput extends OutputStream {
        private final OutputStream target;
        final MessageDigest digest = digest();

        HashingOutput(OutputStream target) { this.target = target; }

        @Override public void write(int value) throws IOException { digest.update((byte) value); target.write(value); }
        @Override public void write(byte[] bytes, int offset, int length) throws IOException { digest.update(bytes, offset, length); target.write(bytes, offset, length); }
        @Override public void flush() throws IOException { target.flush(); }
        @Override public void close() throws IOException { target.close(); }
    }
}
