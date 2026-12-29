package net.worldbinder.storage;

/** Measurable parts of one save, in the order they run. The default is milliseconds per unit on an average computer; real speeds replace it after the first save. */
public enum StorageWork {
    /** Reading captured chunks and combining them with an earlier revision. */
    PREPARE(0.12),
    ARCHIVE(0.15),
    ARCHIVE_CHECK(0.1),
    WORLD(0.3),
    COPY(0.02),
    CHECK(0.25),
    CHECK_COPIES(0.01),
    ZIP(0.2),
    FINISH(0.005);

    final double defaultMillis;

    StorageWork(double defaultMillis) { this.defaultMillis = defaultMillis; }

    /** One unit is a chunk section's worth of blocks; empty chunks still cost something. */
    public static double units(long chunks, long blocks) { return Math.max(1, chunks + blocks / 4096.0); }
}
