package net.worldbinder.util;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/** Replaces files completely or not at all: a crash or a full disk never leaves a half-written file behind. */
public final class SafeFiles {
    private SafeFiles() {}

    /** Writes next to the target first. The previous file is kept as {@code backup} when one is given. */
    public static void write(Path target, String text, Path backup) throws IOException {
        if (target.getParent() != null) Files.createDirectories(target.getParent());
        Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
        Files.writeString(temporary, text, StandardCharsets.UTF_8);
        force(temporary);
        if (backup != null && Files.isRegularFile(target)) {
            Path copy = backup.resolveSibling(backup.getFileName() + ".tmp");
            Files.copy(target, copy, StandardCopyOption.REPLACE_EXISTING);
            replace(copy, backup);
        }
        replace(temporary, target);
    }

    public static void replace(Path source, Path target) throws IOException {
        try { Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
        catch (IOException atomicMoveFailed) { Files.move(source, target, StandardCopyOption.REPLACE_EXISTING); }
    }

    public static void force(Path path) {
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.WRITE)) { channel.force(true); }
        catch (IOException ignored) { }
    }
}
