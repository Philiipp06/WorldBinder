package net.worldbinder.export;

import net.worldbinder.export.common.WorldExportEngine;
import net.worldbinder.scene.WorldScene;
import net.worldbinder.storage.StorageProgress;

import java.io.IOException;
import java.nio.file.Path;

public final class VanillaWorldExporter {
    private VanillaWorldExporter() {
    }

    public static ExportResult export(WorldScene scene, Path worldFolder) throws IOException {
        return export(scene, worldFolder, null);
    }

    public static ExportResult export(WorldScene scene, Path worldFolder, StorageProgress progress) throws IOException {
        return WorldExportEngine.export(scene, worldFolder, progress);
    }

    /** Like {@link #export(WorldScene, Path, StorageProgress)}, reusing unchanged region files of {@code previousExport}. */
    public static ExportResult export(WorldScene scene, Path worldFolder, StorageProgress progress, Path previousExport) throws IOException {
        return WorldExportEngine.export(scene, worldFolder, progress, previousExport);
    }

    public static Path overworldFolder(Path worldFolder) {
        return worldFolder;
    }

    /** {@code reusedRegions}: region files copied unchanged from the previous revision; {@code writtenRegions}: written anew. */
    public record ExportResult(Path folder, int chunks, int blocks, int blockEntities, int entities, int reusedRegions, int writtenRegions) {
        public ExportResult(Path folder, int chunks, int blocks, int blockEntities, int entities) {
            this(folder, chunks, blocks, blockEntities, entities, 0, 0);
        }
    }
}
