package net.worldbinder.export.common;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/**
 * Writes one Anvil region folder. Chunks are encoded and compressed by several workers; every region file is then
 * written once, front to back. Chunks whose content hash is unchanged since the previous revision keep their
 * compressed bytes, and a completely unchanged region file is copied.
 */
final class RegionOutput {
    private static final int SECTOR = 4096, HEADER = 2 * SECTOR, MAX_SECTORS = 255;
    /** Version 2 in the Anvil format. */
    private static final byte ZLIB = 2;
    private static final byte EXTERNAL = (byte) 128;
    private static final ThreadLocal<Deflater> DEFLATER = ThreadLocal.withInitial(() -> new Deflater(4));

    /** {@code payload}: compression type byte followed by the compressed chunk. */
    record Chunk(int x, int z, byte[] payload, String hash, boolean reused) {
        int index() { return (x & 31) + (z & 31) * 32; }
    }

    private final Path directory;
    private final IncrementalChunkIndex index;
    private final int timestamp = (int) (System.currentTimeMillis() / 1000L);
    private final Map<Long, IncrementalChunkIndex.PreviousRegion> previous = new java.util.concurrent.ConcurrentHashMap<>();
    private final List<Chunk> chunks = new ArrayList<>();
    private int regionX, regionZ;

    RegionOutput(Path directory, IncrementalChunkIndex index) throws IOException {
        this.directory = directory; this.index = index;
        Files.createDirectories(directory);
    }

    private Path path(int x, int z) { return directory.resolve("r." + x + "." + z + ".mca"); }

    private IncrementalChunkIndex.PreviousRegion previous(int x, int z) {
        return previous.computeIfAbsent(net.worldbinder.scene.ProjectData.chunkKey(x, z), key -> index.previousRegion(path(x, z)));
    }

    /** Called by the workers. */
    Chunk encode(int x, int z, CompoundTag nbt) throws IOException {
        var raw = new ByteArrayOutputStream(64 * 1024);
        try (var output = new DataOutputStream(raw)) { NbtIo.write(nbt, output); }
        MessageDigest digest = IncrementalChunkIndex.digest();
        byte[] bytes = raw.toByteArray();
        String hash = IncrementalChunkIndex.hex(digest.digest(bytes));
        int local = (x & 31) + (z & 31) * 32;
        byte[] kept = previous(x >> 5, z >> 5).payload(local, hash);
        if (kept != null) return new Chunk(x, z, kept, hash, true);
        Deflater deflater = DEFLATER.get(); deflater.reset();
        var packed = new ByteArrayOutputStream(Math.max(512, bytes.length / 8));
        packed.write(ZLIB);
        try (var output = new DeflaterOutputStream(packed, deflater, 16 * 1024)) { output.write(bytes); }
        return new Chunk(x, z, packed.toByteArray(), hash, false);
    }

    /** Called by one thread, region by region. */
    void add(Chunk chunk) throws IOException {
        if (!chunks.isEmpty() && (chunk.x >> 5 != regionX || chunk.z >> 5 != regionZ)) finishRegion();
        regionX = chunk.x >> 5; regionZ = chunk.z >> 5;
        chunks.add(chunk);
    }

    void finishRegion() throws IOException {
        if (chunks.isEmpty()) return;
        Path target = path(regionX, regionZ);
        Map<Integer, String> hashes = new TreeMap<>();
        for (Chunk chunk : chunks) hashes.put(chunk.index(), chunk.hash);
        var before = previous(regionX, regionZ);
        if (before.matches(hashes) && chunks.stream().allMatch(Chunk::reused)) {
            Files.copy(before.file(), target);
            index.record(target, hashes, before.fileHash());
            index.countReused();
        } else {
            index.record(target, hashes, write(target));
            index.countWritten();
        }
        previous.remove(net.worldbinder.scene.ProjectData.chunkKey(regionX, regionZ));
        chunks.clear();
    }

    private String write(Path target) throws IOException {
        byte[] header = new byte[HEADER];
        int sector = 2;
        for (Chunk chunk : chunks) {
            int count = sectors(chunk);
            int offset = chunk.index() * 4;
            put(header, offset, sector << 8 | count);
            put(header, SECTOR + offset, timestamp);
            sector += count;
        }
        var hashing = new IncrementalChunkIndex.HashingOutput(Files.newOutputStream(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE));
        try (var output = new DataOutputStream(new BufferedOutputStream(hashing, 1 << 20))) {
            output.write(header);
            byte[] padding = new byte[SECTOR];
            for (Chunk chunk : chunks) {
                int length = chunk.payload.length;
                if (external(chunk)) {
                    try (var file = Files.newOutputStream(directory.resolve("c." + chunk.x + "." + chunk.z + ".mcc"))) { file.write(chunk.payload, 1, length - 1); }
                    output.writeInt(1); output.writeByte(chunk.payload[0] | EXTERNAL); length = 1;
                } else { output.writeInt(length); output.write(chunk.payload); }
                int used = (4 + length) % SECTOR;
                if (used != 0) output.write(padding, 0, SECTOR - used);
            }
        }
        return IncrementalChunkIndex.hex(hashing.digest.digest());
    }

    /** The region header stores at most 255 sectors per chunk; Minecraft keeps larger ones in their own file. */
    private static boolean external(Chunk chunk) { return (4 + chunk.payload.length + SECTOR - 1) / SECTOR > MAX_SECTORS; }
    private static int sectors(Chunk chunk) { return external(chunk) ? 1 : (4 + chunk.payload.length + SECTOR - 1) / SECTOR; }
    private static void put(byte[] target, int offset, int value) {
        target[offset] = (byte) (value >>> 24); target[offset + 1] = (byte) (value >>> 16); target[offset + 2] = (byte) (value >>> 8); target[offset + 3] = (byte) value;
    }
}
